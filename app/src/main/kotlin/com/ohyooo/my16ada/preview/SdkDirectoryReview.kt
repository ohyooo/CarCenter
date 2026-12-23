package com.ohyooo.my16ada.preview

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DirectoryItemBinding
import com.ohyooo.my16ada.databinding.ScreenInterfaceCatalogBinding
import com.ohyooo.my16ada.databinding.ScreenInterfaceDetailsBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.AndroidReadPaths
import com.ohyooo.my16ada.sdk.CapabilityAccess
import com.ohyooo.my16ada.sdk.CatalogEntry
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.HeadUnitCapability
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.Permission
import com.ohyooo.my16ada.sdk.PermissionState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.ReadingMatcher
import com.ohyooo.my16ada.sdk.fromCpuMask
import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import com.ohyooo.my16ada.sdk.isReceiptOnly
import java.util.concurrent.Executors
import java.util.concurrent.Future


internal class SdkDirectoryReview(
    private val navigate: (ReviewRoute) -> Unit,
    private val refresh: () -> Unit,
    private val checks: PreviewReadChecks,
) {
    private data class Caption(val title: String, val note: String? = null)

    private class ListRows<T>(
        private val inflater: LayoutInflater,
        private val caption: (T) -> Caption,
    ) : BaseAdapter() {
        var items: List<T> = emptyList()
            set(value) {
                if (field == value) return
                field = value
                notifyDataSetChanged()
            }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): T = items[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val binding = convertView?.tag as? DirectoryItemBinding
                ?: DirectoryItemBinding.inflate(inflater, parent, false).also { it.root.tag = it }
            val row = caption(getItem(position))
            binding.directoryRowTitle.text = row.title
            binding.directoryRowNote.text = row.note
            binding.directoryRowNote.visibility = if (row.note == null) View.GONE else View.VISIBLE
            return binding.root
        }
    }

    private data class Group(val key: String?, val caption: Caption)
    private data class Choice(val caption: Caption, val entry: CatalogEntry? = null, val sampleId: String? = null)
    private class State {
        var group: String? = null
        var query = ""
        var offset: Int? = 0
        var entries = emptyList<CatalogEntry>()
        var error = false
        var first = 0
        var top = 0
    }

    private class Browse(val layout: ScreenInterfaceCatalogBinding, val route: ReviewRoute, val state: State) {
        private val inflater = LayoutInflater.from(layout.root.context)
        val groups = ListRows<Group>(inflater, Group::caption)
        val items = ListRows<Choice>(inflater, Choice::caption)
        var loading = false
    }

    private val catalog = InterfaceCatalog()
    private val handler = Handler(Looper.getMainLooper())
    private val states = mutableMapOf<ReviewRoute, State>()
    private val selectedIds = mutableMapOf<ReviewRoute, String>()
    private var current: Browse? = null
    private var pending: Runnable? = null
    private var work: Future<*>? = null
    private val executorHolder = lazy { Executors.newSingleThreadExecutor() }
    private val executor by executorHolder
    private var generation = 0L
    private var selectedEntry: CatalogEntry? = null
    private var capability: HeadUnitCapability? = null
    private var detailRoot: View? = null

    fun save(out: Bundle) {
        selectedIds.forEach { (route, id) -> out.putString("directory.${route.name}", id) }
    }

    fun restore(state: Bundle) {
        for (route in selectedSampleOrigin.keys + INTERFACE_DETAILS) {
            state.getString("directory.${route.name}")?.let { selectedIds[route] = it }
        }
    }


    fun attach(root: View, route: ReviewRoute) {
        when (route) {
            INTERFACE_CATALOG, in browseDetails -> {
                closeDetail()
                if (current?.layout?.root !== root) open(root, route)
            }
            INTERFACE_DETAILS -> {
                closeBrowse()
                if (detailRoot !== root) {
                    detailRoot = root
                    fetchCapability(root)
                }
            }
            else -> hide()
        }
    }

    fun render(root: View, route: ReviewRoute, rows: Map<String, Reading>, permission: (String) -> PermissionState?) {
        when (route) {
            INTERFACE_CATALOG, in browseDetails -> {
                val browse = current?.takeIf { it.layout.root === root } ?: return
                if (route == INTERFACE_CATALOG) renderMetadata(browse) else renderProduct(browse, rows)
            }
            INTERFACE_DETAILS, in browseDetails.values -> {
                val layout = ScreenInterfaceDetailsBinding.bind(root)
                if (route == INTERFACE_DETAILS) drawMetadataDetail(layout, rows, permission)
                else drawProductDetail(layout, route, rows)
            }
            else -> Unit
        }
    }

    fun hide() {
        closeBrowse()
        closeDetail()
    }

    private fun closeDetail() {
        if (detailRoot == null) return
        detailRoot = null
        cancelPending()
    }

    fun close() {
        hide()
        if (executorHolder.isInitialized()) executor.shutdownNow()
    }

    private fun open(root: View, route: ReviewRoute) {
        closeBrowse()
        cancelPending()
        val state = states.getOrPut(route, ::State)
        val layout = ScreenInterfaceCatalogBinding.bind(root)
        val browse = Browse(layout, route, state)
        current = browse
        val isMetadata = route == INTERFACE_CATALOG
        val context = root.context
        layout.directorySearch.setHint(if (isMetadata) R.string.directory_search_interfaces else R.string.directory_search_features)
        layout.directorySearch.setText(state.query)
        layout.directoryGroups.adapter = browse.groups
        layout.directoryItems.adapter = browse.items
        if (isMetadata) {
            browse.groups.items = listOf(Group(null, Caption(context.getString(R.string.directory_all)))) +
                catalog.groups().map { Group(it.group, Caption(it.group, context.getString(R.string.directory_group_count, it.count))) }
            checkedGroup(browse)
        }
        layout.directoryGroups.setOnItemClickListener { _, _, position, _ ->
            val key = browse.groups.getItem(position).key
            if (state.group == key) return@setOnItemClickListener
            state.group = key
            reset(browse)
            if (isMetadata) queuePage(browse, false)
            else refresh()
        }
        layout.directoryItems.setOnItemClickListener { _, _, position, _ ->
            val choice = browse.items.getItem(position)
            if (isMetadata) {
                val entry = choice.entry ?: return@setOnItemClickListener
                selectedEntry = entry
                selectedIds[INTERFACE_DETAILS] = entry.id
                capability = null
                navigate(INTERFACE_DETAILS)
            } else if (choice.sampleId != null) {
                val detail = browseDetails[route] ?: return@setOnItemClickListener
                selectedIds[detail] = choice.sampleId
                navigate(detail)
            }
        }
        layout.directoryClear.setOnClickListener { layout.directorySearch.text.clear() }
        layout.directoryMore.setOnClickListener {
            if (isMetadata) queuePage(browse, false)
            else {
                state.offset = (state.offset ?: 0).coerceAtLeast(PAGE_SIZE) + PAGE_SIZE
                refresh()
            }
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (current !== browse) return
                val query = s.toString().trim()
                if (state.query == query) return
                state.query = query
                reset(browse)
                if (isMetadata) queuePage(browse, true)
                else refresh()
            }
        }
        layout.directorySearch.addTextChangedListener(watcher)
        layout.directorySearch.tag = watcher
        if (isMetadata && state.entries.isEmpty() && state.offset == 0 && !state.error) queuePage(browse, false)
        layout.directoryItems.post {
            if (current === browse && state.first < browse.items.count) {
                layout.directoryItems.setSelectionFromTop(state.first, state.top)
            }
        }
    }

    private fun checkedGroup(browse: Browse) {
        val index = browse.groups.items.indexOfFirst { it.key == browse.state.group }
        if (index >= 0) browse.layout.directoryGroups.setItemChecked(index, true)
    }

    private fun reset(browse: Browse) {
        val state = browse.state
        state.offset = 0
        state.entries = emptyList()
        state.first = 0
        state.top = 0
        state.error = false
        browse.items.items = emptyList()
        browse.layout.directoryItems.setSelection(0)
    }

    private fun closeBrowse() {
        val browse = current ?: return
        current = null
        browse.state.first = browse.layout.directoryItems.firstVisiblePosition.coerceAtLeast(0)
        browse.state.top = browse.layout.directoryItems.getChildAt(0)?.top ?: 0
        browse.items.items = emptyList()

        (browse.layout.directorySearch.tag as? TextWatcher)?.let(browse.layout.directorySearch::removeTextChangedListener)
        browse.layout.directorySearch.tag = null
        cancelPending()
    }

    private fun cancelPending() {
        generation++
        pending?.let(handler::removeCallbacks)
        pending = null
        work?.cancel(true)
        work = null
    }

    private fun queuePage(browse: Browse, debounce: Boolean) {
        val state = browse.state
        val offset = state.offset ?: return
        cancelPending()
        val token = generation
        browse.loading = true
        state.error = false
        val query = state.query
        val group = state.group
        val task = Runnable {
            work = executor.submit {
                val page = try {
                    catalog.page(query, group, offset, PAGE_SIZE)
                } catch (_: RuntimeException) { null }
                handler.post {
                    if (token != generation || current !== browse) return@post
                    browse.loading = false
                    if (page == null) state.error = true
                    else {
                        state.entries = state.entries + page.entries
                        state.offset = page.nextOffset
                    }
                    refresh()
                }
            }
        }
        pending = task
        handler.postDelayed(task, if (debounce) SEARCH_DELAY_MS else 0L)
        refresh()
    }

    private fun fetchCapability(root: View) {
        val id = selectedIds[INTERFACE_DETAILS] ?: return
        if (capability?.meta?.id == id) return
        cancelPending()
        val token = generation
        work = executor.submit {
            val found = try { catalog.capability(id) } catch (_: RuntimeException) { null }
            handler.post {
                if (token != generation || detailRoot !== root || selectedIds[INTERFACE_DETAILS] != id) return@post
                if (found != null) selectedEntry = found.meta
                capability = found
                refresh()
            }
        }
    }

    private fun renderMetadata(browse: Browse) = with(browse.layout) {
        val context = root.context
        val state = browse.state

        if (browse.items.count != state.entries.size) browse.items.items = state.entries.map { entry ->
            val coverage = context.coverage(entry)
            Choice(Caption(entry.name, listOf(coverage, entry.id, entry.scope).filter(String::isNotBlank).joinToString(" · ")), entry)
        }
        directorySummary.setDriveText(when {
            browse.loading -> context.getString(R.string.directory_loading)
            state.error -> context.getString(R.string.directory_error)
            state.entries.isEmpty() -> context.getString(R.string.directory_no_matches)
            else -> context.getString(R.string.directory_loaded_count, state.entries.size)
        })
        directoryMore.visibility = if (state.offset == null) View.GONE else View.VISIBLE
        directoryMore.isEnabled = !browse.loading
        directoryMore.setText(if (state.error) R.string.directory_retry else R.string.directory_more)
    }

    private fun renderProduct(browse: Browse, rows: Map<String, Reading>) = with(browse.layout) {
        val context = root.context
        val state = browse.state
        val sections = SdkProductDirectory.sections(context, browse.route, rows)
        browse.groups.items = listOf(Group(null, Caption(context.getString(R.string.directory_all)))) +
            sections.map { Group(it.name.toString(), Caption(context.getString(it.name))) }
        checkedGroup(browse)
        val matches = sections.asSequence().filter { state.group == null || state.group == it.name.toString() }
            .flatMap { it.samples.asSequence() }.filter { it.label.contains(state.query, ignoreCase = true) }.toList()
        val count = (state.offset ?: 0).coerceAtLeast(PAGE_SIZE)
        browse.items.items = matches.take(count).map { sample ->
            Choice(Caption(sample.label, context.sampleValue(sample)), sampleId = sample.id)
        }
        directorySummary.setDriveText(when {
            matches.isNotEmpty() -> context.getString(R.string.directory_loaded_count, browse.items.count)
            sections.any { it.samples.isNotEmpty() } -> context.getString(R.string.directory_no_matches)
            browse.route in audioRoutes -> context.getString(R.string.directory_audio_no_readings)
            else -> context.getString(R.string.directory_no_readings)
        })
        directoryMore.visibility = if (matches.size > count) View.VISIBLE else View.GONE
    }

    private fun drawProductDetail(layout: ScreenInterfaceDetailsBinding, route: ReviewRoute, rows: Map<String, Reading>) = with(layout) {
        val context = root.context
        val origin = selectedSampleOrigin[route]
        val id = selectedIds[route]
        val sample = origin?.let { SdkProductDirectory.sections(context, it, rows) }
            ?.asSequence()?.flatMap { it.samples.asSequence() }?.firstOrNull { it.id == id }
        directoryDetailTitle.setDriveText(sample?.label ?: context.getString(R.string.directory_heading_details))
        directoryDetailMetadata.visibility = View.GONE
        directoryReadEntry.visibility = View.GONE
        directoryReadEntryState.visibility = View.GONE
        directoryDetailObservation.setDriveText(sample?.let { context.observation(it.observedAtMillis, context.sampleValue(it)) }
            ?: context.getString(if (id == null) R.string.directory_select_entry else R.string.directory_no_readings))
    }

    private fun drawMetadataDetail(
        layout: ScreenInterfaceDetailsBinding, rows: Map<String, Reading>, permission: (String) -> PermissionState?,
    ) = with(layout) {
        val context = root.context
        val entry = selectedEntry
        directoryDetailTitle.setDriveText(entry?.name ?: context.getString(R.string.directory_heading_details))
        directoryDetailMetadata.visibility = if (entry == null) View.GONE else View.VISIBLE
        if (entry == null) {
            directoryReadEntry.visibility = View.GONE
            directoryReadEntryState.visibility = View.GONE
            directoryDetailObservation.setText(R.string.directory_select_entry)
            return@with
        }
        val cap = capability?.takeIf { it.meta.id == entry.id }
        val canQuery = cap != null && PreviewReadChecks.manualSection(cap) != null
        directoryReadEntry.visibility = if (canQuery) View.VISIBLE else View.GONE
        directoryReadEntryState.visibility = directoryReadEntry.visibility
        directoryReadEntry.isEnabled = canQuery && checks.canStart
        directoryReadEntry.setOnClickListener(if (!canQuery) null else View.OnClickListener {
            if (selectedEntry?.id == cap.meta.id && checks.canStart) checks.startEntry(cap)
        })
        if (canQuery) {
            val report = checks.entry(entry.id)
            directoryReadEntryState.setDriveText(if (report != null) buildString {
                append(context.getString(R.string.check_read_entry_state, context.getString(report.outcome.label)))
                val matched = report.rows.filter { !it.receipt }
                if (matched.isEmpty() && report.outcome != PreviewReadChecks.Outcome.RUNNING)
                    append('\n').append(context.getString(R.string.check_read_entry_no_value))
                for (row in matched) append('\n').append(row.label).append("：").append(context.checkValue(row))
            } else context.getText(if (checks.canStart) R.string.check_read_entry_caption else
                if (checks.inProgress) R.string.dev_check_in_progress else R.string.check_read_entry_disabled))
        }
        val grant = cap?.access(entry.requiredPermission.takeIf(String::isNotBlank)?.let { name ->
            permission(name)?.let { mapOf(name to it) }
        }.orEmpty())
        directoryDetailMetadata.setDriveText(buildList {
            add(context.label(R.string.directory_catalog_id, entry.id))
            add(context.label(R.string.directory_group, entry.group))
            add(context.label(R.string.directory_module, entry.scope))
            add(context.label(R.string.directory_signature, entry.signature))
            add(context.label(R.string.directory_role, context.getString(entry.roleLabel())))
            add(context.label(R.string.directory_read_mode, entry.updateMode.label))
            add(context.label(R.string.directory_scheme, context.getString(when (cap?.permission) {
                Permission.ALLOW -> R.string.directory_scheme_allow
                Permission.SYSTEM -> R.string.directory_scheme_system
                Permission.SU -> R.string.directory_scheme_su
                Permission.DENIED -> R.string.directory_scheme_not_implemented
                null -> R.string.directory_role_unknown
            })))
            add(context.label(R.string.directory_requirement, entry.requiredPermission))
            add(context.label(R.string.directory_grant, context.getString(when (grant) {
                CapabilityAccess.GRANTED -> R.string.directory_grant_allowed
                CapabilityAccess.DENIED -> R.string.directory_denied
                CapabilityAccess.UNDECLARED -> R.string.directory_grant_undeclared
                CapabilityAccess.NOT_REQUIRED -> R.string.directory_grant_none
                else -> R.string.directory_role_unknown
            })))
            add(context.label(R.string.directory_source, entry.source))
            add(context.label(R.string.directory_coverage, context.coverage(entry)))
            entry.readRestriction()?.let { add(context.label(R.string.directory_restriction, it)) }
        }.joinToString("\n"))
        directoryDetailObservation.setDriveText(context.observations(entry, rows))
    }

    private fun Context.observations(entry: CatalogEntry, rows: Map<String, Reading>): String {
        if (rows.isEmpty()) return getString(R.string.directory_no_readings)
        val linked = AndroidReadPaths.forEntry(entry)
        val exact = AndroidReadPaths.exactReadingId(entry)
        if (entry.accessState != "IMPLEMENTED" && linked == null && exact == null)
            return getString(R.string.directory_no_readings)
        val prefixes = linked?.readingPrefixes ?: entry.readingPrefixes
        val match = ReadingMatcher(prefixes)
        val fieldFilter = entry.channelFilter()
        val sectionDenial = AndroidSection.statusIdsFor(prefixes)
            .mapNotNull(rows::get).firstOrNull { it.state == DataState.DENIED }
        val observed = sectionDenial?.let { listOf(it) } ?: rows.values.asSequence()
            .filter { (it.id == exact || match.matches(it.id)) && fieldFilter?.invoke(it.id) != false && !it.fromCpuMask() }
            .take(DETAIL_LIMIT + 1).toList()
        if (observed.isEmpty()) return getString(R.string.directory_no_readings)
        return buildList {
            add(getString(if (linked == null) R.string.directory_observations else R.string.check_public_association))
            for (row in observed.take(DETAIL_LIMIT)) {
                val sample = DirectorySample(row.id, row.label, if (row.expired) DataState.UNAVAILABLE else row.state,
                    if (row.isReceiptOnly()) null else SdkProductDirectory.displayValue(this@observations, row),
                    row.observedAtMillis, row.isReceiptOnly())
                add(getString(R.string.directory_label_value, sample.label, observation(sample.observedAtMillis, sampleValue(sample))))
            }
            if (observed.size > DETAIL_LIMIT) add(getString(R.string.directory_observations_capped, DETAIL_LIMIT))
        }.joinToString("\n")
    }

    private fun Context.label(resource: Int, value: String): String =
        getString(R.string.directory_label_value, getString(resource), value.ifBlank { getString(R.string.directory_empty_value) })

    private fun Context.observation(at: Long, content: String): String =
        if (at > 0L) getString(R.string.directory_observation_at, content, DateFormat.format("HH:mm:ss", at)) else content

    private fun Context.sampleValue(sample: DirectorySample): String {
        val state = getString(when {
            sample.receipt && (sample.state == DataState.OK || sample.state == DataState.CACHED) -> R.string.directory_receipt
            else -> when (sample.state) {
                DataState.OK -> R.string.directory_live
                DataState.CACHED -> R.string.directory_cached
                DataState.WAITING -> R.string.directory_waiting
                DataState.UNAVAILABLE -> R.string.directory_unavailable
                DataState.DENIED -> R.string.directory_denied
                DataState.UNSUPPORTED -> R.string.directory_unsupported
                DataState.INVALID -> R.string.directory_invalid
                DataState.ERROR -> R.string.directory_observation_error
            }
        })
        val display = sample.value ?: getString(if (
            !sample.receipt && (sample.state == DataState.OK || sample.state == DataState.CACHED)
        ) R.string.directory_no_display_value else R.string.directory_empty_value)
        return getString(R.string.directory_observation_at, display, state)
    }

    private fun Context.coverage(entry: CatalogEntry): String = getString(when (entry.accessState) {
        "IMPLEMENTED" -> R.string.directory_implemented
        "REVIEWED_BLOCKED" -> R.string.directory_blocked
        "REVIEWED_EXCLUDED" -> R.string.directory_excluded
        "COVERED_BY_UPPER_LAYER", "COVERED_BY_PUBLIC_API" -> R.string.directory_covered
        "DECLARED_ONLY" -> R.string.directory_declaration
        else -> R.string.directory_role_unknown
    })

    private fun CatalogEntry.roleLabel(): Int = when (operation) {
        "QUERY" -> R.string.directory_role_query
        "CALLBACK" -> R.string.directory_role_callback
        "REGISTER", "SUBSCRIBE" -> R.string.directory_role_register
        "UNREGISTER", "UNSUBSCRIBE" -> R.string.directory_role_unregister
        "COMMAND", "SET", "WRITE" -> R.string.directory_role_update
        else -> R.string.directory_role_unknown
    }

    private companion object {
        const val PAGE_SIZE = 40
        const val DETAIL_LIMIT = 24
        const val SEARCH_DELAY_MS = 200L
        val browseDetails = mapOf(
            VEHICLE_MORE to VEHICLE_MORE_DETAIL,
            TRIP_MORE to TRIP_MORE_DETAIL,
            AUDIO_MORE to AUDIO_MORE_DETAIL,
            HEAD_UNIT_MORE to HEAD_UNIT_MORE_DETAIL,
            DIGITAL_RADIO to AUDIO_MORE_DETAIL,
            MEDIA_AUDIO to AUDIO_MORE_DETAIL,
            AUDIO_SETTINGS to AUDIO_MORE_DETAIL,
        )
        val audioRoutes = setOf(AUDIO_MORE, DIGITAL_RADIO, MEDIA_AUDIO, AUDIO_SETTINGS)
        val selectedSampleOrigin = mapOf(VEHICLE_MORE_DETAIL to VEHICLE_MORE, TRIP_MORE_DETAIL to TRIP_MORE,
            AUDIO_MORE_DETAIL to AUDIO_MORE, HEAD_UNIT_MORE_DETAIL to HEAD_UNIT_MORE)
    }
}

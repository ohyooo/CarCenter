package com.ohyooo.my16ada.preview.directory

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DirectoryItemBinding
import com.ohyooo.my16ada.databinding.ScreenInterfaceCatalogBinding
import com.ohyooo.my16ada.databinding.ScreenInterfaceDetailsBinding
import com.ohyooo.my16ada.preview.PreviewReadChecks
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.session.ReadingUi
import com.ohyooo.my16ada.preview.setDriveText
import com.ohyooo.my16ada.preview.ui.checkValue
import com.ohyooo.my16ada.preview.ui.label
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch


internal class SdkDirectoryReview(
    private val navigate: (ReviewRoute) -> Unit,
    private val refresh: () -> Unit,
    private val checks: PreviewReadChecks,
) {
    data class SearchUi(val text: String, val first: Int, val top: Int)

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
            if (!TextUtils.equals(binding.directoryRowTitle.text, row.title)) binding.directoryRowTitle.text = row.title
            val note = row.note.orEmpty()
            if (!TextUtils.equals(binding.directoryRowNote.text, note)) binding.directoryRowNote.text = note
            val visibility = if (row.note == null) View.GONE else View.VISIBLE
            if (binding.directoryRowNote.visibility != visibility) binding.directoryRowNote.visibility = visibility
            return binding.root
        }
    }

    private data class Group(val key: String?, val caption: Caption)
    private data class Choice(val caption: Caption, val entry: CatalogEntry? = null, val sampleId: String? = null)
    private class Scroll {
        var first = 0
        var top = 0
    }

    private class Browse(val layout: ScreenInterfaceCatalogBinding, val route: ReviewRoute, val scroll: Scroll) {
        private val inflater = LayoutInflater.from(layout.root.context)
        val groups = ListRows<Group>(inflater, Group::caption)
        val items = ListRows<Choice>(inflater, Choice::caption)
        val product by lazy(LazyThreadSafetyMode.NONE) { SdkProductDirectory.Projection() }
        var productEpoch = Long.MIN_VALUE
        var productRevision = Long.MIN_VALUE
        var sections = emptyList<SdkProductDirectory.Section>()
        var filtered: DirectoryFilter? = null
        var matches = emptyList<DirectoryDisplay>()
        var paintedMatches = emptyList<DirectoryDisplay>()
        var observer: Job? = null
        var restoreScroll = scroll.first != 0 || scroll.top != 0
    }

    private data class DetailHeader(val entry: CatalogEntry?, val cap: HeadUnitCapability?, val grant: CapabilityAccess?)

    private class Detail(val layout: ScreenInterfaceDetailsBinding) {
        var header: DetailHeader? = null
        var report: PreviewReadChecks.Report? = null
        var canStart = false
        var inProgress = false
        var observations: EntryObservations? = null
        val product by lazy(LazyThreadSafetyMode.NONE) { SdkProductDirectory.Projection() }
        var renderedSample: Pair<String?, DirectorySample?>? = null
    }

    private class EntryObservations(entry: CatalogEntry) {
        val linked = AndroidReadPaths.forEntry(entry)
        private val exact = AndroidReadPaths.exactReadingId(entry)
        private val prefixes = linked?.readingPrefixes ?: entry.readingPrefixes
        private val matcher = ReadingMatcher(prefixes)
        private val fieldFilter = entry.channelFilter()
        private val statusIds = AndroidSection.statusIdsFor(prefixes)
        private val available = entry.accessState == "IMPLEMENTED" || linked != null || exact != null
        private var epoch = Long.MIN_VALUE
        private var revision = Long.MIN_VALUE
        private var shown: List<Reading>? = null

        fun changed(readings: ReadingUi): List<Reading>? {
            if (epoch == readings.epoch && revision == readings.revision) return null
            epoch = readings.epoch
            revision = readings.revision
            val next = select(readings.rows)

            val previous = shown
            if (previous != null && previous.size == next.size && next.indices.all { previous[it] === next[it] }) return null
            return next.also { shown = it }
        }

        private fun select(rows: Map<String, Reading>): List<Reading> {
            if (!available) return emptyList()
            for (id in statusIds) {
                val row = rows[id]
                if (row?.state == DataState.DENIED) return listOf(row)
            }
            if (prefixes.isEmpty()) return listOfNotNull(exact?.let(rows::get)?.takeIf(::accept))
            return rows.values.asSequence().filter { (it.id == exact || matcher.matches(it.id)) && accept(it) }
                .take(DETAIL_LIMIT + 1).toList()
        }

        private fun accept(row: Reading): Boolean = fieldFilter?.invoke(row.id) != false && !row.fromCpuMask()

        fun watches(id: String): Boolean = available &&
            (id in statusIds || ((id == exact || matcher.matches(id)) && fieldFilter?.invoke(id) != false))
    }

    private val catalog = InterfaceCatalog()
    private val handler = Handler(Looper.getMainLooper())

    private val model = DirectoryViewModel()
    private val ui get() = model.state.value
    private val scrolls = mutableMapOf<ReviewRoute, Scroll>()
    private var entries = ArrayList<Choice>()
    private var current: Browse? = null
    private var pending: Runnable? = null
    private var work: Future<*>? = null
    private val executorHolder = lazy { Executors.newSingleThreadExecutor() }
    private val executor by executorHolder
    private var generation = 0L
    private var cachedEntry: CatalogEntry? = null
    private val selectedEntry get() = cachedEntry?.takeIf { it.id == ui.selected[INTERFACE_DETAILS] }
    private var capability: HeadUnitCapability? = null
    private var detail: Detail? = null

    fun watchesDetail(id: String): Boolean = detail?.observations?.watches(id) == true

    fun watchesProductDetail(route: ReviewRoute, changedId: String): Boolean? =
        ui.selected[route]?.let { SdkProductDirectory.watchesSample(it, changedId) }

    fun detailPermission(permission: (String) -> PermissionState?): PermissionState? =
        selectedEntry?.requiredPermission?.takeIf(String::isNotBlank)?.let(permission)

    fun save(out: Bundle) {
        current?.let(::captureScroll)
        ui.selected.forEach { (route, id) -> out.putString("directory.${route.name}", id) }
        scrolls.forEach { (route, scroll) ->
            val filter = ui.page(route).filter
            out.putBundle("directory.ui.${route.name}", Bundle().apply {
                putString("group", filter.group)
                if (filter.query.isEmpty()) {
                    putInt("first", scroll.first)
                    putInt("top", scroll.top)
                }
            })
        }
    }

    fun restore(state: Bundle) {
        for (route in selectedSampleOrigin.keys + INTERFACE_DETAILS) {
            state.getString("directory.${route.name}")?.let { model.dispatch(DirectoryIntent.Select(route, it)) }
        }
        for (route in browseDetails.keys + INTERFACE_CATALOG) {
            val saved = state.getBundle("directory.ui.${route.name}") ?: continue
            model.dispatch(DirectoryIntent.Group(route, saved.getString("group")))
            scrolls[route] = Scroll().apply {
                first = saved.getInt("first")
                top = saved.getInt("top")
            }
        }
    }


    fun retainSearches(): Map<ReviewRoute, SearchUi> {
        current?.let(::captureScroll)
        return ui.pages.filterValues { it.filter.query.isNotEmpty() }.mapValues { (route, page) ->
            val scroll = scrolls[route]
            SearchUi(page.filter.query, scroll?.first ?: 0, scroll?.top ?: 0)
        }
    }

    fun restoreSearches(searches: Map<ReviewRoute, SearchUi>) {
        searches.forEach { (route, saved) ->
            model.dispatch(DirectoryIntent.Search(route, saved.text))
            scrolls.getOrPut(route, ::Scroll).apply {
                first = saved.first
                top = saved.top
            }
        }
    }


    fun attach(root: View, route: ReviewRoute) {
        when (route) {
            INTERFACE_CATALOG, in browseDetails -> {
                closeDetail()
                if (current?.layout?.root !== root) open(root, route)
            }
            INTERFACE_DETAILS, in selectedSampleOrigin -> {
                closeBrowse()
                if (detail?.layout?.root !== root) {
                    closeDetail()
                    detail = Detail(ScreenInterfaceDetailsBinding.bind(root))
                    if (route == INTERFACE_DETAILS) fetchCapability(root)
                }
            }
            else -> hide()
        }
    }

    fun render(root: View, route: ReviewRoute, readings: ReadingUi) {
        when (route) {
            INTERFACE_CATALOG, in browseDetails -> {
                val browse = current?.takeIf { it.layout.root === root } ?: return
                if (route == INTERFACE_CATALOG) renderMetadata(browse) else renderProduct(browse, readings)
            }
            INTERFACE_DETAILS ->
                detail?.takeIf { it.layout.root === root }?.let { drawMetadataDetail(it, readings) }
            in selectedSampleOrigin ->
                detail?.takeIf { it.layout.root === root }?.let { drawProductDetail(it, route, readings.rows) }
            else -> Unit
        }
    }

    fun hide() {
        closeBrowse()
        closeDetail()
    }

    private fun closeDetail() {
        if (detail == null) return
        detail = null
        cancelPending()
    }

    fun close() {
        hide()
        if (executorHolder.isInitialized()) executor.shutdownNow()
    }

    private fun open(root: View, route: ReviewRoute) {
        closeBrowse()
        cancelPending()
        val layout = ScreenInterfaceCatalogBinding.bind(root)
        val browse = Browse(layout, route, scrolls.getOrPut(route, ::Scroll))
        current = browse
        val isMetadata = route == INTERFACE_CATALOG
        val context = root.context
        layout.directorySearch.setHint(if (isMetadata) R.string.directory_search_interfaces else R.string.directory_search_features)
        layout.directorySearch.setText(ui.page(route).filter.query)
        layout.directoryGroups.adapter = browse.groups
        layout.directoryItems.adapter = browse.items
        val groups = if (isMetadata) catalog.groups().map {
            Group(it.group, Caption(it.group, context.getString(R.string.directory_group_count, it.count)))
        } else SdkProductDirectory.groupNames(route).map { Group(it.toString(), Caption(context.getString(it))) }
        browse.groups.items = listOf(Group(null, Caption(context.getString(R.string.directory_all)))) + groups
        checkedGroup(browse)
        layout.directoryGroups.setOnItemClickListener { _, _, position, _ ->
            val key = browse.groups.getItem(position).key
            setFilter(browse, DirectoryIntent.Group(route, key))
        }
        layout.directoryItems.setOnItemClickListener { _, _, position, _ ->
            val choice = browse.items.getItem(position)
            browse.restoreScroll = false
            if (isMetadata) {
                val entry = choice.entry ?: return@setOnItemClickListener
                cachedEntry = entry
                model.dispatch(DirectoryIntent.Select(INTERFACE_DETAILS, entry.id))
                capability = null
                navigate(INTERFACE_DETAILS)
            } else if (choice.sampleId != null) {
                val detail = browseDetails[route] ?: return@setOnItemClickListener
                model.dispatch(DirectoryIntent.Select(detail, choice.sampleId))
                navigate(detail)
            }
        }
        if (!isMetadata && browse.restoreScroll) {
            layout.directoryItems.setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) {
                    if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) browse.restoreScroll = false
                }

                override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) = Unit
            })
        }
        layout.directoryClear.setOnClickListener { layout.directorySearch.text.clear() }
        layout.directoryMore.setOnClickListener {
            requestMore(browse)
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (current !== browse) return
                setFilter(browse, DirectoryIntent.Search(route, s.toString()))
            }
        }
        layout.directorySearch.addTextChangedListener(watcher)
        layout.directorySearch.tag = watcher
        if (isMetadata) {
            val needsAnchor = browse.restoreScroll && browse.scroll.first >= entries.size
            if (ui.load != DirectoryLoad.FAILED && (entries.isEmpty() || needsAnchor)) requestMore(browse)
        } else if (browse.restoreScroll) {
            model.dispatch(DirectoryIntent.Reveal(route, browse.scroll.first))
        }
        val pageOwner = requireNotNull(layout.root.findViewTreeLifecycleOwner())
        browse.observer = pageOwner.lifecycleScope.launch {
            pageOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var last: DirectoryUi? = null
                model.state.collect { next ->
                    val previous = last
                    last = next
                    if (current === browse && (previous == null || next.page(route) != previous.page(route) ||
                        (isMetadata && (next.load != previous.load || next.nextOffset != previous.nextOffset)))) refresh()
                }
            }
        }
    }

    private fun checkedGroup(browse: Browse) {
        val index = browse.groups.items.indexOfFirst { it.key == ui.page(browse.route).filter.group }
        if (index >= 0) browse.layout.directoryGroups.setItemChecked(index, true)
    }

    private fun setFilter(browse: Browse, intent: DirectoryIntent.ChangeFilter) {
        val before = ui.page(browse.route).filter
        if (intent.applyTo(before) == before) return
        if (browse.route == INTERFACE_CATALOG) entries = ArrayList()
        browse.scroll.first = 0
        browse.scroll.top = 0
        browse.restoreScroll = false
        browse.items.items = emptyList()
        browse.layout.directoryItems.setSelection(0)

        model.dispatch(intent)
        if (intent is DirectoryIntent.Group) checkedGroup(browse)
        if (browse.route == INTERFACE_CATALOG) requestMore(browse, debounce = intent is DirectoryIntent.Search)
    }

    private fun closeBrowse() {
        val browse = current ?: return
        current = null
        browse.observer?.cancel()
        captureScroll(browse)
        browse.items.items = emptyList()
        browse.layout.directoryGroups.onItemClickListener = null
        browse.layout.directoryItems.onItemClickListener = null
        browse.layout.directoryItems.setOnScrollListener(null)
        browse.layout.directoryClear.setOnClickListener(null)
        browse.layout.directoryMore.setOnClickListener(null)

        (browse.layout.directorySearch.tag as? TextWatcher)?.let(browse.layout.directorySearch::removeTextChangedListener)
        browse.layout.directorySearch.tag = null
        cancelPending()
        if (browse.route == INTERFACE_CATALOG) model.dispatch(DirectoryIntent.CancelLoad)
    }

    private fun captureScroll(browse: Browse) {
        val list = browse.layout.directoryItems
        if (!browse.restoreScroll) list.getChildAt(0)?.let { first ->
            browse.scroll.first = list.firstVisiblePosition
            browse.scroll.top = first.top
        }
    }

    private fun restoreScroll(browse: Browse, complete: Boolean) {
        if (!browse.restoreScroll) return
        val count = browse.items.count
        if (count == 0 || (!complete && browse.scroll.first >= count)) return
        browse.restoreScroll = false
        browse.layout.directoryItems.setSelectionFromTop(minOf(browse.scroll.first, count - 1), browse.scroll.top)
    }

    private fun cancelPending() {
        generation++
        pending?.let(handler::removeCallbacks)
        pending = null
        work?.cancel(true)
        work = null
    }

    private fun requestMore(browse: Browse, debounce: Boolean = false) {
        val effect = model.dispatch(DirectoryIntent.More(browse.route, debounce)) as? DirectoryEffect.Load ?: return
        cancelPending()
        val token = generation
        val task = Runnable {
            work = executor.submit {
                val page = try {
                    catalog.page(effect.filter.query, effect.filter.group, effect.offset, DIRECTORY_PAGE_SIZE)
                } catch (_: RuntimeException) { null }
                handler.post {
                    if (token != generation || current !== browse) return@post
                    if (page == null) model.dispatch(DirectoryIntent.PageFailed)
                    else {
                        val context = browse.layout.root.context
                        page.entries.mapTo(entries) { entry ->
                            val note = listOf(context.coverage(entry), entry.id, entry.scope)
                                .filter(String::isNotBlank).joinToString(" · ")
                            Choice(Caption(entry.name, note), entry)
                        }

                        if (page.entries.isNotEmpty() && browse.items.items === entries) {
                            browse.items.notifyDataSetChanged()
                        }
                        model.dispatch(DirectoryIntent.PageLoaded(page.nextOffset))
                        if (browse.restoreScroll && browse.scroll.first >= entries.size && page.nextOffset != null) {
                            requestMore(browse)
                        }
                    }
                }
            }
        }
        pending = task
        handler.postDelayed(task, if (effect.debounce) SEARCH_DELAY_MS else 0L)
    }

    private fun fetchCapability(root: View) {
        val id = ui.selected[INTERFACE_DETAILS] ?: return
        if (capability?.meta?.id == id) return
        cancelPending()
        val token = generation
        work = executor.submit {
            val found = try { catalog.capability(id) } catch (_: RuntimeException) { null }
            handler.post {
                if (token != generation || detail?.layout?.root !== root || ui.selected[INTERFACE_DETAILS] != id) return@post
                if (found != null) cachedEntry = found.meta
                capability = found
                refresh()
            }
        }
    }

    private fun renderMetadata(browse: Browse) = with(browse.layout) {
        val context = root.context
        val state = ui

        if (browse.items.items !== entries) browse.items.items = entries
        restoreScroll(browse, state.nextOffset == null)
        directorySummary.setDriveText(when {
            state.load == DirectoryLoad.LOADING -> context.getString(R.string.directory_loading)
            state.load == DirectoryLoad.FAILED -> context.getString(R.string.directory_error)
            entries.isEmpty() -> context.getString(R.string.directory_no_matches)
            else -> context.getString(R.string.directory_loaded_count, entries.size)
        })
        directoryMore.visibility = if (state.nextOffset == null) View.GONE else View.VISIBLE
        directoryMore.isEnabled = state.load != DirectoryLoad.LOADING
        directoryMore.setText(if (state.load == DirectoryLoad.FAILED) R.string.directory_retry else R.string.directory_more)
    }

    private fun renderProduct(browse: Browse, readings: ReadingUi) = with(browse.layout) {
        val context = root.context
        val filter = ui.page(browse.route).filter
        if (browse.productEpoch != readings.epoch || browse.productRevision != readings.revision) {
            val sections = browse.product.sections(context, browse.route, readings.rows)
            browse.productEpoch = readings.epoch
            browse.productRevision = readings.revision
            if (sections != browse.sections) {
                browse.sections = sections
                browse.filtered = null
            }
        }
        if (browse.filtered != filter) {
            browse.filtered = filter
            browse.matches = buildList {
                for (section in browse.sections) if (filter.includes(section.name)) {
                    for (row in section.rows) if (filter.includes(row.label)) add(row)
                }
            }
        }
        val matches = browse.matches
        val count = ui.page(browse.route).productLimit
        val shown = minOf(count, matches.size)
        if (browse.paintedMatches !== matches || browse.items.count != shown) {
            browse.paintedMatches = matches
            browse.items.items = matches.subList(0, shown).map { sample ->
                Choice(Caption(sample.label, context.sampleValue(sample)), sampleId = sample.id)
            }
        }

        restoreScroll(browse, complete = false)
        directorySummary.setDriveText(when {
            matches.isNotEmpty() -> context.getString(R.string.directory_loaded_count, browse.items.count)
            browse.sections.any { it.rows.isNotEmpty() } -> context.getString(R.string.directory_no_matches)
            browse.route in audioRoutes -> context.getString(R.string.directory_audio_no_readings)
            else -> context.getString(R.string.directory_no_readings)
        })
        directoryMore.visibility = if (matches.size > count) View.VISIBLE else View.GONE
    }

    private fun drawProductDetail(detail: Detail, route: ReviewRoute, rows: Map<String, Reading>) = with(detail.layout) {
        val context = root.context
        val origin = selectedSampleOrigin.getValue(route)
        val id = ui.selected[route]
        val sample = id?.let { detail.product.sample(context, origin, it, rows) }
        val last = detail.renderedSample
        if (last != null && last.first == id && last.second == sample) return@with
        detail.renderedSample = id to sample
        directoryDetailTitle.setDriveText(sample?.display?.label ?: context.getString(R.string.directory_heading_details))
        directoryDetailMetadata.visibility = View.GONE
        directoryReadEntry.visibility = View.GONE
        directoryReadEntryState.visibility = View.GONE
        directoryDetailObservation.setDriveText(sample?.let { context.observation(it.observedAtMillis, context.sampleValue(it.display)) }
            ?: context.getString(if (id == null) R.string.directory_select_entry else R.string.directory_no_readings))
    }

    private fun drawMetadataDetail(
        detail: Detail, readings: ReadingUi,
    ): Unit = with(detail.layout) {
        val context = root.context
        val entry = selectedEntry
        val cap = capability?.takeIf { it.meta.id == entry?.id }
        val canQuery = cap != null && PreviewReadChecks.manualSection(cap) != null
        val grant = cap?.access(entry?.requiredPermission?.takeIf(String::isNotBlank)?.let { name ->
            readings.permission(name)?.let { mapOf(name to it) }
        }.orEmpty())
        val header = DetailHeader(entry, cap, grant)
        val headerChanged = detail.header != header
        if (headerChanged) {
            if (detail.header?.entry !== entry) detail.observations = entry?.let(::EntryObservations)
            detail.header = header
            directoryDetailTitle.setDriveText(entry?.name ?: context.getString(R.string.directory_heading_details))
            directoryDetailMetadata.visibility = if (entry == null) View.GONE else View.VISIBLE
            if (entry != null) directoryDetailMetadata.setDriveText(context.detailMetadata(entry, cap, grant))
            directoryReadEntry.visibility = if (canQuery) View.VISIBLE else View.GONE
            directoryReadEntryState.visibility = directoryReadEntry.visibility
            directoryReadEntry.setOnClickListener(if (cap == null || !canQuery) null else View.OnClickListener {
                val effect = model.dispatch(DirectoryIntent.ReadSelected) as? DirectoryEffect.Read
                if (this@SdkDirectoryReview.detail === detail && effect?.id == cap.meta.id && checks.canStart) checks.startEntry(cap)
            })
            if (entry == null) directoryDetailObservation.setText(R.string.directory_select_entry)
        }
        if (entry == null) return@with
        if (canQuery) {
            val report = checks.entry(entry.id)
            val canStart = checks.canStart
            val inProgress = checks.inProgress
            if (headerChanged || detail.report !== report || detail.canStart != canStart || detail.inProgress != inProgress) {
                detail.report = report
                detail.canStart = canStart
                detail.inProgress = inProgress
                directoryReadEntry.isEnabled = canStart
                directoryReadEntryState.setDriveText(if (report != null) buildString {
                    append(context.getString(R.string.check_read_entry_state, context.getString(report.outcome.label)))
                    val matched = report.rows.filter { !it.receipt }
                    if (matched.isEmpty() && report.outcome != PreviewReadChecks.Outcome.RUNNING)
                        append('\n').append(context.getString(R.string.check_read_entry_no_value))
                    for (row in matched) append('\n').append(row.label).append("：").append(context.checkValue(row))
                } else context.getText(if (canStart) R.string.check_read_entry_caption else
                    if (inProgress) R.string.dev_check_in_progress else R.string.check_read_entry_disabled))
            }
        }
        detail.observations?.let { observations ->
            observations.changed(readings)?.let { observed ->
                directoryDetailObservation.setDriveText(context.observations(observed, observations.linked != null))
            }
        }
    }

    private fun Context.detailMetadata(entry: CatalogEntry, cap: HeadUnitCapability?, grant: CapabilityAccess?): String =
        buildList {
            val context = this@detailMetadata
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
        }.joinToString("\n")

    private fun Context.observations(observed: List<Reading>, associated: Boolean): String {
        if (observed.isEmpty()) return getString(R.string.directory_no_readings)
        return buildList {
            add(getString(if (associated) R.string.check_public_association else R.string.directory_observations))
            for (row in observed.take(DETAIL_LIMIT)) {
                val sample = DirectorySample(row.id, row.label, if (row.expired) DataState.UNAVAILABLE else row.state,
                    if (row.isReceiptOnly()) null else SdkProductDirectory.displayValue(this@observations, row),
                    row.observedAtMillis, row.isReceiptOnly())
                add(getString(R.string.directory_label_value, sample.display.label, observation(sample.observedAtMillis, sampleValue(sample.display))))
            }
            if (observed.size > DETAIL_LIMIT) add(getString(R.string.directory_observations_capped, DETAIL_LIMIT))
        }.joinToString("\n")
    }

    private fun Context.label(resource: Int, value: String): String =
        getString(R.string.directory_label_value, getString(resource), value.ifBlank { getString(R.string.directory_empty_value) })

    private fun Context.observation(at: Long, content: String): String =
        if (at > 0L) getString(R.string.directory_observation_at, content, DateFormat.format("HH:mm:ss", at)) else content

    private fun Context.sampleValue(sample: DirectoryDisplay): String {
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

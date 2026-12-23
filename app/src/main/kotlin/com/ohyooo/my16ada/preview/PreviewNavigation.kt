package com.ohyooo.my16ada.preview

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.Parcelable
import android.util.SparseArray
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.EditText
import android.widget.ScrollView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ActivityPreviewBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import kotlin.math.roundToInt


internal class PreviewNavigation(
    private val activity: Activity,
    private val ui: ActivityPreviewBinding,
    private val openModal: (ReviewPage) -> Unit,
    private val openCamera: () -> Unit,
    private val pageSelected: (ReviewPage) -> Unit,
    private val bindPage: (View, ReviewPage) -> BoundPage,
    private val onPageAttached: (ReviewPage) -> Unit,
    private val updateContent: (Boolean) -> Unit,
) {
    private class Entry(val page: ReviewPage) {
        var binding: BoundPage? = null
        var saved: SparseArray<Parcelable>? = null
    }

    private val stack = mutableListOf<Entry>()
    private val rail = PreviewRailAdapter(activity.layoutInflater)
    val current: ReviewPage get() = stack.last().page
    val sourceRoot: ReviewRoute get() = ReviewCatalog.rootOf(stack.first().page)
    val currentBinding: BoundPage? get() = stack.lastOrNull()?.binding
    val currentContent: View? get() = currentBinding?.root

    fun attach(savedState: Bundle?) {
        savedState?.getStringArrayList(STACK).orEmpty().forEachIndexed { i, id ->
            val page = ReviewCatalog.routeNamed(id)?.let(ReviewCatalog.byId::get) ?: return@forEachIndexed
            if (!ReviewCatalog.isDialog(page)) stack += Entry(page).apply { saved = savedState?.hierarchyAt(i) }
        }
        if (stack.isEmpty()) stack += Entry(ReviewCatalog.byId.getValue(DRIVING_OVERVIEW))
        rail.setExpanded(null, ReviewCatalog.routeNamed(savedState?.getString(RAIL_EXPANDED)))
        ui.navigationRail.adapter = rail
        ui.navigationRail.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ -> selectRailItem(position) }
        render()
        if (savedState != null) {
            val position = rail.positionOf(savedState.getInt(RAIL_FIRST_ID, View.NO_ID))
            if (position >= 0) ui.navigationRail.setSelectionFromTop(position, savedState.getInt(RAIL_FIRST_TOP))
        }
    }

    @Suppress("DEPRECATION")
    private fun Bundle.hierarchyAt(index: Int): SparseArray<Parcelable>? = getSparseParcelableArray("view$index")

    fun save(outState: Bundle, savePageState: Boolean) {
        outState.putStringArrayList(STACK, ArrayList(stack.map { it.page.id.name }))
        if (savePageState) stack.forEachIndexed { i, entry ->
            val state = entry.binding?.root?.let { view -> SparseArray<Parcelable>().also(view::saveHierarchyState) } ?: entry.saved
            if (state != null) outState.putSparseParcelableArray("view$i", state)
        }
        outState.putString(RAIL_EXPANDED, rail.expanded?.name)
        ui.navigationRail.getChildAt(0)?.let {
            outState.putInt(RAIL_FIRST_ID, it.id)
            outState.putInt(RAIL_FIRST_TOP, it.top)
        }
    }

    private fun selectRoot(id: ReviewRoute) {
        if (rail.expanded != id) rail.setExpanded(ui.navigationRail, null)
        if (current.id == id && stack.size == 1) {
            currentBinding?.root?.let(::scrollToTop)
            return
        }
        stack.clear()
        stack += Entry(ReviewCatalog.byId.getValue(id))
        render()
    }

    private fun selectRailItem(position: Int) {
        val item = rail.getItem(position)
        val parent = rail.parentAt(position)
        if (parent == null) {
            if (current.id == item.route && stack.size == 1 && item.children.isNotEmpty()) {
                val list = ui.navigationRail
                val next = item.route.takeUnless { rail.expanded == it }
                rail.setExpanded(list, next)
                if (next != null) list.post {
                    if (rail.expanded != next) return@post
                    val first = rail.positionOf(item.children.first().rowId)
                    val row = list.getChildAt(first - list.firstVisiblePosition)
                    if (first >= 0 && (row == null || row.bottom > list.height)) list.smoothScrollToPosition(first)
                }
                return
            }
            if (item.route == stack.first().page.id && stack.size > 1) {
                while (stack.size > 1) stack.removeAt(stack.lastIndex)
                render()
            } else selectRoot(item.route)
            return
        }

        if (item.route == CAMERA_PREVIEW) {
            if (current.id != parent.route || stack.size != 1) selectRoot(parent.route)
            openCamera()
            return
        }
        if (stack.first().page.id != parent.route) {
            stack.clear()
            stack += Entry(ReviewCatalog.byId.getValue(parent.route))
        } else if (current.id == item.route) return
        val existing = stack.indexOfLast { it.page.id == item.route }
        if (existing >= 0) {
            while (stack.lastIndex > existing) stack.removeAt(stack.lastIndex)
        } else {


            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            stack += Entry(ReviewCatalog.byId.getValue(item.route))
        }
        render()
    }

    fun navigate(id: ReviewRoute) {
        val page = ReviewCatalog.byId[id] ?: return
        if (ReviewCatalog.isDialog(page)) { openModal(page); return }
        if (page.id == current.id) return
        if (page.id in ReviewCatalog.rootIds && page.parent == null) { selectRoot(page.id); return }

        val existing = stack.indexOfLast { it.page.id == page.id || (page.id == VEHICLE_CONNECTION && it.page.base == VEHICLE_CONNECTION) }
        if (existing >= 0) while (stack.lastIndex > existing) stack.removeAt(stack.lastIndex)
        else stack += Entry(page)
        render()
    }

    fun openFromCatalog(page: ReviewPage) {
        val ancestry = mutableListOf<ReviewPage>()
        var child = if (ReviewCatalog.isDialog(page)) ReviewCatalog.byId.getValue(requireNotNull(page.parent)) else page
        ancestry += child
        while (child.base !in ReviewCatalog.rootIds && child.parent != null) {
            child = ReviewCatalog.byId.getValue(requireNotNull(child.parent))
            ancestry += child
        }
        stack.clear()
        ancestry.asReversed().forEach { stack += Entry(it) }
        render()
        if (ReviewCatalog.isDialog(page)) openModal(page)
    }

    fun render() {
        ui.content.removeAllViews()
        ui.fullPage.removeAllViews()
        val entry = stack.last()
        val page = entry.page
        pageSelected(page)
        val full = page.base == CAMERA_PREVIEW
        ui.chrome.visibility = if (full) View.GONE else View.VISIBLE
        ui.fullPage.visibility = if (full) View.VISIBLE else View.GONE
        val container = if (full) ui.fullPage else ui.content
        val binding = entry.binding ?: bindPage(activity.layoutInflater.inflate(page.layout, container, false), page).also {
            entry.saved?.let(it.root::restoreHierarchyState)
            entry.saved = null
            entry.binding = it
        }
        container.addView(binding.root)
        onPageAttached(page)
        if (!full) renderChrome(page)
        updateContent(full)
    }

    private fun renderChrome(page: ReviewPage) {
        ui.pageTitle.setText(ReviewCatalog.byId.getValue(page.base).title)
        ui.homeNote.visibility = if (page.base == DRIVING_OVERVIEW) View.VISIBLE else View.GONE
        ui.back.visibility = if (page.base == DRIVING_OVERVIEW) View.GONE else View.VISIBLE
        ui.back.setText(if (stack.size == 1) R.string.shell_back_home else R.string.shell_back)
        val status = when (page.id) {
            DRIVING_DISCONNECTED -> R.string.shell_offline
            DRIVING_CONNECTING, VEHICLE_CONNECTION_IN_PROGRESS -> R.string.shell_connecting
            else -> R.string.shell_offline
        }
        val canVisit = page.base != VEHICLE_CONNECTION
        ui.session.isClickable = canVisit
        ui.session.isFocusable = canVisit
        updateSessionStatus(status)
        val root = sourceRoot
        if (rail.expanded != root) rail.setExpanded(ui.navigationRail, null)
        rail.select(ui.navigationRail, root, stack.asReversed().map { it.page.base })
    }

    fun updateSessionStatus(status: Int) {
        val label = activity.getText(status)
        val text = if (current.base == VEHICLE_CONNECTION) label else activity.getString(R.string.shell_session_link, label)
        if (ui.session.text != text) ui.session.text = text
    }

    fun clearCachedViews() {

        ui.content.removeAllViews()
        ui.fullPage.removeAllViews()
        stack.forEach { entry -> entry.binding = null; entry.saved = null }
    }

    fun back() {
        val focus = activity.currentFocus
        if (focus is EditText) {
            val visible = Rect().also(ui.root::getWindowVisibleDisplayFrame)
            if (ui.root.rootView.height - visible.bottom > dp(100)) {
                (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(focus.windowToken, 0)
                focus.clearFocus()
                return
            }
        }
        if (currentBinding?.back?.invoke() == true) return
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); render() }
        else if (current.base != DRIVING_OVERVIEW) selectRoot(DRIVING_OVERVIEW)
        else activity.moveTaskToBack(true)
    }

    private fun scrollToTop(view: View) {
        if (view is ScrollView) view.scrollTo(0, 0)
        if (view is ViewGroup) for (i in 0 until view.childCount) scrollToTop(view.getChildAt(i))
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private companion object {
        const val STACK = "pages"
        const val RAIL_EXPANDED = "railExpanded"
        const val RAIL_FIRST_ID = "railFirstId"
        const val RAIL_FIRST_TOP = "railFirstTop"
    }
}

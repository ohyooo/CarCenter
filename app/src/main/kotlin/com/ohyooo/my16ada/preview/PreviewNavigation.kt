package com.ohyooo.my16ada.preview

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ListView
import android.widget.ScrollView
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavHostController
import androidx.navigation.Navigator
import androidx.navigation.createGraph
import androidx.navigation.fragment.FragmentNavigator
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.fragment.fragment
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ActivityPreviewBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.driving.RecordHistoryAnchor
import com.ohyooo.my16ada.preview.driving.recordHistoryAnchor
import com.ohyooo.my16ada.preview.ui.BoundPage
import com.ohyooo.my16ada.preview.ui.statusLabel
import kotlin.math.roundToInt

private val NavDestination.pageRoute get() = ReviewRoute.valueOf(requireNotNull(route))

internal class PreviewNavHost : NavHostFragment() {

    @Navigator.Name("fragment")
    private class Pages(host: PreviewNavHost) :
        FragmentNavigator(host.requireContext(), host.childFragmentManager, host.id) {
        val entries get() = state.backStack.value
    }

    private lateinit var pages: Pages
    val routes get() = pages.entries.map { it.destination.pageRoute }
    val firstRoute get() = pages.entries.first().destination.pageRoute

    override fun onCreateNavHostController(navHostController: NavHostController) {
        super.onCreateNavHostController(navHostController)
        pages = Pages(this)
        navHostController.navigatorProvider.addNavigator(pages)
    }
}

internal class PreviewNavigation(
    private val activity: PreviewActivity,
    private val ui: ActivityPreviewBinding,
    private val openModal: (ReviewPage) -> Unit,
    private val openCamera: () -> Unit,
    private val railSelected: (NavigationIntent.Rail) -> Unit,
    private val pageSelected: (ReviewPage) -> Unit,
    private val bindPage: (View, ReviewPage) -> BoundPage,
    private val onPageAttached: (ReviewPage) -> Unit,
    private val onPageDetached: (ReviewRoute) -> Unit,
    private val updateContent: () -> Unit,
) {
    private lateinit var host: PreviewNavHost
    private val controller get() = host.navController
    private val normalParent = ui.content.parent as ViewGroup
    private val normalParams = ui.content.layoutParams
    private val viewports = mutableMapOf<ReviewRoute, Bundle>()
    private var active: PreviewPageFragment? = null
    private class PendingWindow(val entry: NavBackStackEntry, val replaced: PreviewPageFragment?, val open: () -> Unit)
    private var pendingWindow: PendingWindow? = null
    private val rail = PreviewRailAdapter(activity.layoutInflater)
    private var sessionLabel = 0
    private var sessionLinked = false
    val current: ReviewPage get() = ReviewCatalog.byId.getValue(requireNotNull(controller.currentDestination).pageRoute)
    val sourceRoot: ReviewRoute get() = ReviewCatalog.rootOf(ReviewCatalog.byId.getValue(host.firstRoute))
    val currentBinding: BoundPage? get() = active?.takeIf { it.route == current.id }?.binding
    val currentContent: View? get() = currentBinding?.root

    fun attach(savedState: Bundle?) {
        ui.navigationRail.adapter = rail
        ui.navigationRail.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            railSelected(NavigationIntent.Rail(rail.getItem(position), rail.parentAt(position)))
        }
        val manager = activity.supportFragmentManager
        host = manager.findFragmentById(R.id.content) as? PreviewNavHost ?: PreviewNavHost().also {
            manager.beginTransaction().replace(R.id.content, it).commitNow()
        }
        controller.graph = controller.createGraph(startDestination = DRIVING_OVERVIEW.name, route = "preview") {
            for (page in ReviewCatalog.pages) {
                if (ReviewCatalog.isDialog(page)) continue
                fragment<PreviewPageFragment>(page.id.name) {
                    argument(PAGE_ROUTE) { defaultValue = page.id.name }
                }
            }
        }
        if (savedState != null) {
            host.routes.forEach { route ->
                savedState.getBundle("viewport.$route")?.let { viewports[route] = it }
            }
            rail.setExpanded(null, ReviewCatalog.routeNamed(savedState.getString(RAIL_EXPANDED)))
            val position = rail.positionOf(savedState.getInt(RAIL_FIRST_ID, View.NO_ID))
            if (position >= 0) ui.navigationRail.setSelectionFromTop(position, savedState.getInt(RAIL_FIRST_TOP))
        }
    }

    fun save(outState: Bundle) {
        host.routes.forEach { route ->
            val viewport = viewports[route] ?: if (route == current.id) captureViewport() else null
            if (viewport != null && !viewport.isEmpty) outState.putBundle("viewport.$route", viewport)
        }
        outState.putString(RAIL_EXPANDED, rail.expanded?.name)
        ui.navigationRail.getChildAt(0)?.let {
            outState.putInt(RAIL_FIRST_ID, it.id)
            outState.putInt(RAIL_FIRST_TOP, it.top)
        }
    }

    fun navigate(destination: NavigationIntent) {
        if (host.childFragmentManager.isStateSaved) return
        cancelPendingWindow()
        when (destination) {
            is NavigationIntent.Open -> open(ReviewCatalog.byId.getValue(destination.route))
            is NavigationIntent.Rail -> selectRail(destination.item, destination.parent)
            is NavigationIntent.Review -> review(ReviewCatalog.byId.getValue(destination.route))
        }
    }

    private fun open(page: ReviewPage) {
        if (ReviewCatalog.isDialog(page)) return openModal(page)
        if (page.id == current.id) return
        if (page.id in ReviewCatalog.rootIds && page.parent == null) return resetTo(page.id)
        val existing = host.routes.lastOrNull {
            it == page.id || (page.id == VEHICLE_CONNECTION && ReviewCatalog.byId.getValue(it).base == VEHICLE_CONNECTION)
        }
        when (existing) {
            null -> push(page.id)
            page.id -> popTo(existing)
            else -> {
                controller.navigate(page.id.name) { popUpTo(existing.name) { inclusive = true } }
                viewports.keys.retainAll(host.routes.toSet())
            }
        }
    }

    private fun push(route: ReviewRoute) {
        if (active?.route == current.id && current.id !in viewports) {
            captureViewport()?.let { viewports[current.id] = it }
        }
        controller.navigate(route.name)
    }

    private fun popTo(route: ReviewRoute) {
        if (route != current.id && controller.popBackStack(route.name, false)) {
            viewports.keys.retainAll(host.routes.toSet())
        }
    }

    private fun resetTo(route: ReviewRoute) {
        viewports.clear()
        controller.navigate(route.name) { popUpTo(controller.graph.id) }
        if (rail.expanded != sourceRoot) rail.setExpanded(ui.navigationRail, null)
    }

    private fun selectRail(item: RailDestination, parent: RailDestination?) {
        val path = host.routes
        if (parent != null) {
            if (item.route == CAMERA_PREVIEW) {
                val mustReset = path.size != 1 || current.id != parent.route
                val replaced = active.takeIf { mustReset }
                if (mustReset) resetTo(parent.route)
                openWhenAttached(replaced, openCamera)
            } else if (path.first() == parent.route && item.route in path) {
                popTo(item.route)
            } else {
                if (path.first() != parent.route) resetTo(parent.route) else popTo(parent.route)
                push(item.route)
            }
            return
        }
        if (path.first() != item.route) return resetTo(item.route)
        if (path.size > 1) return popTo(item.route)
        if (item.children.isEmpty()) {
            currentContent?.let(::scrollToTop)
            return
        }
        val expanded = item.route.takeUnless { rail.expanded == it }
        val list = ui.navigationRail
        rail.setExpanded(list, expanded)
        if (expanded != null) list.post {
            if (rail.expanded != expanded) return@post
            val first = rail.positionOf(item.children.first().rowId)
            val row = list.getChildAt(first - list.firstVisiblePosition)
            if (first >= 0 && (row == null || row.bottom > list.height)) list.smoothScrollToPosition(first)
        }
    }

    private fun review(page: ReviewPage) {
        val dialog = ReviewCatalog.isDialog(page)
        val start = if (dialog) ReviewCatalog.byId.getValue(requireNotNull(page.parent)) else page
        val ancestry = generateSequence(start) { child ->
            if (child.base in ReviewCatalog.rootIds) null else child.parent?.let(ReviewCatalog.byId::getValue)
        }.toList().asReversed()
        val replaced = active
        resetTo(ancestry.first().id)
        ancestry.drop(1).forEach { controller.navigate(it.id.name) }
        if (dialog) openWhenAttached(replaced) { openModal(page) }
    }

    private fun openWhenAttached(replaced: PreviewPageFragment?, open: () -> Unit) {
        val entry = controller.currentBackStackEntry ?: return
        pendingWindow = PendingWindow(entry, replaced, open)
        deliverPendingWindow()
    }

    fun cancelPendingWindow() { pendingWindow = null }

    private fun deliverPendingWindow() {
        val pending = pendingWindow ?: return
        val page = active ?: return
        if (page === pending.replaced || currentBinding == null || controller.currentBackStackEntry !== pending.entry) return

        ui.root.post {
            if (pendingWindow !== pending || active !== page ||
                host.childFragmentManager.primaryNavigationFragment !== page) return@post
            pendingWindow = null
            if (controller.currentBackStackEntry === pending.entry && currentBinding != null &&
                !activity.isFinishing && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                !activity.supportFragmentManager.isStateSaved && !activity.dialogs.isShowing) pending.open()
        }
    }

    private fun captureViewport(): Bundle? {
        val fragment = active ?: return null
        val root = fragment.binding?.root ?: return null
        if (fragment.route == LOCATION_DETAILS) return null
        return Bundle().apply { saveViewport(root, "0", this) }
    }

    fun attachPage(fragment: PreviewPageFragment) {
        if (fragment.route != current.id) return
        active?.takeUnless { it === fragment }?.let(::detachPage)
        active = fragment
        render()
    }

    fun detachPage(fragment: PreviewPageFragment) {
        if (active !== fragment) return
        active = null
        if (fragment.binding != null) onPageDetached(fragment.route)
    }

    fun render() {
        val fragment = active ?: return
        val page = current
        if (fragment.route != page.id || fragment.binding != null) return
        pageSelected(page)
        val full = page.base == CAMERA_PREVIEW
        ui.chrome.visibility = if (full) View.GONE else View.VISIBLE
        ui.fullPage.visibility = if (full) View.VISIBLE else View.GONE
        val parent = if (full) ui.fullPage else normalParent
        if (ui.content.parent !== parent) {
            (ui.content.parent as ViewGroup).removeView(ui.content)
            if (full) parent.addView(ui.content, -1, -1) else parent.addView(ui.content, normalParams)
        }
        val binding = fragment.bind(page, bindPage)
        val state = viewports[page.id]
        if (state != null) restoreAfterLayout(binding, page.id, state)
        onPageAttached(page)
        if (!full) renderChrome(page)
        updateContent()
        deliverPendingWindow()
    }

    private fun renderChrome(page: ReviewPage) {
        ui.pageTitle.setText(ReviewCatalog.byId.getValue(page.base).title)
        ui.homeNote.visibility = if (page.base == DRIVING_OVERVIEW) View.VISIBLE else View.GONE
        ui.back.visibility = if (page.base == DRIVING_OVERVIEW) View.GONE else View.VISIBLE
        ui.back.setText(if (controller.previousBackStackEntry == null) R.string.shell_back_home else R.string.shell_back)
        val canVisit = page.base != VEHICLE_CONNECTION
        ui.session.isClickable = canVisit
        ui.session.isFocusable = canVisit
        rail.select(ui.navigationRail, sourceRoot, host.routes.asReversed().map { ReviewCatalog.byId.getValue(it).base })
    }

    fun updateSessionStatus(state: PreviewUiState) {
        val page = current
        val status = when {
            state.connection.active || !state.reviewMode || page.id == SYSTEM_STATISTICS_ROOT_DISABLED -> state.connection.phase.statusLabel
            page.id == DRIVING_CONNECTING || page.id == VEHICLE_CONNECTION_IN_PROGRESS -> R.string.shell_connecting
            else -> R.string.shell_offline
        }
        val linked = page.base != VEHICLE_CONNECTION
        if (sessionLabel == status && sessionLinked == linked) return
        val label = activity.getText(status)
        ui.session.text = if (linked) activity.getString(R.string.shell_session_link, label) else label
        sessionLabel = status
        sessionLinked = linked
    }

    fun clearCachedViews() {

        cancelPendingWindow()
        active?.takeIf { it.binding != null }?.let { page ->
            page.clearContent()
            onPageDetached(page.route)
        }
        viewports.clear()
    }

    fun back() {
        cancelPendingWindow()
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
        if (host.childFragmentManager.isStateSaved) return
        when {
            controller.previousBackStackEntry != null -> {
                viewports.remove(current.id)
                controller.popBackStack()
            }
            current.base != DRIVING_OVERVIEW -> resetTo(DRIVING_OVERVIEW)
            else -> activity.moveTaskToBack(true)
        }
    }

    private fun scrollToTop(view: View) {
        if (view is ScrollView) view.scrollTo(0, 0)
        if (view is ViewGroup) for (i in 0 until view.childCount) scrollToTop(view.getChildAt(i))
    }


    private fun saveViewport(view: View, path: String, state: Bundle) {
        when (view) {
            is ListView -> {
                if (view.isSaveEnabled && view.id != R.id.directory_items && view.id != R.id.directory_groups) {
                    val anchor = if (view.id == R.id.trip_record_list) view.recordHistoryAnchor else null
                    val offset = anchor?.let { intArrayOf(it.position, it.top) }
                        ?: view.getChildAt(0)?.let { intArrayOf(view.firstVisiblePosition, it.top) }
                    if (offset != null) {
                        state.putIntArray(if (view.id == R.id.trip_record_list) RECORD_HISTORY_VIEWPORT else path, offset)
                    }
                }
                return
            }
            is ScrollView, is HorizontalScrollView -> if (view.scrollX != 0 || view.scrollY != 0) {
                state.putIntArray(path, intArrayOf(view.scrollX, view.scrollY))
            }
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) saveViewport(view.getChildAt(i), "$path.$i", state)
    }

    private fun restoreViewport(view: View, path: String, state: Bundle) {
        val offset = state.getIntArray(path)
        when (view) {
            is ListView -> {
                if (offset != null && offset[0] < view.count) view.setSelectionFromTop(offset[0], offset[1])
                return
            }
            is ScrollView, is HorizontalScrollView -> if (offset != null) view.scrollTo(offset[0], offset[1])
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) restoreViewport(view.getChildAt(i), "$path.$i", state)
    }

    private fun restoreAfterLayout(binding: BoundPage, route: ReviewRoute, state: Bundle) {
        val root = binding.root
        if (route == DRIVING_RECORD_HISTORY) {

            val offset = state.getIntArray(RECORD_HISTORY_VIEWPORT)
                ?: state.getIntArray(LEGACY_RECORD_HISTORY_VIEWPORT)
            if (offset?.size == 2) {
                val list: ListView = root.findViewById(R.id.trip_record_list)
                list.recordHistoryAnchor = RecordHistoryAnchor(offset[0], offset[1])
                val cancel = View.OnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) list.recordHistoryAnchor = null
                    false
                }
                list.setOnTouchListener(cancel)
                root.findViewById<View>(R.id.trip_record_history_empty).setOnTouchListener(cancel)
            }
            viewports.remove(route)
            return
        }
        val observer = root.viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                (if (observer.isAlive) observer else root.viewTreeObserver).removeOnPreDrawListener(this)
                if (currentBinding === binding && viewports[route] === state) {
                    restoreViewport(root, "0", state)
                    viewports.remove(route)
                }
                return true
            }
        })
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private companion object {
        const val RAIL_EXPANDED = "railExpanded"
        const val RAIL_FIRST_ID = "railFirstId"
        const val RAIL_FIRST_TOP = "railFirstTop"
        const val RECORD_HISTORY_VIEWPORT = "recordHistoryViewport"
        const val LEGACY_RECORD_HISTORY_VIEWPORT = "0.2.0"
    }
}

package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.ListView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs


public class PreviewReviewInstrumentation : Instrumentation() {
    private var fontScaleArgument = "1.0"
    private var offlineFeaturesRequested = false

    public override fun onCreate(arguments: Bundle?): Unit {
        super.onCreate(arguments)
        fontScaleArgument = arguments?.getString(FONT_SCALE_KEY) ?: "1.0"
        offlineFeaturesRequested = arguments?.getString(OFFLINE_FEATURE_KEY) == "true"
        start()
    }

    public override fun onStart(): Unit {
        val failures = mutableListOf<String>()
        var activity: PreviewActivity? = null
        var planned = 0
        var examined = 0
        var passed = 0
        var navigationPassed = false
        var featuresChecked = 0
        var featuresPassed = 0
        var appliedFontScale: Float? = null
        val started = SystemClock.elapsedRealtime()
        previewOfflineForDeviceTest = true
        try {
            val requested = fontScaleArgument.toFloatOrNull()?.takeIf { it in FONT_SCALES }
                ?: error("previewFontScale must be 1.0, 1.3 or 1.5")
            if (offlineFeaturesRequested) check(Build.VERSION.SDK_INT == 17 && Build.HARDWARE == "goldfish") {
                "Local feature exercises are restricted to the isolated API 17 goldfish emulator"
            }
            reviewFontScaleForDeviceTest = requested
            val routes = ReviewCatalog.pages.toList()
            planned = routes.size
            verifyCatalog(routes)
            val launch = Intent(targetContext, PreviewActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val preview = startActivitySync(launch) as PreviewActivity
            activity = preview
            awaitSurface(preview, ReviewRoute.DRIVING_OVERVIEW)
            appliedFontScale = onMain {
                requireOffline(preview)
                val applied = preview.resources.configuration.fontScale
                check(abs(applied - requested) < 0.01f) { "Preview font scale requested $requested but got $applied" }
                val review: View? = preview.findViewById(R.id.review)
                check(review?.isShown == true) { "The preview module lost its review entry" }
                applied
            }
            try {
                verifyNavigation(preview)
                navigationPassed = true
            } catch (failure: Throwable) {
                if (failure is VirtualMachineError || failure is ThreadDeath ||
                    failure is MainThreadUnresponsive || failure is UnexpectedLiveSession) throw failure
                failures.add("Navigation rail: ${describe(failure)}")
            }
            for (page in routes) {
                examined++
                status(page.id, STATUS_START, "CHECKING ${page.id}")
                try {
                    val layoutMs = checkRoute(preview, page)
                    passed++
                    status(page.id, STATUS_PASS, "PASS ${page.id}  layout_ready_ms=$layoutMs")
                } catch (failure: Throwable) {
                    if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                    val message = "${page.id}: ${describe(failure)}"
                    failures.add(message)
                    status(page.id, STATUS_FAIL, "FAIL $message")

                    if (failure is MainThreadUnresponsive || failure is UnexpectedLiveSession) break
                }
            }
            if (examined != routes.size) failures.add("Only $examined of ${routes.size} routes could be checked")
            if (offlineFeaturesRequested && examined == routes.size) {
                val local = PreviewOfflineFeatureChecks(
                    preview,
                    onMain = { action -> onMain { requireOffline(preview); action(); requireOffline(preview) } },
                    open = { id ->
                        onMain { requireOffline(preview); preview.openReviewForDeviceTest(ReviewCatalog.byId.getValue(id)) }
                        awaitSurface(preview, id)
                    },
                    await = { id -> awaitSurface(preview, id) },
                )
                for (test in local.cases()) {
                    featuresChecked++
                    status(test.route, STATUS_START, "OFFLINE_FEATURE CHECKING ${test.name}")
                    try {
                        test.run()
                        featuresPassed++
                        status(test.route, STATUS_PASS, "OFFLINE_FEATURE PASS ${test.name}")
                    } catch (failure: Throwable) {
                        if (failure is VirtualMachineError || failure is ThreadDeath ||
                            failure is MainThreadUnresponsive || failure is UnexpectedLiveSession) throw failure
                        val error = "${test.name}: ${describe(failure)}"
                        failures.add(error)
                        status(test.route, STATUS_FAIL, "OFFLINE_FEATURE FAIL $error")
                    }
                }
            }
        } catch (failure: Throwable) {
            if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
            failures.add("Runner: ${describe(failure)}")
        } finally {
            try {
                activity?.let { preview -> onMain { preview.finish() } }
            } catch (failure: Throwable) {
                if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                failures.add("Preview close: ${describe(failure)}")
            } finally {
                reviewFontScaleForDeviceTest = null
                previewOfflineForDeviceTest = false
            }
            val ok = navigationPassed && planned > 0 && examined == planned && passed == planned && failures.isEmpty()
            val summary = buildString {
                append(if (ok) "CAR_CENTER_PREVIEW_CHECK PASSED" else "CAR_CENTER_PREVIEW_CHECK FAILED")
                append("\nfont_scale=").append(appliedFontScale ?: "unverified")
                append("\nnavigation_rail=").append(if (navigationPassed) "PASS" else "FAIL")
                append("\nchecked=").append(examined).append(" passed=").append(passed)
                append(" elapsed_ms=").append(SystemClock.elapsedRealtime() - started)
                if (offlineFeaturesRequested) append("\nOFFLINE_FEATURE checked=").append(featuresChecked)
                    .append(" passed=").append(featuresPassed)
                append("\nOffline preview only: no manual connect or vehicle operations.")
                failures.forEach { append("\n").append(it) }
                append("\n")
            }
            val results = Bundle().apply {
                putString(REPORT_KEY_STREAMRESULT, summary)
                appliedFontScale?.let { putFloat("preview_font_scale", it) }
                putBoolean("preview_navigation_passed", navigationPassed)
                putInt("preview_routes_checked", examined)
                putInt("preview_routes_passed", passed)
                putInt("preview_checks_failed", failures.size)
                if (offlineFeaturesRequested) {
                    putInt("preview_offline_features_checked", featuresChecked)
                    putInt("preview_offline_features_passed", featuresPassed)
                }
            }
            finish(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, results)
        }
    }

    private fun verifyCatalog(routes: List<ReviewPage>) {
        val ids = routes.map { it.id }
        check(ids.isNotEmpty() && ids.toSet().size == ids.size) { "Missing or duplicate catalog routes" }
        check(ids.toSet() == ReviewRoute.entries.toSet()) { "Catalog and route declarations differ" }
        routes.forEach { page ->
            check(page.layout != 0 && page.title != 0 && page.base in ids) { "Incomplete catalog route ${page.id}" }
            val sources = page.dataSources
            check(sources.appOwned || sources.sdk.isNotEmpty()) { "Missing data source for ${page.id}" }
            val ancestors = mutableSetOf(page.id)
            var parent = page.parent
            while (parent != null) {
                check(ancestors.add(parent)) { "Catalog parent cycle for ${page.id}" }
                val entry = checkNotNull(ReviewCatalog.byId[parent]) { "Missing catalog parent for ${page.id}" }
                check(!ReviewCatalog.isDialog(entry)) { "Catalog dialog parent for ${page.id}" }
                parent = entry.parent
            }
        }
    }

    private fun verifyNavigation(preview: PreviewActivity) {
        onMain {
            requireOffline(preview)
            val rail = navigationRail(preview)
            verifyRailAdapterBinding(rail)
            verifyRailOverflowFixture(rail)
            verifyCollapsedRailViewport(rail)
        }
        for (destination in railDestinations) {
            clickRailRow(preview, destination.rowId)
            awaitSurface(preview, destination.route)
            onMain {
                requireOffline(preview)
                val rail = navigationRail(preview)
                verifyRailSelection(rail, destination.route, requireVisible = true)
                verifyRailExpansion(rail, null)
            }
            if (destination.children.isNotEmpty()) {
                clickRailRow(preview, destination.rowId)
                awaitSurface(preview, destination.route)
                onMain { verifyRailExpansion(navigationRail(preview), destination) }
                clickRailRow(preview, destination.rowId)
                awaitSurface(preview, destination.route)
                onMain { verifyRailExpansion(navigationRail(preview), null) }
            }
        }
        val settings = railDestinations.single { it.route == ReviewRoute.SETTINGS }
        clickRailRow(preview, R.id.rail_settings)
        onMain { verifyRailExpansion(navigationRail(preview), settings) }
        clickRailRow(preview, R.id.rail_background)
        awaitSurface(preview, ReviewRoute.STARTUP_AND_BACKGROUND)
        pressRailBack(preview)
        awaitSurface(preview, ReviewRoute.SETTINGS)
        onMain { verifyRailExpansion(navigationRail(preview), settings) }
        onMain {
            val root = checkNotNull(preview.surfaceForDeviceTest())
            for (id in listOf(R.id.st_privacy, R.id.st_update, R.id.st_developer)) {
                checkNotNull(root.findViewById<View>(id)) { "A Settings action was removed from the main pane: $id" }
            }
            check(root.findViewById<View>(R.id.st_camera_link)?.performClick() == true) {
                "Settings camera linkage entry is missing from the main pane"
            }
        }
        awaitSurface(preview, ReviewRoute.CAMERA_LINK_SETTINGS)
        pressRailBack(preview)
        awaitSurface(preview, ReviewRoute.SETTINGS)
        onMain {
            val information: View? = preview.surfaceForDeviceTest()?.findViewById(R.id.st_info)
            check(information?.performClick() == true) { "Settings information entry is missing" }
        }
        awaitSurface(preview, ReviewRoute.HEAD_UNIT_INFORMATION)
        pressRailBack(preview)
        awaitSurface(preview, ReviewRoute.SETTINGS)

        clickRailRow(preview, R.id.rail_camera)
        awaitSurface(preview, ReviewRoute.CAMERA_OVERVIEW)
        clickRailRow(preview, R.id.rail_camera)
        clickRailRow(preview, R.id.rail_camera_link)
        awaitSurface(preview, ReviewRoute.CAMERA_LINK_SETTINGS)
        pressRailBack(preview)
        awaitSurface(preview, ReviewRoute.CAMERA_OVERVIEW)
    }

    @Suppress("DEPRECATION")
    private fun pressRailBack(preview: PreviewActivity) = onMain {
        requireOffline(preview)
        preview.onBackPressed()
    }

    private fun clickRailRow(preview: PreviewActivity, rowId: Int) {
        val position = onMain {
            requireOffline(preview)
            val rail = navigationRail(preview)
            val adapter = checkNotNull(rail.adapter as? PreviewRailAdapter)
            adapter.positionOf(rowId).also {
                check(it >= 0) { "Navigation row $rowId disappeared" }
                if (it !in rail.firstVisiblePosition..rail.lastVisiblePosition) rail.setSelectionFromTop(it, 0)
            }
        }
        clickVisibleRailItem(preview, position)
    }

    private fun clickVisibleRailItem(preview: PreviewActivity, position: Int) {
        val deadline = SystemClock.elapsedRealtime() + LAYOUT_TIMEOUT_MS
        do {
            val clicked = onMain {
                requireOffline(preview)
                val rail = navigationRail(preview)
                val row = position - rail.firstVisiblePosition
                val child = if (row in 0 until rail.childCount) rail.getChildAt(row) else null
                if (child == null || !child.isShown) false
                else {
                    val id = checkNotNull(rail.adapter).getItemId(position)
                    check(rail.performItemClick(child, position, id)) { "Rail did not handle row $position" }
                    true
                }
            }
            if (clicked) return
            SystemClock.sleep(POLL_MS)
        } while (SystemClock.elapsedRealtime() < deadline)
        error("No visible menu row at position $position")
    }

    private fun checkRoute(preview: PreviewActivity, page: ReviewPage): Long {
        val start = SystemClock.elapsedRealtime()
        onMain {
            requireOffline(preview)
            preview.openReviewForDeviceTest(page)
        }
        awaitSurface(preview, page.id)
        val layoutMs = SystemClock.elapsedRealtime() - start
        if (page.id in typographyReviewRoutes) {
            onMain {
                requireOffline(preview)
                verifyTypographyReview(checkNotNull(preview.surfaceForDeviceTest()), page.id)
            }
        }
        if (page.id == ReviewRoute.TRIP_OVERVIEW) verifyTripNavigation(preview)
        if (page.id == ReviewRoute.DRIVING_SIGNALS) {
            onMain {
                val list = checkNotNull(preview.surfaceForDeviceTest() as? ListView) {
                    "Driving signals surface is not a ListView"
                }
                verifySignalRowReuse(list)
                verifyRailSelection(navigationRail(preview), ReviewCatalog.rootOf(page))
            }
        }

        if (ReviewCatalog.isDialog(page)) {
            onMain {
                requireOffline(preview)
                val cancel: View? = preview.surfaceForDeviceTest()?.findViewById(R.id.dialog_cancel)
                check(cancel?.isShown == true && cancel.isEnabled && cancel.performClick()) {
                    "Dialog has no working Cancel/Back action"
                }
            }
            awaitSurface(preview, checkNotNull(page.parent))
        } else {
            val parent = page.parent?.takeUnless { page.base in ReviewCatalog.rootIds } ?: ReviewRoute.DRIVING_OVERVIEW.takeUnless {
                page.base == ReviewRoute.DRIVING_OVERVIEW
            }
            if (parent != null) {

                @Suppress("DEPRECATION")
                onMain {
                    requireOffline(preview)
                    preview.onBackPressed()
                }
                awaitSurface(preview, parent)
            }
        }
        return layoutMs
    }

    private fun verifyTripNavigation(preview: PreviewActivity) {
        fun press(id: Int) = onMain {
            requireOffline(preview)
            pressTripNavigation(checkNotNull(preview.surfaceForDeviceTest()), id)
        }
        press(R.id.trip_record_tab)
        awaitSurface(preview, ReviewRoute.DRIVING_RECORD_HISTORY)
        onMain {
            requireOffline(preview)
            verifyTripTabs(checkNotNull(preview.surfaceForDeviceTest()), records = true)
        }
        press(R.id.trip_factory_tab)
        awaitSurface(preview, ReviewRoute.TRIP_OVERVIEW)
        onMain {
            requireOffline(preview)
            verifyTripTabs(checkNotNull(preview.surfaceForDeviceTest()), records = false)
        }
        press(R.id.trip_open_history)
        awaitSurface(preview, ReviewRoute.TRIP_A_HISTORY)
        @Suppress("DEPRECATION")
        onMain {
            requireOffline(preview)
            preview.onBackPressed()
        }
        awaitSurface(preview, ReviewRoute.TRIP_OVERVIEW)
    }

    private fun verifySignalRowReuse(list: ListView) {
        val adapter = checkNotNull(list.adapter) { "Driving signals list has no adapter" }
        val another = (1 until adapter.count).firstOrNull { adapter.getItemViewType(it) == adapter.getItemViewType(0) }
            ?: error("Driving signals list has no reusable second row")
        val first = adapter.getView(0, null, list)
        check(adapter.getView(another, first, list) === first) { "Driving signals adapter discarded a compatible recycled row" }
    }

    private fun awaitSurface(preview: PreviewActivity, expected: ReviewRoute) {
        val deadline = SystemClock.elapsedRealtime() + LAYOUT_TIMEOUT_MS
        var observed = "no attached surface"
        do {
            val measured = onMain {
                requireOffline(preview)
                val active = preview.activeReviewForDeviceTest()
                val view = preview.surfaceForDeviceTest()
                observed = "route=$active width=${view?.width ?: 0} height=${view?.height ?: 0}"
                active == expected && view != null && view.windowToken != null && view.isShown &&
                    !view.isLayoutRequested && view.width > 0 && view.height > 0
            }
            if (measured) return
            SystemClock.sleep(POLL_MS)
        } while (SystemClock.elapsedRealtime() < deadline)
        error("Expected measured ${expected.name}; $observed")
    }

    private fun requireOffline(preview: PreviewActivity) {
        if (preview.isLiveReadingActiveForDeviceTest()) throw UnexpectedLiveSession()
    }

    private fun <T> onMain(block: () -> T): T {
        val handler = Handler(Looper.getMainLooper())
        val completed = CountDownLatch(1)
        var outcome: Result<T>? = null
        val action = Runnable {
            outcome = runCatching(block)
            completed.countDown()
        }
        if (!handler.post(action) || !completed.await(MAIN_THREAD_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            handler.removeCallbacks(action)
            throw MainThreadUnresponsive()
        }
        return checkNotNull(outcome).getOrThrow()
    }

    private fun status(route: ReviewRoute, code: Int, message: String) {
        sendStatus(code, Bundle().apply {
            putString("preview_route", route.name)
            putString(REPORT_KEY_STREAMRESULT, "$message\n")
        })
    }

    private fun describe(failure: Throwable): String =
        "${failure.javaClass.simpleName}: ${failure.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(200)}"

    private class UnexpectedLiveSession : IllegalStateException("An offline preview route unexpectedly started live reading")

    private class MainThreadUnresponsive : IllegalStateException("Preview main thread did not respond within 5 seconds")

    private companion object {
        const val FONT_SCALE_KEY = "previewFontScale"
        const val OFFLINE_FEATURE_KEY = "previewOfflineFeatures"
        val FONT_SCALES = setOf(1.0f, 1.3f, 1.5f)
        const val STATUS_START = 1
        const val STATUS_PASS = 0
        const val STATUS_FAIL = -2
        const val POLL_MS = 24L
        const val MAIN_THREAD_TIMEOUT_MS = 5_000L
        const val LAYOUT_TIMEOUT_MS = 4_000L
    }
}

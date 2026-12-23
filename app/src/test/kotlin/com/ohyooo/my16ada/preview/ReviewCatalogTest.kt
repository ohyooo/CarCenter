package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.preview.ReviewRoute.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

public class ReviewCatalogTest {
    @Test
    public fun eachNamedRouteHasExactlyOnePage(): Unit {
        val ids = ReviewCatalog.pages.map(ReviewPage::id)
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ReviewRoute.entries.toSet(), ids.toSet())
        for (route in ReviewRoute.entries) {
            assertEquals(route, ReviewCatalog.routeNamed(route.name))
            val page = ReviewCatalog.byId.getValue(route)
            assertNotEquals(0, page.layout)
            assertNotEquals(0, page.title)
        }
        assertNull(ReviewCatalog.routeNamed(null))
        assertNull(ReviewCatalog.routeNamed(""))
        assertNull(ReviewCatalog.routeNamed("NO_SUCH_REVIEW_ROUTE"))
    }

    @Test
    public fun baseParentsMakeAnAcyclicTreeWithReachableRailDestinations(): Unit {
        val roots = railDestinations.map(RailDestination::route).toSet()
        assertEquals(roots, ReviewCatalog.rootIds)
        assertEquals(railDestinations.size, roots.size)
        assertEquals(railDestinations.size, railDestinations.map(RailDestination::rowId).toSet().size)
        for (item in railDestinations) {
            val destination = ReviewCatalog.byId.getValue(item.route)
            assertEquals(destination.id, destination.base)
            assertFalse(ReviewCatalog.isDialog(destination))
            assertNotEquals(0, item.rowId)
            assertNotEquals(0, item.icon)
            assertNotEquals(0, item.label)
        }

        for (page in ReviewCatalog.pages) {
            val original = ReviewCatalog.byId.getValue(page.base)
            assertEquals(original.id, original.base)
            assertEquals("Parent of ${page.id}", original.parent, page.parent)

            val visited = mutableSetOf<ReviewRoute>()
            var ancestor = original
            var closestRail: ReviewRoute? = null
            while (true) {
                assertTrue("Cycle from ${page.id}: ${ancestor.id}", visited.add(ancestor.id))
                if (closestRail == null && ancestor.id in roots) closestRail = ancestor.id
                val parent = ancestor.parent ?: break
                ancestor = ReviewCatalog.byId.getValue(parent)
                assertEquals(ancestor.id, ancestor.base)
                assertFalse("A dialog cannot parent ${page.id}", ReviewCatalog.isDialog(ancestor))
            }
            assertTrue("Unrecognized root of ${page.id}", ancestor.id in roots)
            assertEquals(closestRail, ReviewCatalog.rootOf(page))
        }
    }

    @Test
    public fun railUsesSevenRootsAndStableIdsForEveryShortcut(): Unit {
        assertEquals(listOf(DRIVING_OVERVIEW, VEHICLE_OVERVIEW, TRIP_OVERVIEW, FM_RADIO,
            CAMERA_OVERVIEW, HEAD_UNIT_INFORMATION, SETTINGS), railDestinations.map(RailDestination::route))
        assertTrue(railDestinations.first().children.isEmpty())
        assertTrue(railDestinations.drop(1).all { it.children.isNotEmpty() })
        val rows = railDestinations.flatMap { listOf(it) + it.children }
        assertEquals(rows.size, rows.map(RailDestination::rowId).toSet().size)
        for (row in rows) {
            assertNotEquals(0, row.rowId)
            assertNotEquals(0, row.label)
            val page = ReviewCatalog.byId.getValue(row.route)
            assertEquals(page.id, page.base)
            assertFalse(ReviewCatalog.isDialog(page))
        }
        assertEquals(setOf(CAMERA_OVERVIEW), railDestinations
            .filter { root -> root.children.any { it.route == CAMERA_LINK_SETTINGS } }
            .map(RailDestination::route).toSet())
        assertEquals(listOf(VEHICLE_CONNECTION, STARTUP_AND_BACKGROUND),
            railDestinations.single { it.route == SETTINGS }.children.map(RailDestination::route))
        assertTrue(railDestinations.none { root -> root.children.any { it.route == root.route } })
        assertEquals(SETTINGS, ReviewCatalog.byId.getValue(CAMERA_LINK_SETTINGS).parent)
        assertEquals(SETTINGS, ReviewCatalog.byId.getValue(HEAD_UNIT_INFORMATION).parent)
    }

    @Test
    public fun dialogVariantsRetainTheirSourceInsteadOfBecomingScreens(): Unit {
        val routes = mapOf(
            MEASURE_BATTERY_TEMPERATURE to MEASURE_BATTERY_VOLTAGE,
            STEP_FM_DOWN to STEP_FM_UP,
            RETRY_LOG_UPLOAD to CONFIRM_LOG_UPLOAD,
        )
        for ((route, base) in routes) {
            val variant = ReviewCatalog.byId.getValue(route)
            val original = ReviewCatalog.byId.getValue(base)
            assertTrue(ReviewCatalog.isDialog(variant))
            assertEquals(base, variant.base)
            assertEquals(original.layout, variant.layout)
            assertEquals(original.parent, variant.parent)
        }
        val cached = ReviewCatalog.byId.getValue(DRIVING_SIGNALS_CACHED)
        assertFalse(ReviewCatalog.isDialog(cached))
        assertEquals(DRIVING_SIGNALS, cached.base)
        assertEquals(VEHICLE_OVERVIEW, ReviewCatalog.rootOf(cached))
    }

    @Test
    public fun generatedRecordChoicesAreRoutesButNotCatalogMenuItems(): Unit {
        val routes = mapOf(
            SECOND_TRIP_A_RECORD to TRIP_A_DETAILS,
            THIRD_TRIP_A_RECORD to TRIP_A_DETAILS,
            SECOND_DRIVING_RECORD to DRIVING_RECORD_DETAILS,
            THIRD_DRIVING_RECORD to DRIVING_RECORD_DETAILS,
        )
        for ((route, base) in routes) {
            val page = ReviewCatalog.byId.getValue(route)
            assertEquals(base, page.base)
            assertFalse(page.inMenu)
            assertFalse(ReviewCatalog.isDialog(page))
            assertEquals(TRIP_OVERVIEW, ReviewCatalog.rootOf(page))
        }
    }
}

package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ReadCheckWindowTest {
    @Test fun onlyExplicitlyLinkedReadingsInsideTheWindowCount() {
        val start = 2_000_000_000L
        val window = ReadCheckWindow(start, 5_000L)
        val request = start + 1_000L
        assertFalse(window.matches(request, request + 50_000L))
        window.link(start - 1L)
        assertFalse(window.matches(start - 1L, request + 50_000L))
        window.link(request)
        assertTrue(window.matches(request, request + 50_000L))
        assertFalse(window.matches(request + 1L, request + 50_000L))
        assertFalse(window.matches(request, 7_000_000_000L))
    }

    @Test fun knownPublicReadDoesNotEnableBinderOrRoot() {
        val catalog = InterfaceCatalog()
        val clock = requireNotNull(catalog.capability("android.systemClock.uptimeMillis"))
        val linux = requireNotNull(catalog.capability("linux.vm"))
        assertEquals(AndroidSection.RUNTIME, PreviewReadChecks.manualSection(clock))
        assertNull(PreviewReadChecks.manualSection(linux))
        val vendor = catalog.page(group = "其他厂商接口", limit = 100).entries.first { it.kind == "Binder" && it.operation == "QUERY" }
        assertNull(PreviewReadChecks.manualSection(requireNotNull(catalog.capability(vendor.id))))
    }
}

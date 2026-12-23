package com.ohyooo.my16ada.preview

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class TurnCameraPreferenceTest {
    @Test fun freshPreferenceIsOnButSavingOffStaysOff() {
        val store = RecordingPreferences()
        assertTrue(TurnCameraPreference.isEnabled(store.prefs))
        assertEquals(0, store.saves)

        TurnCameraPreference.setEnabled(store.prefs, false)
        assertFalse(TurnCameraPreference.isEnabled(store.prefs))
        assertEquals(1, store.saves)

        TurnCameraPreference.setEnabled(store.prefs, true)
        assertTrue(TurnCameraPreference.isEnabled(store.prefs))
        assertEquals(2, store.saves)
    }

    @Test fun settingsRouteOnlyDeclaresAppOwnedData() {
        val entry = ReviewCatalog.byId.getValue(ReviewRoute.CAMERA_LINK_SETTINGS)
        assertEquals(ReviewRoute.SETTINGS, entry.parent)
        assertFalse(ReviewCatalog.isDialog(entry))
        assertTrue(entry.dataSources.appOwned)
        assertTrue(entry.dataSources.sdk.isEmpty())
        assertEquals(null, entry.dataSources.measurement)
    }

    private class RecordingPreferences {
        private var savedValue: Boolean? = null
        private var pendingValue: Boolean? = null
        var saves = 0
            private set
        private val editorType = SharedPreferences.Editor::class.java
        private val editor = editorType.cast(Proxy.newProxyInstance(editorType.classLoader, arrayOf(editorType)) { self, method, args ->
            when (method.name) {
                "putBoolean" -> {
                    assertEquals(TurnCameraPreference.KEY, args[0])
                    pendingValue = args[1] as Boolean
                    self
                }
                "apply" -> {
                    savedValue = requireNotNull(pendingValue)
                    pendingValue = null
                    saves++
                    null
                }
                else -> error("Unexpected write: ${method.name}")
            }
        })
        private val prefsType = SharedPreferences::class.java
        val prefs = Proxy.newProxyInstance(prefsType.classLoader, arrayOf(prefsType)) { _, method, args ->
            when (method.name) {
                "getBoolean" -> {
                    assertEquals(TurnCameraPreference.KEY, args[0])
                    savedValue ?: args[1]
                }
                "edit" -> editor
                else -> error("Unexpected read: ${method.name}")
            }
        } as SharedPreferences
    }
}

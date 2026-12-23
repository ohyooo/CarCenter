package com.ohyooo.my16ada.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class TurnCameraFocusTest {
    @Test fun keepsThePreviewForEitherOfOurWindows() {
        assertFalse(turnPreviewLostFocus(resumed = true, hostFocused = true, previewFocused = false))
        assertFalse(turnPreviewLostFocus(resumed = true, hostFocused = false, previewFocused = true))
    }

    @Test fun closesForAnExternalWindowOrBackground() {
        assertTrue(turnPreviewLostFocus(resumed = true, hostFocused = false, previewFocused = false))
        assertTrue(turnPreviewLostFocus(resumed = false, hostFocused = true, previewFocused = true))
    }

    @Test fun initialFocusHandoffDoesNotExtendAcrossDispatches() {
        assertEquals(120L, turnPreviewFocusDelayMs(shownAt = 200L, now = 200L, hadPreviewFocus = false))
        assertEquals(40L, turnPreviewFocusDelayMs(shownAt = 200L, now = 280L, hadPreviewFocus = false))
        assertEquals(0L, turnPreviewFocusDelayMs(shownAt = 200L, now = 320L, hadPreviewFocus = false))
    }

    @Test fun aWindowThatAlreadyHadFocusGetsNoStartupDelay() {
        assertEquals(0L, turnPreviewFocusDelayMs(shownAt = 200L, now = 220L, hadPreviewFocus = true))
    }
}

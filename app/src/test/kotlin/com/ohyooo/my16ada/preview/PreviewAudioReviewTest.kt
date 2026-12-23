package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.ContextAudioRead
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.audio.AudioCommand
import com.ohyooo.my16ada.sdk.audio.AudioSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class PreviewAudioReviewTest {
    @Test fun unconfirmedOrWrongDirectionCannotCountAsTuneFeedback() {
        assertFalse(matchedStep(true, null, 92100))
        assertFalse(matchedStep(true, 0, 92100))
        assertFalse(matchedStep(true, 92100, 92100))
        assertFalse(matchedStep(true, 92100, 92000))
        assertFalse(matchedStep(false, 92100, 92200))
        assertTrue(matchedStep(true, 92100, 92200))
        assertTrue(matchedStep(false, 92100, 92000))
    }

    @Test fun frequencyKeepsTheActualBandScale() {
        assertEquals("92.1", frequencyNumber(AudioSource.FM, 92100))
        assertEquals("810", frequencyNumber(AudioSource.AM, 810))
        assertEquals("171", frequencyNumber(AudioSource.LW, 171))
    }

    @Test fun catalogWithoutLiveSessionDoesNotRunReadsOrWrites() {
        val idle = InterfaceCatalog()
        var callback = false
        assertFalse(idle.readAudio(CatalogCaller.AUDIO_SCREEN, ContextAudioRead.STATUS) { callback = true })
        assertFalse(idle.executeAudio(CatalogCaller.AUDIO_COMMAND, AudioCommand.TUNE_UP) { callback = true })
        assertFalse(idle.executeAudio(CatalogCaller.AUDIO_COMMAND, AudioCommand.RESUME) { callback = true })
        assertTrue(idle.audioObservationInvalidated())
        assertFalse(callback)
    }
}

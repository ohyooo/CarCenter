package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test


internal class LiveReadingStoreTest {
    @Test fun startsWithNoReadings() {
        assertTrue(LiveReadingStore().rows.isEmpty())
    }

    @Test fun incrementalUpdatesReplaceOnlyTheirChannelIncludingWhenAccessIsLost() {
        val store = LiveReadingStore()
        val first = fixture(FIRST, DataState.OK, FIXTURE_VALUE)
        val second = fixture(SECOND, DataState.CACHED, FIXTURE_VALUE)
        store.accept(listOf(first, second))

        val waiting = fixture(FIRST, DataState.WAITING, null)
        val denied = fixture(FIRST, DataState.DENIED, null)

        store.accept(listOf(waiting, denied))

        assertEquals(setOf(FIRST, SECOND), store.rows.keys)
        assertSame(denied, store.rows[FIRST])
        assertEquals(DataState.DENIED, store.rows[FIRST]?.state)
        assertNull(store.rows[FIRST]?.value)
        assertSame(second, store.rows[SECOND])
    }

    @Test fun emptySdkResetDropsAllCachedAndCurrentReadings() {
        val store = LiveReadingStore()
        store.accept(listOf(
            fixture(FIRST, DataState.OK, FIXTURE_VALUE),
            fixture(SECOND, DataState.CACHED, FIXTURE_VALUE),
        ))


        store.accept(emptyList())

        assertTrue(store.rows.isEmpty())
    }

    @Test fun disconnectClearIsIdempotentAndPreservesNothingForTheNextSession() {
        val store = LiveReadingStore()
        store.accept(listOf(fixture(FIRST, DataState.OK, FIXTURE_VALUE)))
        store.clear()
        store.clear()
        assertTrue(store.rows.isEmpty())

        val nextSession = fixture(SECOND, DataState.WAITING, null)
        store.accept(listOf(nextSession))

        assertEquals(mapOf(SECOND to nextSession), store.rows)
        assertNull(store.rows[FIRST])
    }

    private fun fixture(id: String, state: DataState, value: String?): Reading = Reading(
        id = id,
        label = "JVM test fixture",
        group = "test",
        value = value,
        state = state,
        source = "unit-test-only",
        observedAtMillis = 0L,
    )

    private companion object {
        const val FIRST = "unit-test.first"
        const val SECOND = "unit-test.second"
        const val FIXTURE_VALUE = "test-marker-not-a-device-reading"
    }
}

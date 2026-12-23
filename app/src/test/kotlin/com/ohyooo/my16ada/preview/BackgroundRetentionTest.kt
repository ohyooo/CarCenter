package com.ohyooo.my16ada.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class BackgroundRetentionTest {
    @Test fun immediateExpiresOnEntryAndKeepHasNoDeadline() {
        assertEquals(0L, remainingBackgroundRetentionMillis(BackgroundRetention.IMMEDIATE, 500L, 500L))
        assertNull(remainingBackgroundRetentionMillis(BackgroundRetention.KEEP, 500L, 50_000_000L))
        assertNull(remainingBackgroundRetentionMillis(null, 500L, 50_000_000L))
        assertNull(remainingBackgroundRetentionMillis(BackgroundRetention.IMMEDIATE, null, 50_000_000L))
    }

    @Test fun minutePoliciesUseElapsedDeadlineEvenWhenHandlerHasNotRun() {
        val entered = 5_000L
        val policies = listOf(BackgroundRetention.ONE_MINUTE, BackgroundRetention.TWO_MINUTES,
            BackgroundRetention.THREE_MINUTES, BackgroundRetention.FOUR_MINUTES, BackgroundRetention.FIVE_MINUTES)
        for ((index, policy) in policies.withIndex()) {
            val delay = (index + 1) * 60_000L
            assertEquals(delay, remainingBackgroundRetentionMillis(policy, entered, entered))
            assertEquals(1L, remainingBackgroundRetentionMillis(policy, entered, entered + delay - 1L))
            assertEquals(0L, remainingBackgroundRetentionMillis(policy, entered, entered + delay))
            assertEquals(0L, remainingBackgroundRetentionMillis(policy, entered, entered + delay + 12_000L))
        }
    }
}

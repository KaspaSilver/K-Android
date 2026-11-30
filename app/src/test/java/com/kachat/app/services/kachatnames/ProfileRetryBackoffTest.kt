package com.kachat.app.services.kachatnames

import org.junit.Assert.assertEquals
import org.junit.Test

/** Failed `.kachat` identity and social avatar lookups are asked again on their own, sooner at
 *  first and backing off while they keep failing. */
class ProfileRetryBackoffTest {
    @Test
    fun identityRetryStartsAtThirtySecondsAndCapsAtTenMinutes() {
        assertEquals(30_000L, KachatNamesRegistry.identityRetryDelayMs(1))
        assertEquals(60_000L, KachatNamesRegistry.identityRetryDelayMs(2))
        assertEquals(120_000L, KachatNamesRegistry.identityRetryDelayMs(3))
        assertEquals(480_000L, KachatNamesRegistry.identityRetryDelayMs(5))
        assertEquals(600_000L, KachatNamesRegistry.identityRetryDelayMs(6))
        assertEquals(600_000L, KachatNamesRegistry.identityRetryDelayMs(50))
        // never shorter than the first wait
        assertEquals(30_000L, KachatNamesRegistry.identityRetryDelayMs(0))
    }

    @Test
    fun unreachableAvatarRetryStartsAtAMinuteAndCapsAtTenMinutes() {
        assertEquals(60_000L, KachatSocialImageResolver.unreachableRetryDelayMs(1))
        assertEquals(120_000L, KachatSocialImageResolver.unreachableRetryDelayMs(2))
        assertEquals(480_000L, KachatSocialImageResolver.unreachableRetryDelayMs(4))
        assertEquals(600_000L, KachatSocialImageResolver.unreachableRetryDelayMs(5))
        assertEquals(600_000L, KachatSocialImageResolver.unreachableRetryDelayMs(40))
        assertEquals(60_000L, KachatSocialImageResolver.unreachableRetryDelayMs(0))
    }
}

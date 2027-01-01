package com.kachat.app.util

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The sounds bubbles read by themselves, for their length and waveform, one at a time (iOS 5.7 `VoiceNoteReading`, audit
 * 2026-12-31-2): a chat full of them shares one note's memory. Playing one doesn't wait here.
 */
object VoiceNoteReading {
    private val one = Mutex()

    suspend fun <T> run(work: suspend () -> T): T = one.withLock { work() }
}

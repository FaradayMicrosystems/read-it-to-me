package com.faradaymicrosystems.nobodygenerator.service

import java.io.File

/**
 * A recording that can be played while it's still being made. The MP3 is constant bitrate, so the
 * first [bytes] of it are always a playable file, and positions match the finished MP3 exactly.
 */
data class LiveAudio(
    val title: String,
    /** Where the finished MP3 will end up. */
    val target: File,
    /** The growing file; renamed to [target] once [done]. */
    val partial: File,
    val bytes: Long,
    val done: Boolean = false,
) {
    val source: File get() = if (done) target else partial
    val availableMs: Int get() = (bytes * 8 / KBPS).toInt()

    companion object {
        const val KBPS = 64
    }
}

/**
 * Decides when enough audio is ready to (re)start. Starts almost at once; each time playback
 * catches up with the voice it waits for a bigger head start, so slow phones pause rarely, not constantly.
 */
class LiveGate {
    private var step = 0
    val neededMs: Int get() = STEPS_MS[step]

    fun ready(aheadMs: Int, done: Boolean): Boolean = done || aheadMs >= neededMs

    fun ranDry() {
        step = (step + 1).coerceAtMost(STEPS_MS.lastIndex)
    }

    private companion object {
        val STEPS_MS = intArrayOf(2_000, 5_000, 10_000, 20_000, 40_000, 60_000)
    }
}

package com.faradaymicrosystems.nobodygenerator.audio

import android.util.Log
import kotlin.concurrent.thread

/** Plays a short clip of PCM (used for voice samples). */
object PcmPlayer {
    private var stopCurrent: (() -> Unit)? = null

    @Synchronized
    fun play(pcm: Pcm) {
        stop()
        if (pcm.samples.isEmpty()) return
        var stopped = false
        stopCurrent = { stopped = true }
        thread(name = "sample", isDaemon = true) {
            try {
                Speaker.open(pcm.sampleRate).use { speaker ->
                    for (i in pcm.samples.indices step CHUNK) {
                        if (stopped) return@use
                        speaker.write(pcm.samples, i, minOf(CHUNK, pcm.samples.size - i))
                    }
                    speaker.drain()
                }
            } catch (e: Exception) {
                Log.w("NobodyGenerator", "Couldn't play the sample", e)
            }
        }
    }

    @Synchronized
    fun stop() {
        stopCurrent?.invoke()
        stopCurrent = null
    }

    private const val CHUNK = 1200
}

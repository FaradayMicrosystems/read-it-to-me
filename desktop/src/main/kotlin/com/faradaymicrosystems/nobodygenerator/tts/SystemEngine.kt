package com.faradaymicrosystems.nobodygenerator.tts

import android.content.Context
import java.io.IOException

/** Linux has no built-in voices worth using, so only the natural ones are offered. */
object SystemEngine {
    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context, voiceName: String?, rate: Float, pitch: Float): SpeechEngine =
        throw IOException("Download the voices first (Create tab, under Voice).")
}

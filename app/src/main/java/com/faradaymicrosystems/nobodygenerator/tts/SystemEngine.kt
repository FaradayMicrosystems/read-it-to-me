package com.faradaymicrosystems.nobodygenerator.tts

import android.content.Context
import com.faradaymicrosystems.nobodygenerator.audio.Pcm
import com.faradaymicrosystems.nobodygenerator.audio.WavReader
import java.io.File

/** Android's built-in text-to-speech (Google voices etc.). */
class SystemEngine private constructor(private val synth: Synthesizer, private val wav: File) : SpeechEngine {
    override val maxChunk: Int get() = synth.maxInputLength

    override suspend fun synthesize(text: String): Pcm? {
        wav.delete()
        synth.toFile(text, wav)
        return if (wav.length() > 44) WavReader.read(wav) else null
    }

    override fun close() {
        synth.shutdown()
        wav.delete()
    }

    companion object {
        suspend fun create(context: Context, voiceName: String?, rate: Float, pitch: Float): SystemEngine {
            val synth = Synthesizer.create(context)
            synth.configure(voiceName, rate, pitch)
            return SystemEngine(synth, File(context.cacheDir, "chunk.wav"))
        }
    }
}

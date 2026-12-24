package com.faradaymicrosystems.nobodygenerator.service

import android.content.Context
import android.util.Log
import com.faradaymicrosystems.nobodygenerator.audio.Mp3Encoder
import com.faradaymicrosystems.nobodygenerator.audio.Pcm
import com.faradaymicrosystems.nobodygenerator.audio.WavReader
import com.faradaymicrosystems.nobodygenerator.data.Library
import com.faradaymicrosystems.nobodygenerator.text.DocumentLoader
import com.faradaymicrosystems.nobodygenerator.text.Source
import com.faradaymicrosystems.nobodygenerator.text.SpeechText
import com.faradaymicrosystems.nobodygenerator.tts.SpeechEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import kotlin.coroutines.coroutineContext

/** Document -> speech -> MP3. The same steps on the phone and on Linux. */
class Generation(
    private val context: Context,
    private val onProgress: (title: String, stage: String, done: Int, total: Int) -> Unit = { _, _, _, _ -> },
) {
    data class Request(val source: Source, val voiceName: String?, val rate: Float, val pitch: Float)

    suspend fun run(req: Request): JobState.Finished {
        progress("Getting ready", "Reading your document…", 0, 0)
        val doc = withContext(Dispatchers.IO) { DocumentLoader.load(context, req.source) }
        if (doc.segments.isEmpty()) throw IllegalStateException("Couldn't find any readable text in that.")
        val title = doc.title

        val engine = SpeechEngine.open(context, req.voiceName, req.rate, req.pitch)
        var encoder: Mp3Encoder? = null
        Library.clearPartials(context)
        val final = Library.newFile(context, title)
        val partial = File(Library.dir(context), ".partial-${System.currentTimeMillis()}.mp3")
        var finished = false
        try {
            val pieces = SpeechText.plan(doc.segments, engine.maxChunk)
            var written = 0L
            var encoderRate = 0
            var skipped = 0
            var lastUpdate = 0L
            partial.outputStream().buffered().use { out ->
                for ((index, piece) in pieces.withIndex()) {
                    coroutineContext.ensureActive()
                    val now = System.nanoTime() / 1_000_000
                    if (now - lastUpdate > 700 || index == 0) {
                        lastUpdate = now
                        progress(title, "Speaking part ${index + 1} of ${pieces.size}", index, pieces.size)
                    }
                    val (text, pauseMs) = piece
                    val pcm = speak(engine, text)
                    if (pcm == null) {
                        skipped++
                        continue
                    }
                    val enc = encoder ?: Mp3Encoder(pcm.sampleRate, LiveAudio.KBPS, title).also {
                        encoder = it
                        encoderRate = pcm.sampleRate
                    }
                    val samples = WavReader.resample(pcm.samples, pcm.sampleRate, encoderRate)
                    val speech = enc.encode(samples)
                    val pause = enc.encode(ShortArray(encoderRate * pauseMs / 1000))
                    out.write(speech)
                    out.write(pause)
                    out.flush() // it can be played from here on
                    written += speech.size + pause.size
                    Jobs.setLive(LiveAudio(title, final, partial, written))
                }
                val enc = encoder ?: throw IllegalStateException(
                    "The speech engine didn't produce any audio. Try a different voice.",
                )
                if (skipped * 2 > pieces.size) {
                    throw IllegalStateException("The speech engine failed on most of the text. Try a different voice.")
                }
                out.write(enc.flush())
            }
            if (!partial.renameTo(final)) partial.copyTo(final, overwrite = true)
            finished = true
            Jobs.setLive(LiveAudio(title, final, partial, final.length(), done = true))
            Library.changed()
            return JobState.Finished(title, final, skipped).also(Jobs::set)
        } finally {
            encoder?.close()
            engine.close()
            partial.delete() // already renamed away when finished; otherwise discard the half-made file
            if (!finished) Log.i(TAG, "Discarded unfinished recording")
        }
    }

    /** One retry, because engines occasionally drop a request. */
    private suspend fun speak(engine: SpeechEngine, text: String): Pcm? {
        repeat(2) { attempt ->
            try {
                engine.synthesize(text)?.let { if (it.samples.isNotEmpty()) return it }
            } catch (e: CancellationException) {
                coroutineContext.ensureActive() // real cancel -> rethrows; timeout -> retry
            } catch (e: Exception) {
                Log.w(TAG, "Speech attempt ${attempt + 1} failed", e)
                if (attempt == 1 && e.message?.contains("internet") == true) throw e
            }
        }
        return null
    }

    private fun progress(title: String, stage: String, done: Int, total: Int) {
        Jobs.set(JobState.Running(title, stage, done, total))
        onProgress(title, stage, done, total)
    }

    companion object {
        private const val TAG = "NobodyGenerator"

        fun friendly(e: Throwable): String = when (e) {
            is UnknownHostException -> "No internet connection, so the article couldn't be downloaded."
            is org.jsoup.HttpStatusException -> "The website refused the request (error ${e.statusCode})."
            is IOException -> e.message?.let { "Couldn't read that: $it" } ?: "Couldn't read that document."
            else -> e.message ?: "Something went wrong."
        }
    }
}

package com.faradaymicrosystems.nobodygenerator.tts

import com.faradaymicrosystems.nobodygenerator.audio.Pcm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/*
 * On Linux the natural voices run in a second copy of the app with no window. The window toolkit and
 * the voice engine each bring their own C++ library, and loading both into one process crashes it.
 *
 * The two talk over the worker's input and output. To the worker: the text (byte count, UTF-8).
 * Back: OK then a sample rate, a sample count and 16-bit samples; or FAILED then a message.
 */
const val VOICE_WORKER = "--voice-worker"
private const val OK = 1
private const val FAILED = 2

internal suspend fun openKokoro(dir: File, voice: KokoroVoice, speed: Float): SpeechEngine =
    WorkerEngine(listOf(dir.path, voice.id, speed.toString())).also { it.start() }

private class WorkerEngine(private val args: List<String>) : SpeechEngine {
    override val maxChunk = KokoroEngine.MAX_CHUNK
    private var worker: Worker? = null

    /** Loads the voice, so a broken install is reported before any reading starts. */
    suspend fun start() {
        val fresh = Worker(args)
        worker = fresh
        ask(fresh) { it.readAnswer() }
    }

    override suspend fun synthesize(text: String): Pcm? {
        if (worker == null) start() // it crashed on the last piece; carry on with a new one
        return ask(worker!!) {
            it.send(text)
            it.readAnswer()
        }
    }

    /** Waits for the worker without tying up the app; cancelling stops the worker on the spot. */
    private suspend fun ask(w: Worker, talk: (Worker) -> Pcm?): Pcm? = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { drop(w) }
        Dispatchers.IO.asExecutor().execute {
            try {
                val pcm = talk(w)
                if (waiting.isActive) waiting.resume(pcm)
            } catch (e: Exception) {
                drop(w)
                val error = if (e is VoiceException) e else IOException("The voice engine stopped unexpectedly.", e)
                if (waiting.isActive) waiting.resumeWithException(error)
            }
        }
    }

    @Synchronized
    private fun drop(w: Worker) {
        w.stop()
        if (worker === w) worker = null
    }

    override fun close() {
        worker?.let(::drop)
    }
}

private class VoiceException(message: String) : IOException(message)

private class Worker(args: List<String>) {
    private val process: Process = ProcessBuilder(launcher() + VOICE_WORKER + args)
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .apply { environment().keys.removeIf { it.startsWith("_JPACKAGE") } } // or it thinks it's this copy
        .start()
    private val input = DataInputStream(process.inputStream.buffered(1 shl 16))
    private val output = DataOutputStream(process.outputStream.buffered())

    fun send(text: String) {
        val bytes = text.toByteArray()
        output.writeInt(bytes.size)
        output.write(bytes)
        output.flush()
    }

    fun readAnswer(): Pcm? {
        if (input.readInt() != OK) throw VoiceException(input.readUTF())
        val rate = input.readInt()
        val bytes = ByteArray(input.readInt() * 2)
        input.readFully(bytes)
        return if (bytes.isEmpty()) null else Pcm(rate, ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).asShortBuffer().get(it) })
    }

    fun stop() {
        process.destroy()
    }

    private companion object {
        /** How to start another copy of this app. */
        fun launcher(): List<String> = System.getProperty("jpackage.app-path")?.let(::listOf) ?: listOf(
            "${System.getProperty("java.home")}/bin/java",
            "-Djava.library.path=${System.getProperty("java.library.path")}",
            "-cp", System.getProperty("java.class.path"),
            "com.faradaymicrosystems.nobodygenerator.ReadItToMe",
        )
    }
}

/** The other end: loads the voice, then speaks whatever it's sent until the app goes away. */
fun runVoiceWorker(args: List<String>) {
    val out = DataOutputStream(System.out.buffered(1 shl 16))
    System.setOut(System.err) // nothing else may write into the conversation
    val input = DataInputStream(System.`in`.buffered())

    fun answer(make: () -> Pcm?) {
        try {
            val pcm = make()
            out.writeInt(OK)
            out.writeInt(pcm?.sampleRate ?: 0)
            out.writeInt(pcm?.samples?.size ?: 0)
            if (pcm != null) out.write(ByteBuffer.allocate(pcm.samples.size * 2).apply { asShortBuffer().put(pcm.samples) }.array())
        } catch (e: Throwable) {
            out.writeInt(FAILED)
            out.writeUTF((e.message ?: e.toString()).take(500))
        }
        out.flush()
    }

    var engine: SpeechEngine? = null
    answer {
        val (dir, id, speed) = args
        engine = runBlocking { KokoroEngine.create(File(dir), KokoroVoices.all.first { it.id == id }, speed.toFloat()) }
        null
    }
    val voice = engine ?: return
    try {
        while (true) {
            val text = ByteArray(input.readInt()).also(input::readFully).decodeToString()
            answer { runBlocking { voice.synthesize(text) } }
        }
    } catch (_: EOFException) {
        // The app has finished with us.
    } catch (_: IOException) {
        // The app has gone.
    }
    Runtime.getRuntime().halt(0)
}

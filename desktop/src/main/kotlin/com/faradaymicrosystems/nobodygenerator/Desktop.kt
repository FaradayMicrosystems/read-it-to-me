package com.faradaymicrosystems.nobodygenerator

import android.content.Context
import android.util.Log
import com.faradaymicrosystems.nobodygenerator.service.Generation
import com.faradaymicrosystems.nobodygenerator.service.JobState
import com.faradaymicrosystems.nobodygenerator.service.Jobs
import com.faradaymicrosystems.nobodygenerator.tts.KokoroModel
import com.faradaymicrosystems.nobodygenerator.tts.VoiceOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.swing.JFileChooser
import javax.swing.JOptionPane

/** Runs a small helper program; null if it's missing, fails or takes too long. */
fun runForOutput(vararg command: String): String? = try {
    val p = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    p.outputStream.close()
    if (p.waitFor(2, TimeUnit.SECONDS)) {
        p.inputStream.bufferedReader().readText().takeIf { p.exitValue() == 0 }
    } else {
        p.destroyForcibly()
        null
    }
} catch (_: IOException) {
    null
}

/** The Linux way of doing the things [AppModel] can't do for itself. */
class DesktopPlatform(private val context: Context, private val scope: CoroutineScope) : Platform {
    private var generating: Job? = null
    private var downloading: Job? = null
    private val awakeWhileWorking = KeepAwake("Making an MP3")
    private val awakeWhilePlaying = KeepAwake("Reading aloud")

    override val hasSystemVoices = false
    override suspend fun openSystemVoices() = Unit
    override fun systemVoices(): List<VoiceOption> = emptyList()
    override fun previewSystemVoice(voiceName: String?, rate: Float, pitch: Float, text: String) = Unit
    override fun stopSystemVoice() = Unit
    override fun closeSystemVoices() = Unit

    override fun startGeneration(request: Generation.Request) {
        if (generating?.isActive == true) return
        Jobs.setLive(null)
        Jobs.set(JobState.Running("Getting ready", "Reading your document…", 0, 0))
        generating = scope.launch(Dispatchers.Default) {
            awakeWhileWorking.on()
            try {
                val made = Generation(context).run(request)
                notify("MP3 ready", made.title)
            } catch (e: CancellationException) {
                Jobs.setLive(null)
                Jobs.set(JobState.Idle)
            } catch (e: Throwable) {
                Log.e(TAG, "Generation failed", e)
                val message = Generation.friendly(e)
                Jobs.setLive(null)
                Jobs.set(JobState.Failed(message))
                notify("Couldn't make the MP3", message)
            } finally {
                awakeWhileWorking.off()
            }
        }
    }

    override fun cancelGeneration() {
        generating?.cancel()
    }

    override fun startVoiceDownload() {
        if (downloading?.isActive == true) return
        KokoroModel.markStarting()
        downloading = scope.launch(Dispatchers.Default) {
            awakeWhileWorking.on()
            try {
                KokoroModel.install(context)
            } catch (e: CancellationException) {
                KokoroModel.setNotInstalled(context)
            } catch (e: Throwable) {
                Log.e(TAG, "Voice install failed", e)
                KokoroModel.setFailed(e.message ?: "Couldn't install the voices.")
            } finally {
                awakeWhileWorking.off()
            }
        }
    }

    override fun cancelVoiceDownload() {
        downloading?.cancel()
    }

    override fun nowPlaying(title: String?) {
        if (title != null) awakeWhilePlaying.on() else awakeWhilePlaying.off()
    }

    private fun notify(title: String, text: String) {
        runForOutput("notify-send", "--app-name=Read It To Me", "--icon=read-it-to-me", "--", title, text)
    }

    private companion object {
        const val TAG = "NobodyGenerator"
    }
}

/** Stops the computer dozing off by itself. Closing the lid or choosing Suspend still works. */
private class KeepAwake(private val why: String) {
    private var holder: Process? = null

    @Synchronized
    fun on() {
        if (holder != null) return
        // "cat" ends when our end of its pipe closes, so nothing is left behind even if the app crashes.
        holder = try {
            ProcessBuilder("systemd-inhibit", "--what=idle", "--who=Read It To Me", "--why=$why", "--mode=block", "cat")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (_: IOException) {
            null // no systemd; carry on without
        }
    }

    @Synchronized
    fun off() {
        runCatching { holder?.outputStream?.close() }
        holder = null
    }
}

/** Open and save windows: the desktop's own (zenity or kdialog) if installed, otherwise a plain built-in one. */
object FileDialogs {
    private val home: String = System.getProperty("user.home")

    suspend fun open(): File? = choose(
        listOf("zenity", "--file-selection", "--title=Add a document"),
        listOf("kdialog", "--title", "Add a document", "--getopenfilename", home),
    ) {
        val chooser = JFileChooser(home).apply { dialogTitle = "Add a document" }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    suspend fun save(name: String): File? {
        val suggested = File(listOf("Music", "Downloads").map { File(home, it) }.firstOrNull { it.isDirectory } ?: File(home), name)
        return choose(
            listOf("zenity", "--file-selection", "--save", "--title=Save MP3", "--filename=${suggested.path}"),
            listOf("kdialog", "--title", "Save MP3", "--getsavefilename", suggested.path),
        ) {
            val chooser = JFileChooser().apply {
                dialogTitle = "Save MP3"
                selectedFile = suggested
            }
            val file = if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
            val replace = file == null || !file.exists() || JOptionPane.showConfirmDialog(
                null, "${file.name} already exists. Replace it?", "Save MP3", JOptionPane.YES_NO_OPTION,
            ) == JOptionPane.YES_OPTION
            file.takeIf { replace }
        }
    }

    private suspend fun choose(vararg commands: List<String>, fallback: () -> File?): File? {
        for (command in commands) {
            val process = withContext(Dispatchers.IO) {
                runCatching { ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull()
            } ?: continue // not installed
            val (code, path) = withContext(Dispatchers.IO) {
                val out = process.inputStream.bufferedReader().readText().trim()
                process.waitFor() to out
            }
            if (code == 0 && path.isNotEmpty()) return File(path)
            if (code == 1) return null // cancelled
            // Anything else means the dialog itself broke, so try the next.
        }
        return withContext(Dispatchers.Swing) { fallback() }
    }
}

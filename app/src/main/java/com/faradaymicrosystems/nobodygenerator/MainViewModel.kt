package com.faradaymicrosystems.nobodygenerator

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.faradaymicrosystems.nobodygenerator.data.Recording
import com.faradaymicrosystems.nobodygenerator.service.GenerateService
import com.faradaymicrosystems.nobodygenerator.service.Generation
import com.faradaymicrosystems.nobodygenerator.service.PlaybackService
import com.faradaymicrosystems.nobodygenerator.service.VoiceDownloadService
import com.faradaymicrosystems.nobodygenerator.tts.Synthesizer
import com.faradaymicrosystems.nobodygenerator.tts.VoiceCatalog
import com.faradaymicrosystems.nobodygenerator.tts.VoiceOption
import com.faradaymicrosystems.nobodygenerator.tts.options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The phone's way of doing the things [AppModel] can't do for itself. */
private class AndroidPlatform(private val app: Application) : Platform {
    private var synth: Synthesizer? = null

    override val hasSystemVoices = true
    override suspend fun openSystemVoices() {
        synth = Synthesizer.create(app)
    }
    override fun systemVoices(): List<VoiceOption> = synth?.let { VoiceCatalog.options(it.voices()) } ?: emptyList()
    override fun previewSystemVoice(voiceName: String?, rate: Float, pitch: Float, text: String) {
        val s = synth ?: return
        s.configure(voiceName, rate, pitch)
        s.speak(text)
    }
    override fun stopSystemVoice() {
        synth?.stop()
    }
    override fun closeSystemVoices() {
        synth?.shutdown()
    }

    // Services, so the work survives the screen turning off.
    override fun startGeneration(request: Generation.Request) = GenerateService.start(app, request)
    override fun cancelGeneration() = GenerateService.cancel(app)
    override fun startVoiceDownload() = VoiceDownloadService.start(app)
    override fun cancelVoiceDownload() = VoiceDownloadService.cancel(app)
    override fun nowPlaying(title: String?) {
        if (title != null) PlaybackService.start(app, title) else PlaybackService.stop(app)
    }
}

/** Keeps [AppModel] alive across screen rotations and handles files the Android way. */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    val model = AppModel(app, viewModelScope, AndroidPlatform(app))
    private var pendingExport: Recording? = null

    init {
        PlaybackService.onPause = { model.player.pause() }
    }

    /** Remembers which recording the "save to" picker was opened for. */
    fun askToExport(rec: Recording) {
        pendingExport = rec
    }

    fun exportTo(uri: Uri?) {
        val rec = pendingExport ?: return
        pendingExport = null
        if (uri != null) model.export(rec) { getApplication<Application>().contentResolver.openOutputStream(uri)!! }
    }

    /** Copies a picked or shared document into the app, so it can be read even after the picker's permission ends. */
    fun pickFile(uri: Uri) {
        viewModelScope.launch {
            try {
                val picked = withContext(Dispatchers.IO) { copyIn(uri) }
                model.setPicked(picked)
            } catch (e: Exception) {
                model.showMessage("Couldn't open that file: ${e.message}")
            }
        }
    }

    fun handleIncoming(intent: Intent) {
        val stream: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (stream != null) {
            pickFile(stream)
            return
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (intent.action == Intent.ACTION_SEND && !text.isNullOrBlank()) model.receiveText(text)
    }

    private fun copyIn(uri: Uri): PickedFile {
        val resolver = getApplication<Application>().contentResolver
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { name = it }
        }
        if (!name.contains('.')) {
            when (resolver.getType(uri)) {
                "application/pdf" -> name += ".pdf"
                "text/markdown", "text/x-markdown" -> name += ".md"
                "text/html" -> name += ".html"
                "text/plain" -> name += ".txt"
            }
        }
        val dir = File(getApplication<Application>().cacheDir, "input").apply {
            deleteRecursively()
            mkdirs()
        }
        val dest = File(dir, name.replace('/', '_'))
        resolver.openInputStream(uri)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
        return PickedFile(dest.absolutePath, name)
    }

    override fun onCleared() {
        PlaybackService.onPause = null
        model.close()
    }
}

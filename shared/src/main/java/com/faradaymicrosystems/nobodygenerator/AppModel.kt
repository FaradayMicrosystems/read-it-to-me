package com.faradaymicrosystems.nobodygenerator

import android.content.Context
import com.faradaymicrosystems.nobodygenerator.audio.PcmPlayer
import com.faradaymicrosystems.nobodygenerator.data.Bookmarks
import com.faradaymicrosystems.nobodygenerator.data.PrefsPositionStore
import com.faradaymicrosystems.nobodygenerator.data.Library
import com.faradaymicrosystems.nobodygenerator.data.Recording
import com.faradaymicrosystems.nobodygenerator.service.Generation
import com.faradaymicrosystems.nobodygenerator.service.JobState
import com.faradaymicrosystems.nobodygenerator.service.Jobs
import com.faradaymicrosystems.nobodygenerator.service.LiveAudio
import com.faradaymicrosystems.nobodygenerator.tts.KokoroModel
import com.faradaymicrosystems.nobodygenerator.tts.KokoroVoices
import com.faradaymicrosystems.nobodygenerator.tts.SpeechEngine
import com.faradaymicrosystems.nobodygenerator.text.DocumentLoader
import com.faradaymicrosystems.nobodygenerator.text.Source
import com.faradaymicrosystems.nobodygenerator.tts.VoiceCatalog
import com.faradaymicrosystems.nobodygenerator.tts.VoiceOption
import com.faradaymicrosystems.nobodygenerator.ui.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

data class PickedFile(val path: String, val name: String)

data class UiState(
    val picked: PickedFile? = null,
    val input: String = "",
    val voices: List<VoiceOption> = emptyList(),
    val voiceName: String? = null,
    val rate: Float = 1.0f,
    val pitch: Float = 1.0f,
    val engineReady: Boolean = false,
    val engineError: String? = null,
    val message: String? = null,
    val natural: KokoroModel.State = KokoroModel.State.NotInstalled,
    val previewing: Boolean = false,
    /** False on Linux, where the natural voices are the only ones. */
    val systemVoices: Boolean = true,
) {
    val selectedVoice: VoiceOption? get() = voices.firstOrNull { it.name == voiceName }
    val naturalSelected: Boolean get() = selectedVoice?.natural == true
    val hasAustralian: Boolean get() = VoiceCatalog.hasAustralian(voices)
    val canGo: Boolean get() = engineReady && (systemVoices || selectedVoice != null) &&
        (picked != null || input.isNotBlank())
}

/** What each device does its own way. Everything else in the app is shared. */
interface Platform {
    /** Whether the device has a speech engine of its own, besides the natural voices. */
    val hasSystemVoices: Boolean

    /** Starts the device's own speech engine; throws if it can't. */
    suspend fun openSystemVoices()
    fun systemVoices(): List<VoiceOption>
    fun previewSystemVoice(voiceName: String?, rate: Float, pitch: Float, text: String)
    fun stopSystemVoice()
    fun closeSystemVoices()

    fun startGeneration(request: Generation.Request)
    fun cancelGeneration()
    fun startVoiceDownload()
    fun cancelVoiceDownload()

    /** Something is playing, or null when it stops. The device should stay awake for it. */
    fun nowPlaying(title: String?)
}

/** Everything the app knows and does, shared by the phone and Linux apps. Use from the main thread. */
class AppModel(private val app: Context, private val scope: CoroutineScope, private val platform: Platform) {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _ui = MutableStateFlow(
        UiState(
            voiceName = prefs.getString("voice", null),
            rate = prefs.getFloat("rate", 1.0f),
            pitch = prefs.getFloat("pitch", 1.0f),
            systemVoices = platform.hasSystemVoices,
        ),
    )
    val ui: StateFlow<UiState> = _ui
    val job: StateFlow<JobState> = Jobs.state
    val live: StateFlow<LiveAudio?> = Jobs.live

    /** Go was tapped and the first words haven't arrived yet. */
    private val waitingToPlay = MutableStateFlow(false)

    private val _recordings = MutableStateFlow<List<Recording>>(emptyList())
    val recordings: StateFlow<List<Recording>> = _recordings

    val bookmarks = Bookmarks(PrefsPositionStore(app))
    val player = Player(app, scope, prefs.getFloat("playbackSpeed", 1.0f), bookmarks)
    private var systemReady = false
    private var systemError: String? = null

    init {
        KokoroModel.refresh(app)
        scope.launch {
            try {
                platform.openSystemVoices()
            } catch (e: Exception) {
                systemError = e.message
            }
            systemReady = true
            refreshVoices()
        }
        scope.launch {
            var previous: KokoroModel.State? = null
            KokoroModel.state.collect { s ->
                _ui.update { it.copy(natural = s) }
                val justInstalled = s is KokoroModel.State.Ready &&
                    (previous is KokoroModel.State.Downloading || previous is KokoroModel.State.Installing)
                if (s is KokoroModel.State.Ready || previous is KokoroModel.State.Ready) refreshVoices()
                // First install: switch to the natural default voice (British Emma).
                if (justInstalled) setVoice(KokoroVoices.default.optionName)
                previous = s
            }
        }
        scope.launch {
            Jobs.live.collect { audio ->
                when {
                    audio == null -> player.onLiveGone()
                    waitingToPlay.value -> {
                        player.playLive(audio)
                        waitingToPlay.value = false
                    }
                    else -> player.onLive(audio)
                }
            }
        }
        scope.launch {
            Jobs.state.collect { if (it is JobState.Failed || it is JobState.Idle) waitingToPlay.value = false }
        }
        // Start this while the app is still on screen: Android won't allow it later.
        scope.launch {
            combine(waitingToPlay, player.state) { waiting, p ->
                if (waiting) "Getting ready…" else p.title.takeIf { p.playing }
            }.distinctUntilChanged().collect { platform.nowPlaying(it) }
        }
        scope.launch { Library.version.collect { refreshRecordings() } }
    }

    fun refreshVoices() {
        if (!systemReady) return
        val natural = if (KokoroModel.isReady(app)) VoiceCatalog.naturalOptions() else emptyList()
        val system = platform.systemVoices()
        val options = natural + system
        _ui.update { state ->
            val keep = options.any { it.name == state.voiceName }
            state.copy(
                voices = options,
                voiceName = if (keep) state.voiceName else VoiceCatalog.defaultVoice(options)?.name,
                engineReady = true,
                engineError = when {
                    options.isNotEmpty() || !platform.hasSystemVoices -> null
                    systemError != null -> systemError
                    else -> "No English voices are installed on this phone."
                },
            )
        }
    }

    fun downloadNaturalVoices() = platform.startVoiceDownload()
    fun cancelNaturalVoices() = platform.cancelVoiceDownload()

    fun removeNaturalVoices() {
        if (job.value is JobState.Running) return
        if (_ui.value.naturalSelected) _ui.update { it.copy(voiceName = null) }
        KokoroModel.remove(app)
        refreshVoices()
        _ui.value.voiceName?.let { setVoice(it) }
    }

    fun refreshRecordings() {
        scope.launch {
            _recordings.value = withContext(Dispatchers.IO) { Library.list(app) }
        }
    }

    fun setInput(text: String) = _ui.update { it.copy(input = text) }
    fun clearPicked() = _ui.update { it.copy(picked = null) }
    fun clearMessage() = _ui.update { it.copy(message = null) }

    fun setVoice(name: String) {
        prefs.edit().putString("voice", name).apply()
        _ui.update { it.copy(voiceName = name) }
    }

    fun setRate(v: Float) {
        prefs.edit().putFloat("rate", v).apply()
        _ui.update { it.copy(rate = v) }
    }

    fun setPlaybackSpeed(v: Float) {
        prefs.edit().putFloat("playbackSpeed", v).apply()
        player.setSpeed(v)
    }

    fun setPitch(v: Float) {
        prefs.edit().putFloat("pitch", v).apply()
        _ui.update { it.copy(pitch = v) }
    }

    fun preview() {
        val st = _ui.value
        if (st.naturalSelected) {
            if (st.previewing) return
            _ui.update { it.copy(previewing = true) }
            scope.launch {
                try {
                    val pcm = withContext(Dispatchers.Default) {
                        SpeechEngine.open(app, st.voiceName, st.rate, st.pitch).use { it.synthesize(SAMPLE) }
                    }
                    if (pcm != null) PcmPlayer.play(pcm) else _ui.update { it.copy(message = "That voice didn't make any sound.") }
                } catch (e: Exception) {
                    _ui.update { it.copy(message = "Couldn't play the sample: ${e.message}") }
                } finally {
                    _ui.update { it.copy(previewing = false) }
                }
            }
            return
        }
        PcmPlayer.stop()
        platform.previewSystemVoice(st.voiceName, st.rate, st.pitch, SAMPLE)
    }

    fun setPicked(file: PickedFile) = _ui.update { it.copy(picked = file, input = "") }
    fun showMessage(text: String) = _ui.update { it.copy(message = text) }

    /** Text or a link sent from another app. */
    fun receiveText(text: String) {
        // Browsers share "Title https://link" — keep just the link when there is one.
        val link = Regex("""https?://\S+""").find(text)?.value
        val keepLink = link != null && text.length < 400
        _ui.update { it.copy(input = if (keepLink) link!! else text, picked = null) }
    }

    fun go() {
        val st = _ui.value
        if (!st.canGo || job.value is JobState.Running) return
        val source: Source = when {
            st.picked != null -> Source.LocalFile(st.picked.path, st.picked.name)
            st.input.length > 50_000 -> {
                // Big pastes don't fit in an Intent; hand them over as a file.
                val f = File(File(app.cacheDir, "input").apply { mkdirs() }, "Pasted text.paste")
                f.writeText(st.input)
                Source.LocalFile(f.absolutePath, f.name)
            }
            else -> DocumentLoader.fromInputText(st.input)
        }
        player.release()
        platform.stopSystemVoice()
        PcmPlayer.stop()
        platform.startGeneration(Generation.Request(source, st.voiceName, st.rate, st.pitch))
        waitingToPlay.value = true
    }

    /** Joins a recording that's still being made, e.g. after reopening the app. */
    fun listenLive() {
        live.value?.let(player::playLive)
    }

    fun cancel() = platform.cancelGeneration()
    fun dismissJob() = Jobs.dismiss()

    fun delete(rec: Recording) {
        player.stopIf(rec.file)
        bookmarks.clear(rec.file.name)
        rec.file.delete()
        Library.changed()
    }

    /** Copies the MP3 to wherever [open] points. */
    fun export(rec: Recording, open: () -> OutputStream) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { open().use { out -> rec.file.inputStream().use { it.copyTo(out) } } }.isSuccess
            }
            showMessage(if (ok) "Saved \"${rec.title}\"" else "Couldn't save the file")
        }
    }

    fun close() {
        PcmPlayer.stop()
        player.release()
        platform.nowPlaying(null)
        platform.closeSystemVoices()
    }

    private companion object {
        const val SAMPLE = "G'day. This is how your documents will sound when I read them to you."
    }
}

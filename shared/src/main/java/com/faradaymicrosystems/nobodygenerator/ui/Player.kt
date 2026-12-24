package com.faradaymicrosystems.nobodygenerator.ui

import android.content.Context
import android.media.MediaPlayer
import android.os.PowerManager
import android.util.Log
import com.faradaymicrosystems.nobodygenerator.data.Bookmarks
import com.faradaymicrosystems.nobodygenerator.service.LiveAudio
import com.faradaymicrosystems.nobodygenerator.service.LiveGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream

data class PlayerState(
    val file: File? = null,
    val title: String = "",
    /** The listener wants sound; true while [buffering] too. */
    val playing: Boolean = false,
    val positionMs: Int = 0,
    /** Whole length, or what's been made so far while [live]. */
    val durationMs: Int = 0,
    val speed: Float = 1.0f,
    /** Still being made. */
    val live: Boolean = false,
    /** Caught up with the voice; carries on by itself when there's more. */
    val buffering: Boolean = false,
)

/**
 * Plays one MP3 at a time inside the app. Speed carries over from track to track, and each
 * track resumes where it was last left (see [Bookmarks]).
 *
 * A recording that's still being made plays as a series of snapshots of the growing file: when one
 * runs out, the next opens at the same spot. Snapshots end in the pause between two pieces of
 * speech, so the joins fall in silence. Use from the main thread only.
 */
class Player(
    private val context: Context,
    private val scope: CoroutineScope,
    initialSpeed: Float = 1.0f,
    private val bookmarks: Bookmarks? = null,
) {
    private var mp: MediaPlayer? = null
    private var openedBytes = 0L
    private var live: LiveAudio? = null
    private var gate = LiveGate()
    private var ticker: Job? = null
    private var lastSavedAt = 0L
    private var speed = initialSpeed
    private val _state = MutableStateFlow(PlayerState(speed = speed))
    val state: StateFlow<PlayerState> = _state

    fun setSpeed(v: Float) {
        speed = v
        _state.value = _state.value.copy(speed = v)
        // Setting PlaybackParams on a paused MediaPlayer un-pauses it, so only apply while playing;
        // a paused track picks the new speed up when it resumes.
        mp?.let { if (it.isPlaying) applySpeed(it) }
    }

    private fun applySpeed(p: MediaPlayer) {
        runCatching { p.playbackParams = p.playbackParams.setSpeed(speed) }
    }

    fun toggle(file: File, title: String) {
        if (_state.value.file == file) {
            toggleCurrent()
            return
        }
        release()
        if (!open(file, file.length(), 0)) return
        val duration = mp?.duration ?: 0
        val resume = bookmarks?.resumeAt(file.name, duration) ?: 0
        if (resume > 0) mp?.seekTo(resume)
        _state.value = PlayerState(file, title, true, resume, duration, speed)
        startSound()
    }

    /** Pause or resume whatever is loaded. */
    fun toggleCurrent() {
        if (_state.value.file == null) return
        if (_state.value.playing) {
            pause()
            return
        }
        _state.value = _state.value.copy(playing = true)
        if (mp != null) startSound() else continueLive(_state.value.positionMs)
    }

    fun pause() {
        if (!_state.value.playing) return
        mp?.let { if (it.isPlaying) it.pause() }
        _state.value = _state.value.copy(playing = false, buffering = false)
        bookmark()
    }

    /** Starts a recording that's still being made, from where the listener left it. */
    fun playLive(audio: LiveAudio) {
        release()
        live = audio
        gate = LiveGate()
        val resume = (bookmarks?.resumeAt(audio.target.name, 0) ?: 0).coerceAtMost(audio.availableMs)
        _state.value = PlayerState(
            audio.target, audio.title, true, resume, audio.availableMs, speed, live = !audio.done, buffering = true,
        )
        continueLive(resume)
    }

    /** More of the live recording is ready (or it's finished). */
    fun onLive(audio: LiveAudio) {
        if (live?.target != audio.target) return
        live = audio
        _state.value = _state.value.copy(durationMs = audio.availableMs, live = !audio.done)
        if (mp == null && _state.value.playing) continueLive(_state.value.positionMs)
    }

    /** The live recording was cancelled or failed, so there's nothing left to play. */
    fun onLiveGone() {
        val gone = live?.takeIf { !it.done } ?: return
        release()
        bookmarks?.clear(gone.target.name)
    }

    fun seekTo(ms: Int) {
        val l = live
        val inOpenPart = mp?.let { ms <= it.duration } ?: false
        if (l == null || inOpenPart) {
            mp?.seekTo(ms)
            _state.value = _state.value.copy(positionMs = ms)
        } else {
            val to = ms.coerceIn(0, l.availableMs)
            closeSound()
            _state.value = _state.value.copy(positionMs = to)
            if (_state.value.playing) continueLive(to)
        }
        bookmark(ms)
    }

    fun skip(deltaMs: Int) {
        val s = _state.value
        if (s.file == null) return
        seekTo(((mp?.currentPosition ?: s.positionMs) + deltaMs).coerceIn(0, s.durationMs))
    }

    fun stopIf(file: File) {
        if (_state.value.file == file) release()
    }

    /** Opens the first [bytes] of [src], paused at [atMs]. */
    private fun open(src: File, bytes: Long, atMs: Int): Boolean {
        closeSound()
        val p = MediaPlayer()
        try {
            p.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
            FileInputStream(src).use { p.setDataSource(it.fd, 0, bytes) }
            p.prepare()
        } catch (e: Exception) {
            Log.w("NobodyGenerator", "Couldn't open ${src.name}", e)
            p.release()
            return false
        }
        p.setOnCompletionListener { if (mp === it) onSnapshotEnd(it) }
        if (atMs > 0) p.seekTo(atMs)
        mp = p
        openedBytes = bytes
        return true
    }

    private fun startSound() {
        val p = mp ?: return
        p.start()
        applySpeed(p)
        tick()
    }

    private fun closeSound() {
        mp?.release()
        mp = null
    }

    private fun onSnapshotEnd(p: MediaPlayer) {
        val l = live
        val end = p.duration
        if (l != null && !(l.done && (openedBytes >= l.bytes || l.availableMs - end < TAIL_MS))) {
            if (!gate.ready(l.availableMs - end, l.done)) gate.ranDry()
            continueLive(end)
            return
        }
        // Finished. Rewind, so the next play starts from the top.
        _state.value.file?.let { bookmarks?.clear(it.name) }
        _state.value = _state.value.copy(playing = false, buffering = false, live = false, positionMs = 0)
        if (l != null) {
            live = null
            open(l.target, l.bytes, 0)
        } else {
            p.seekTo(0)
        }
    }

    /** Opens a fresh snapshot at [atMs] if there's enough ready, otherwise waits for [onLive]. */
    private fun continueLive(atMs: Int) {
        val l = live ?: return
        closeSound()
        if (gate.ready(l.availableMs - atMs, l.done) && open(l.source, l.bytes, atMs)) {
            _state.value = _state.value.copy(positionMs = atMs, buffering = false)
            startSound()
        } else {
            // A finished file that won't open never will, so don't leave the listener waiting.
            _state.value = _state.value.copy(positionMs = atMs, playing = !l.done, buffering = !l.done)
        }
    }

    private fun tick() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive && _state.value.playing) {
                mp?.let { p ->
                    runCatching { if (p.isPlaying) _state.value = _state.value.copy(positionMs = p.currentPosition) }
                }
                // Save every few seconds so the spot survives the app being closed or killed.
                val now = System.currentTimeMillis()
                if (now - lastSavedAt >= SAVE_EVERY_MS) {
                    lastSavedAt = now
                    bookmark()
                }
                delay(250)
            }
        }
    }

    /** Saves the current spot for the loaded track. */
    fun bookmark(positionMs: Int? = null) {
        val s = _state.value
        val file = s.file ?: return
        val at = positionMs ?: runCatching { mp?.currentPosition }.getOrNull() ?: s.positionMs
        // The end of what's been made so far isn't the end of the recording, so don't pass a length.
        bookmarks?.record(file.name, at, if (s.live) 0 else s.durationMs)
    }

    fun release() {
        ticker?.cancel()
        bookmark()
        closeSound()
        live = null
        _state.value = PlayerState(speed = speed)
    }

    private companion object {
        const val SAVE_EVERY_MS = 5_000L
        const val TAIL_MS = 150
    }
}

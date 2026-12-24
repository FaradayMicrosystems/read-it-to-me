package com.faradaymicrosystems.nobodygenerator.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.faradaymicrosystems.nobodygenerator.text.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Foreground service: document -> speech -> MP3, survives the screen turning off. */
class GenerateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val generation by lazy {
        Generation(this) { title, stage, done, total ->
            Notifications.update(this, Notifications.progress(this, title, stage, done, total))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            job?.cancel()
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true || intent == null) return START_NOT_STICKY

        val request = requestFrom(intent) ?: run { stopSelf(); return START_NOT_STICKY }
        Notifications.createChannels(this)
        val first = Notifications.progress(this, "Getting ready", "Reading your document…", 0, 0)
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, Notifications.PROGRESS_ID, first, type)

        // Without this the phone dozes off with the screen and the voice slows to a crawl.
        val awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReadItToMe:generate")
            .apply { setReferenceCounted(false) }
        awake.acquire(MAX_AWAKE_MS)

        job = scope.launch {
            try {
                val made = generation.run(request)
                Notifications.finished(this@GenerateService, made.title)
            } catch (e: CancellationException) {
                Jobs.setLive(null)
                Jobs.set(JobState.Idle)
            } catch (e: Throwable) {
                Log.e(TAG, "Generation failed", e)
                val message = Generation.friendly(e)
                Jobs.setLive(null)
                Jobs.set(JobState.Failed(message))
                Notifications.failed(this@GenerateService, message)
            } finally {
                awake.release()
                ServiceCompat.stopForeground(this@GenerateService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun requestFrom(intent: Intent): Generation.Request? {
        val source = when (intent.getStringExtra(EXTRA_KIND)) {
            "file" -> Source.LocalFile(
                intent.getStringExtra(EXTRA_PATH) ?: return null,
                intent.getStringExtra(EXTRA_NAME) ?: "Document",
            )
            "url" -> Source.WebPage(intent.getStringExtra(EXTRA_TEXT) ?: return null)
            "text" -> Source.PastedText(intent.getStringExtra(EXTRA_TEXT) ?: return null)
            else -> return null
        }
        return Generation.Request(
            source,
            intent.getStringExtra(EXTRA_VOICE),
            intent.getFloatExtra(EXTRA_RATE, 1f),
            intent.getFloatExtra(EXTRA_PITCH, 1f),
        )
    }

    companion object {
        private const val TAG = "NobodyGenerator"
        private const val MAX_AWAKE_MS = 6 * 60 * 60 * 1000L // Android stops this kind of service after 6 h anyway
        const val ACTION_CANCEL = "com.faradaymicrosystems.nobodygenerator.CANCEL"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_PATH = "path"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_VOICE = "voice"
        private const val EXTRA_RATE = "rate"
        private const val EXTRA_PITCH = "pitch"

        fun start(context: Context, req: Generation.Request) {
            val intent = Intent(context, GenerateService::class.java)
                .putExtra(EXTRA_VOICE, req.voiceName)
                .putExtra(EXTRA_RATE, req.rate)
                .putExtra(EXTRA_PITCH, req.pitch)
            when (val source = req.source) {
                is Source.LocalFile -> intent.putExtra(EXTRA_KIND, "file")
                    .putExtra(EXTRA_PATH, source.path).putExtra(EXTRA_NAME, source.displayName)
                is Source.WebPage -> intent.putExtra(EXTRA_KIND, "url").putExtra(EXTRA_TEXT, source.url)
                is Source.PastedText -> intent.putExtra(EXTRA_KIND, "text").putExtra(EXTRA_TEXT, source.text)
            }
            Jobs.setLive(null)
            Jobs.set(JobState.Running("Getting ready", "Reading your document…", 0, 0))
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, GenerateService::class.java).setAction(ACTION_CANCEL))
        }
    }
}

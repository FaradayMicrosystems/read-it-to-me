package com.faradaymicrosystems.nobodygenerator

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.faradaymicrosystems.nobodygenerator.data.Recording
import com.faradaymicrosystems.nobodygenerator.service.Notifications
import com.faradaymicrosystems.nobodygenerator.ui.AppScreen
import com.faradaymicrosystems.nobodygenerator.ui.NobodyTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val model get() = vm.model
    private var tab by mutableIntStateOf(0)

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::pickFile)
    }
    private val saveDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/mpeg")) { uri ->
        vm.exportTo(uri)
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Notifications.createChannels(this)
        if (savedInstanceState == null) handle(intent)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            NobodyTheme {
                AppScreen(
                    model = model,
                    tab = tab,
                    onTab = { tab = it },
                    onPickFile = { openDocument.launch(arrayOf("*/*")) },
                    onSave = { rec ->
                        vm.askToExport(rec)
                        saveDocument.launch("${rec.title}.mp3")
                    },
                    onShare = ::share,
                    onSpeechSettings = ::openSpeechSettings,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        model.refreshVoices() // picks up voices installed while the user was in settings
        model.refreshRecordings()
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(EXTRA_OPEN_LIBRARY, false)) {
            model.dismissJob()
            tab = 1
            return
        }
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_VIEW) {
            vm.handleIncoming(intent)
            tab = 0
        }
    }

    override fun onPause() {
        super.onPause()
        // Keep the listening spot even if Android kills the app while it's in the background.
        model.player.bookmark()
    }

    private fun share(rec: Recording) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", rec.file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("audio/mpeg")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TITLE, rec.title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Share MP3"))
    }

    private fun openSpeechSettings() {
        val attempts = listOf(
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
            Intent(android.provider.Settings.ACTION_SETTINGS),
        )
        for (i in attempts) {
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        Toast.makeText(this, "Open Settings → Accessibility → Text-to-speech", Toast.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_OPEN_LIBRARY = "open_library"
    }
}

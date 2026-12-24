package com.faradaymicrosystems.nobodygenerator.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.faradaymicrosystems.nobodygenerator.AppModel
import com.faradaymicrosystems.nobodygenerator.R
import com.faradaymicrosystems.nobodygenerator.data.Recording

/** The whole app: Create and Library tabs with the player below. */
@Composable
fun AppScreen(
    model: AppModel,
    tab: Int,
    onTab: (Int) -> Unit,
    onPickFile: () -> Unit,
    onSave: (Recording) -> Unit,
    onShare: (Recording) -> Unit,
    onSpeechSettings: () -> Unit,
) {
    val ui by model.ui.collectAsState()
    val job by model.job.collectAsState()
    val live by model.live.collectAsState()
    val recordings by model.recordings.collectAsState()
    val player by model.player.state.collectAsState()
    val bookmarks by model.bookmarks.positions.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            model.clearMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column {
                PlayerBar(
                    player = player,
                    onToggle = model.player::toggleCurrent,
                    onSeek = model.player::seekTo,
                    onSkip = model.player::skip,
                    onSpeed = model::setPlaybackSpeed,
                )
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { onTab(0) },
                        icon = { Icon(painterResource(R.drawable.ic_wave), contentDescription = null) },
                        label = { Text("Create") },
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { onTab(1) },
                        icon = { Icon(painterResource(R.drawable.ic_library), contentDescription = null) },
                        label = { Text("Library") },
                    )
                }
            }
        },
    ) { padding ->
        if (tab == 0) {
            CreateScreen(
                ui = ui,
                job = job,
                canListen = live != null && player.file != live?.target,
                onListen = model::listenLive,
                onPickFile = onPickFile,
                onClearFile = model::clearPicked,
                onInput = model::setInput,
                onVoice = model::setVoice,
                onRate = model::setRate,
                onPitch = model::setPitch,
                onPreview = model::preview,
                onGo = model::go,
                onCancel = model::cancel,
                onDismiss = model::dismissJob,
                onOpenLibrary = {
                    model.dismissJob()
                    onTab(1)
                },
                onGetVoices = onSpeechSettings,
                onDownloadNatural = model::downloadNaturalVoices,
                onCancelNatural = model::cancelNaturalVoices,
                onRemoveNatural = model::removeNaturalVoices,
                modifier = Modifier.padding(padding),
            )
        } else {
            LibraryScreen(
                recordings = recordings,
                player = player,
                bookmarks = bookmarks,
                onPlay = { rec -> runCatching { model.player.toggle(rec.file, rec.title) } },
                onSave = onSave,
                onShare = onShare,
                onDelete = model::delete,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

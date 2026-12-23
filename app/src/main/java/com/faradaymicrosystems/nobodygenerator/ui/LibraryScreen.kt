package com.faradaymicrosystems.nobodygenerator.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.faradaymicrosystems.nobodygenerator.R
import com.faradaymicrosystems.nobodygenerator.data.Recording

@Composable
fun LibraryScreen(
    recordings: List<Recording>,
    player: PlayerState,
    bookmarks: Map<String, Int>,
    onPlay: (Recording) -> Unit,
    onSave: (Recording) -> Unit,
    onShare: (Recording) -> Unit,
    onDelete: (Recording) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmDelete by remember { mutableStateOf<Recording?>(null) }

    Column(modifier.fillMaxSize()) {
        Text("Your recordings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp))
        if (recordings.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    "Nothing yet. Add a document on the Create tab and hit Go.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(32.dp),
                )
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(recordings, key = { it.file.absolutePath }) { rec ->
                    val isCurrent = player.file == rec.file
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = if (isCurrent) {
                            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        } else {
                            CardDefaults.cardColors()
                        },
                    ) {
                        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 4.dp)) {
                            Text(rec.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val leftOff = if (isCurrent) player.positionMs.takeIf { it > 0 } else bookmarks[rec.file.name]
                            Text(
                                buildString {
                                    if (leftOff != null) append("${formatTime(leftOff)} of ")
                                    append("${formatTime(rec.durationMs.toInt())} · ${formatSize(rec.sizeBytes)}")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (leftOff != null && rec.durationMs > 0) {
                                LinearProgressIndicator(
                                    progress = { (leftOff / rec.durationMs.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, end = 12.dp),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { onPlay(rec) }) {
                                    Icon(
                                        painterResource(if (isCurrent && player.playing) R.drawable.ic_pause else R.drawable.ic_play),
                                        contentDescription = if (isCurrent && player.playing) "Pause" else "Play",
                                    )
                                }
                                IconButton(onClick = { onSave(rec) }) {
                                    Icon(painterResource(R.drawable.ic_save), contentDescription = "Save MP3")
                                }
                                IconButton(onClick = { onShare(rec) }) {
                                    Icon(painterResource(R.drawable.ic_share), contentDescription = "Share")
                                }
                                IconButton(onClick = { confirmDelete = rec }) {
                                    Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { rec ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete recording?") },
            text = { Text("\"${rec.title}\" will be removed from the app. Copies you've saved elsewhere aren't affected.") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(rec)
                    confirmDelete = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } },
        )
    }
}

fun formatTime(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    else -> "${(bytes / 1000).coerceAtLeast(1)} KB"
}

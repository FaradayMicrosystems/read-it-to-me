package com.faradaymicrosystems.nobodygenerator.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.faradaymicrosystems.nobodygenerator.R

/** Controls for whatever is loaded, shown on every tab. */
@Composable
fun PlayerBar(
    player: PlayerState,
    onToggle: () -> Unit,
    onSeek: (Int) -> Unit,
    onSkip: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
) {
    if (player.file == null) return
    Surface(tonalElevation = 3.dp) {
        Column {
            HorizontalDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(player.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (player.live) {
                    Text(
                        if (player.buffering) "Making the next bit…" else "Still making the rest while you listen",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Slider(
                    value = player.positionMs.toFloat(),
                    onValueChange = { onSeek(it.toInt()) },
                    valueRange = 0f..player.durationMs.coerceAtLeast(1).toFloat(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${formatTime(player.positionMs)} / ${formatTime(player.durationMs)}${if (player.live) " so far" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Box(Modifier.weight(1f))
                    TextButton(onClick = { onSkip(-15_000) }) { Text("−15s") }
                    IconButton(onClick = onToggle) {
                        Icon(
                            painterResource(if (player.playing) R.drawable.ic_pause else R.drawable.ic_play),
                            contentDescription = if (player.playing) "Pause" else "Play",
                        )
                    }
                    TextButton(onClick = { onSkip(30_000) }) { Text("+30s") }
                }
                SpeedControl(value = player.speed, onChange = onSpeed, range = 0.5f..3.0f)
            }
        }
    }
}

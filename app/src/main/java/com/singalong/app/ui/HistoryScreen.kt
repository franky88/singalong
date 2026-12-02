package com.singalong.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.singalong.app.AppState
import com.singalong.core.PlaybackOutcome
import com.singalong.core.Song
import java.text.DateFormat
import java.util.Date

@Composable
internal fun BackupCard(state: AppState, onExport: () -> Unit, onRestore: () -> Unit, onCancel: () -> Unit) {
    val enabled = state.assetActionsEnabled
    Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text("Keep your room with you", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Text("Portable backup of your library, playlists, history, settings, song files and soundfont.", color = Muted, fontSize = 12.sp)
            Text("Up to 10,000 songs · 512 MB total · 256 MB per audio file", color = Muted, fontSize = 11.sp)
            Spacer(Modifier.height(10.dp))
            if (state.backupBusy) {
                Text(state.backupStatus, color = Lime, fontSize = 13.sp)
                if (state.backupStatus != "Restoring library…") TextButton(onClick = onCancel) { Text("Cancel backup operation") }
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onExport, enabled = enabled, modifier = Modifier.weight(1f)) { Text("Export backup", fontSize = 12.sp) }
                OutlinedButton(onClick = onRestore, enabled = enabled, modifier = Modifier.weight(1f)) { Text("Restore backup", fontSize = 12.sp) }
            }
        }
    }
}

@Composable
internal fun HistoryScreen(state: AppState, onPlay: (Song) -> Unit, onClear: () -> Unit) {
    var confirmClear by remember { mutableStateOf(false) }
    val finished = state.library.history.count { it.outcome != PlaybackOutcome.IN_PROGRESS }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text("Clear finished history?") },
        text = { Text("Remove $finished finished sessions from this device.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text("Clear finished history") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
    LazyColumn(Modifier.testTag("play-history"), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("Songs you've shared", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text("Your last 1,000 sessions. Pause and resume stay in the same session.", color = Muted, fontSize = 12.sp)
            TextButton(onClick = { confirmClear = true }, enabled = finished > 0 && !state.backupBusy) { Text("Clear finished history") }
        }
        if (state.library.history.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(AppIcons.History, null, tint = Lime, modifier = Modifier.size(42.dp))
                Spacer(Modifier.height(16.dp))
                Text("Your next song starts the story.", fontSize = 18.sp)
                Text("Play a song to see it here.", color = Muted, fontSize = 12.sp)
            }
        }
        items(state.library.history, key = { it.id }) { record ->
            val song = state.library.songs.find { it.id == record.songId }
            Surface(color = Panel, shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(record.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(record.artist, color = Muted, fontSize = 11.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(outcomeLabel(record.outcome), color = Lime, fontSize = 12.sp)
                        val date = remember(record.startedAtMs) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(record.startedAtMs)) }
                        Text("$date · ${record.positionMs / 60000}:${(record.positionMs / 1000 % 60).toString().padStart(2, '0')} in song",
                            color = Muted, fontSize = 10.sp)
                        if (song == null) Text("Song no longer in library", color = Muted, fontSize = 10.sp)
                    }
                    if (song != null) IconButton(onClick = { onPlay(song) }, enabled = !state.backupBusy && state.restorePreview == null,
                        modifier = Modifier.testTag("history-play-${record.id}")) {
                        Icon(AppIcons.PlayCircle, "Play again ${record.title}", tint = Lime)
                    }
                }
            }
        }
    }
}

private fun outcomeLabel(outcome: PlaybackOutcome) = when (outcome) {
    PlaybackOutcome.IN_PROGRESS -> "In progress"
    PlaybackOutcome.COMPLETED -> "Completed"
    PlaybackOutcome.SKIPPED -> "Skipped"
    PlaybackOutcome.STOPPED -> "Stopped"
    PlaybackOutcome.ERROR -> "Playback error"
    PlaybackOutcome.INTERRUPTED -> "Interrupted"
}

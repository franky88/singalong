package com.singalong.app.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.singalong.app.AppState
import com.singalong.app.SingAlongViewModel
import com.singalong.app.data.FolderReview
import com.singalong.core.Library
import com.singalong.core.PLAYLIST_NAME_LIMIT
import com.singalong.core.Playlist
import com.singalong.core.SONG_CODE_DIGITS
import com.singalong.core.Song
import com.singalong.core.SongCatalog
import com.singalong.core.findSong
import com.singalong.core.songCode

@Composable
internal fun SongKeypadDialog(songs: List<Song>, play: (Song) -> Unit, reserve: (Song) -> Unit, close: () -> Unit) {
    var digits by rememberSaveable { mutableStateOf("") }
    val catalog = remember(songs) { SongCatalog.of(songs) }
    val found = songCode(digits)?.let(catalog::findByCode)
    val available = found?.takeUnless { it.folderTrack?.missing == true }
    AlertDialog(onDismissRequest = close, title = { Text("Song number keypad") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(digits.ifEmpty { "Enter a number" }, modifier = Modifier.testTag("song-keypad-number"), color = Lime)
            Text(when {
                found?.folderTrack?.missing == true -> "${found.title} · missing file"
                found != null -> found.title
                digits.isNotEmpty() -> "No match yet"
                else -> "Find a song by its number"
            }, maxLines = 2, overflow = TextOverflow.Ellipsis)
            listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("Clear", "0", "⌫")).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { key ->
                        FilledTonalButton(onClick = {
                            digits = when (key) {
                                "Clear" -> ""
                                "⌫" -> digits.dropLast(1)
                                else -> (digits + key).take(SONG_CODE_DIGITS)
                            }
                        }, modifier = Modifier.weight(1f)) { Text(key) }
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { available?.let { close(); play(it) } }, enabled = available != null) { Text("Play") }
    }, dismissButton = {
        TextButton(onClick = { available?.let { close(); reserve(it) } }, enabled = available != null) { Text("Queue") }
        TextButton(onClick = close) { Text("Close") }
    })
}

@Composable
internal fun SongCodeDialog(song: Song, save: (String) -> String?, close: () -> Unit) {
    var digits by rememberSaveable(song.id) { mutableStateOf(song.code.orEmpty()) }
    var error by rememberSaveable(song.id) { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = close, title = { Text("Edit song number") }, text = {
        OutlinedTextField(digits, { digits = it.filter { char -> char in '0'..'9' }.take(SONG_CODE_DIGITS); error = null },
            label = { Text(song.title, maxLines = 1) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = error != null, supportingText = { error?.let { Text(it) } }, modifier = Modifier.testTag("song-code-input"))
    }, confirmButton = {
        TextButton(onClick = { error = save(digits); if (error == null) close() }) { Text("Save number") }
    }, dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@Composable
internal fun AddToPlaylistDialog(song: Song, playlists: List<Playlist>, model: SingAlongViewModel, close: () -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    if (creating) {
        PlaylistNameDialog(null, { model.savePlaylistName(null, it) }) { creating = false }
        return
    }
    AlertDialog(onDismissRequest = close, title = { Text("Add to playlist") }, text = {
        Column {
            Text(song.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (playlists.isEmpty()) Text("Create a playlist to save this song.", color = Muted)
            LazyColumn(Modifier.heightIn(max = 280.dp)) {
                items(playlists, key = { it.id }) { playlist ->
                    val alreadyAdded = playlist.items.any { it.songId == song.id }
                    TextButton(onClick = { model.addToPlaylist(playlist.id, song.id); close() }, enabled = !alreadyAdded) {
                        Text(if (alreadyAdded) "${playlist.name} · added" else playlist.name)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { creating = true }) { Text("New playlist") } },
        dismissButton = { TextButton(onClick = close) { Text("Close") } })
}

@Composable
internal fun PlaylistsDialog(library: Library, model: SingAlongViewModel, play: (Song) -> Unit, close: () -> Unit) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    val selected = library.playlists.firstOrNull { it.id == selectedId }
    if (editing) {
        PlaylistNameDialog(selected, { model.savePlaylistName(selected?.id, it) }) { editing = false }
        return
    }
    if (confirmingDelete && selected != null) {
        AlertDialog(onDismissRequest = { confirmingDelete = false }, title = { Text("Delete playlist?") },
            text = { Text("Delete ${selected.name}. Its songs stay in your library.") },
            confirmButton = { TextButton(onClick = {
                model.deletePlaylist(selected.id); confirmingDelete = false; selectedId = null
            }) { Text("Delete playlist") } }, dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") } })
        return
    }
    if (selected == null) {
        AlertDialog(onDismissRequest = close, title = { Text("Playlists") }, text = {
            if (library.playlists.isEmpty()) Text("Create a playlist and add songs from their options menu.")
            else LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(library.playlists, key = { it.id }) { playlist ->
                    TextButton(onClick = { selectedId = playlist.id }) { Text("${playlist.name} · ${playlist.items.size} songs") }
                }
            }
        }, confirmButton = { TextButton(onClick = { editing = true }) { Text("New playlist") } },
            dismissButton = { TextButton(onClick = close) { Text("Close") } })
        return
    }
    AlertDialog(onDismissRequest = { selectedId = null }, title = { Text(selected.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Row {
                    TextButton(onClick = { editing = true }) { Text("Rename") }
                    TextButton(onClick = { confirmingDelete = true }) { Text("Delete") }
                }
                if (selected.items.isEmpty()) Text("Add songs from their options menu.")
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    itemsIndexed(selected.items, key = { _, item -> item.id }) { index, item ->
                        val song = library.songs.findSong(item.songId) ?: return@itemsIndexed
                        val missing = song.folderTrack?.missing == true
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { close(); play(song) }, enabled = !missing, modifier = Modifier.weight(1f)) {
                                Text(if (missing) "${song.title} · missing" else song.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { model.movePlaylistItem(selected.id, item.id, -1) }, enabled = index > 0) {
                                Icon(Icons.Default.KeyboardArrowUp, "Move ${song.title} up")
                            }
                            IconButton(onClick = { model.movePlaylistItem(selected.id, item.id, 1) }, enabled = index < selected.items.lastIndex) {
                                Icon(Icons.Default.KeyboardArrowDown, "Move ${song.title} down")
                            }
                            IconButton(onClick = { model.removePlaylistItem(selected.id, item.id) }) {
                                Icon(Icons.Default.Close, "Remove ${song.title} from playlist")
                            }
                        }
                    }
                }
            }
        }, confirmButton = {
            TextButton(onClick = { model.reservePlaylist(selected.id); close() }, enabled = selected.items.isNotEmpty()) { Text("Queue playlist") }
        }, dismissButton = { TextButton(onClick = { selectedId = null }) { Text("Back") } })
}

@Composable
private fun PlaylistNameDialog(playlist: Playlist?, save: (String) -> String?, close: () -> Unit) {
    var name by rememberSaveable(playlist?.id) { mutableStateOf(playlist?.name.orEmpty()) }
    var error by rememberSaveable(playlist?.id) { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = close, title = { Text(if (playlist == null) "New playlist" else "Rename playlist") }, text = {
        OutlinedTextField(name, { name = it.take(PLAYLIST_NAME_LIMIT); error = null }, singleLine = true,
            label = { Text("Playlist name") }, supportingText = { error?.let { Text(it) } }, isError = error != null,
            modifier = Modifier.testTag("playlist-name-input"))
    }, confirmButton = { TextButton(onClick = { error = save(name); if (error == null) close() }) { Text("Save playlist") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@Composable
internal fun SongFoldersDialog(state: AppState, model: SingAlongViewModel, choose: (String?) -> Unit, close: () -> Unit) {
    val missing = remember(state.library.songs) {
        state.library.songs.mapNotNull { it.folderTrack?.takeIf { track -> track.missing }?.folderId }.groupingBy { it }.eachCount()
    }
    AlertDialog(onDismissRequest = close, title = { Text("Song folders") }, text = {
        if (state.library.folders.isEmpty()) Text("Choose a folder to import supported songs from it and its subfolders.")
        else LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(state.library.folders, key = { it.id }) { folder ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    missing[folder.id]?.let { Text("$it missing", color = Muted) }
                    Row {
                        TextButton(enabled = state.assetActionsEnabled, onClick = {
                            close(); model.scanSongFolder(Uri.parse(folder.treeUri), folder.id)
                        }) { Text("Rescan") }
                        TextButton(enabled = state.assetActionsEnabled, onClick = { close(); choose(folder.id) }) { Text("Reconnect") }
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { close(); choose(null) }, enabled = state.assetActionsEnabled) { Text("Choose folder") }
    }, dismissButton = { TextButton(onClick = close) { Text("Close") } })
}

@Composable
internal fun FolderReviewDialog(review: FolderReview, apply: () -> Unit, cancel: () -> Unit) {
    AlertDialog(onDismissRequest = cancel, title = { Text("Review ${review.name}") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${review.added} new · ${review.updated} updated · ${review.duplicates} duplicates · ${review.unreadable} unreadable")
            if (review.missing > 0) {
                Text("${review.missing} missing. Their library entries and settings will be kept.")
                Text(review.missingTitles.joinToString(", "), color = Muted, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            Text("Applying changes pauses playback.", color = Muted)
        }
    }, confirmButton = { TextButton(onClick = apply) { Text("Apply folder changes") } },
        dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } })
}

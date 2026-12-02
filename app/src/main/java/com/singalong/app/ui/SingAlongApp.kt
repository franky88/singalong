package com.singalong.app.ui

import android.view.Window
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.singalong.app.AppState
import com.singalong.app.SingAlongViewModel
import com.singalong.core.Song
import com.singalong.core.SongFormat
import com.singalong.core.BackgroundScale
import androidx.media3.common.Player
import com.singalong.core.findSong
import com.singalong.core.SongSearchItem
import com.singalong.core.EqualizerSettings
import com.singalong.core.EQ_LIMIT_DB
import com.singalong.core.PlaybackPhase
import com.singalong.core.interludes
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SingAlongApp(state: AppState, model: SingAlongViewModel, window: Window) = SingAlongTheme {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var lyricsSongId by rememberSaveable { mutableStateOf<String?>(null) }
    var showRoom by rememberSaveable { mutableStateOf(false) }
    var stageMaximized by rememberSaveable { mutableStateOf(false) }
    var showRecordings by rememberSaveable { mutableStateOf(false) }
    var settingsSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    if (showRecordings) RecordingsDialog(state, model) { showRecordings = false; model.stopRecordingPreview() }
    state.recording.error?.let { error ->
        AlertDialog(onDismissRequest = model::clearRecordingError, title = { Text("Recording") }, text = { Text(error) },
            confirmButton = { TextButton(onClick = model::clearRecordingError) { Text("OK") } })
    }
    LaunchedEffect(state.loading, state.currentSong?.id) {
        if (!state.loading && state.currentSong == null) stageMaximized = false
    }
    if (showRoom) RoomDialog(state.room, !state.collectionBusy && !state.backupBusy && state.restorePreview == null,
        model::startRoom, model::stopRoom, model::rotateRoomCode, model::shareRoomLyrics, { showRoom = false })
    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::chooseStageBackground)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        model.importSongs(it)
    }
    val lyricsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val songId = lyricsSongId
        if (uri != null && songId != null) model.attachLyrics(songId, uri)
        lyricsSongId = null
    }
    val fontLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.chooseSoundFont(uri)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) model.exportBackup(uri)
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.prepareRestore(uri)
    }
    val collectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importSongCollection(uri)
    }
    var reconnectFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) model.scanSongFolder(uri, reconnectFolderId)
        reconnectFolderId = null
    }
    state.folderReview?.let { FolderReviewDialog(it, model::confirmFolderReview, model::cancelFolderReview) }
    state.restorePreview?.let { preview ->
        AlertDialog(onDismissRequest = model::cancelRestore,
            title = { Text("Restore this backup?") },
            text = { Text("${preview.songs} songs · ${preview.reservations} reservations · ${preview.history} history entries\n\n" +
                "Includes song files and soundfont (${(preview.bytes + 1024 * 1024 - 1) / (1024 * 1024)} MB). Replaces this device's library, favorites, queue, history and song settings. Playback restores paused.") },
            confirmButton = { TextButton(onClick = model::confirmRestore) { Text("Replace library") } },
            dismissButton = { TextButton(onClick = model::cancelRestore) { Text("Cancel") } })
    }
    state.cleanupPreview?.let { preview ->
        StorageCleanupDialog(preview, model::confirmStorageCleanup, model::cancelStorageCleanup)
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); model.dismissMessage() }
    }
    val play: (Song) -> Unit = { model.play(it); if (it.folderTrack?.missing != true) tab = 1 }
    val attach: (Song) -> Unit = {
        lyricsSongId = it.id
        lyricsLauncher.launch(arrayOf("*/*"))
    }

    if (stageMaximized && !state.loading && state.currentSong != null) {
        FullscreenStage(state, model.videoPlayer, model::toggle, model::stop, { model.next() },
            { stageMaximized = false }, snackbar, window)
        return@SingAlongTheme
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        containerColor = Ink,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column {
                if (tab != 1 && state.currentSong != null) MiniPlayer(state, { tab = 1 }, model::toggle)
                NavigationBar(containerColor = Ink, tonalElevation = 0.dp) {
                    val labels = listOf("Library", "Stage", "Queue", "History", "Settings")
                    val icons = listOf(AppIcons.LibraryMusic, AppIcons.Mic, AppIcons.QueueMusic, AppIcons.History, Icons.Default.Settings)
                    labels.forEachIndexed { index, label ->
                        NavigationBarItem(selected = tab == index, onClick = {
                            if (index == 4) settingsSection = null
                            tab = index
                        }, modifier = Modifier.testTag("nav-${label.lowercase()}"),
                            icon = {
                                BadgedBox(badge = {
                                    if (index == 2 && state.library.queue.isNotEmpty()) Badge { Text("${state.library.queue.size}") }
                                }) { Icon(icons[index], null) }
                            }, label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = Lime,
                                indicatorColor = Panel, selectedTextColor = Lime))
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            BrandHeader()
            if (state.recording.active) TextButton(onClick = { model.stopRecording() },
                enabled = state.recording.phase != com.singalong.core.CapturePhase.SAVING) {
                Text(if (state.recording.phase == com.singalong.core.CapturePhase.SAVING) "Saving take…" else "● Recording · Save take", color = Lime)
            }
            if (state.backupBusy || state.cleanupBusy || state.collectionBusy || state.folderStatus != null || state.backgroundBusy)
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Lime)
            if (state.loading) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Lime) }
            else when (tab) {
                0 -> LibraryScreen(state, model, play, model::reserve, model::favorite, attach,
                    { importLauncher.launch(arrayOf("*/*")) },
                    model::searchSongs, model::moreSongs,
                    { collectionLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                    model::cancelSongCollectionImport,
                    { folderId -> reconnectFolderId = folderId; folderLauncher.launch(null) })
                1 -> StageScreen(state, model::toggle, model::seek, model::stop, { model.next() },
                    { tab = 0 }, attach, model::setMidiTranspose, model::setMidiTempo,
                    model::setLyricOffset, model::useEmbeddedLyrics, model::setMelodyGuide,
                    model::skipInterlude, model.videoPlayer,
                    { settingsSection = SettingsSection.STAGE; tab = 4 },
                    { stageMaximized = true }, { RecordingCard(state, model, { showRecordings = true },
                        { settingsSection = SettingsSection.SOUND; tab = 4 }) },
                    { showRecordings = true })
                2 -> QueueScreen(state, { model.next(); tab = 1 }, model::removeReservation, { tab = 0 },
                    { showRoom = true }, model::moveReservation, model::nameReservation, model::clearQueue)
                3 -> HistoryScreen(state, play, model::clearFinishedHistory)
                4 -> SettingsScreen(state, model, settingsSection, { settingsSection = it },
                    { fontLauncher.launch(arrayOf("*/*")) },
                    { backgroundLauncher.launch(arrayOf("image/*", "video/*")) },
                    { exportLauncher.launch("SingAlong-${System.currentTimeMillis()}.zip") },
                    { restoreLauncher.launch(arrayOf("*/*")) }, { showRoom = true })
            }
        }
    }
}

@Composable
private fun BrandHeader() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(AppIcons.GraphicEq, null, tint = Lime, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text("singalong", fontWeight = FontWeight.Bold, fontSize = 23.sp, letterSpacing = (-1).sp)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(Lime, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text("OFFLINE & ALL YOURS", color = Muted, fontSize = 9.sp, letterSpacing = 1.sp)
        }
    }
}

@Composable
private fun LibraryScreen(
    state: AppState, model: SingAlongViewModel, onPlay: (Song) -> Unit, onReserve: (Song) -> Unit,
    onFavorite: (Song) -> Unit, onLyrics: (Song) -> Unit, onImport: () -> Unit,
    onSearch: (String, Boolean) -> Unit, onMore: () -> Unit,
    onCollection: () -> Unit, onCancelCollection: () -> Unit,
    onChooseFolder: (String?) -> Unit,
) {
    val query = state.search.query
    val favorites = state.search.favoritesOnly
    val songs = state.search.items
    val assetActions = state.assetActionsEnabled
    var libraryTool by rememberSaveable { mutableStateOf<String?>(null) }
    var codeSongId by rememberSaveable { mutableStateOf<String?>(null) }
    var playlistSongId by rememberSaveable { mutableStateOf<String?>(null) }
    when (libraryTool) {
        "keypad" -> SongKeypadDialog(state.library.songs, onPlay, onReserve) { libraryTool = null }
        "playlists" -> PlaylistsDialog(state.library, model, onPlay) { libraryTool = null }
        "folders" -> SongFoldersDialog(state, model, onChooseFolder) { libraryTool = null }
    }
    codeSongId?.let(state.library.songs::findSong)?.let { song ->
        SongCodeDialog(song, { model.setSongCode(song.id, it) }) { codeSongId = null }
    }
    playlistSongId?.let(state.library.songs::findSong)?.let { song ->
        AddToPlaylistDialog(song, state.library.playlists, model) { playlistSongId = null }
    }
    LazyColumn(Modifier.testTag("song-library"), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Column(Modifier.padding(top = 12.dp, bottom = 8.dp)) {
                Text("YOUR ROOM. YOUR RULES.", color = Lime, fontSize = 10.sp, letterSpacing = 2.sp)
                Spacer(Modifier.height(10.dp))
                Text("Good songs.\nGreat company.", fontSize = 37.sp, lineHeight = 41.sp,
                    fontWeight = FontWeight.SemiBold, letterSpacing = (-1.5).sp)
                Spacer(Modifier.height(10.dp))
                Text("A little less scrolling. A little more singing.", color = Muted, fontSize = 13.sp)
            }
        }
        if (state.library.songs.any { it.format == SongFormat.AUDIO } && state.library.songs.all { it.demo } && query.isBlank() && !favorites) {
            item {
                val demo = state.library.songs.first { it.format == SongFormat.AUDIO }
                Surface(color = Lime, shape = RoundedCornerShape(22.dp), onClick = { onPlay(demo) }) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("SOUND CHECK", color = Ink.copy(alpha = .65f), fontSize = 10.sp, letterSpacing = 1.sp)
                            Spacer(Modifier.height(5.dp))
                            Text("Meet your stage.", color = Ink, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                            Text("Play our 32-second original demo", color = Ink.copy(alpha = .75f), fontSize = 12.sp)
                        }
                        Icon(AppIcons.PlayCircle, "Play demo", tint = Ink, modifier = Modifier.size(44.dp))
                    }
                }
            }
        }
        item {
            OutlinedTextField(query, { onSearch(it, favorites) }, modifier = Modifier.fillMaxWidth().testTag("library-search"), singleLine = true,
                placeholder = { Text("Find a song by title, artist or number", fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onSearch("", favorites) }) { Icon(Icons.Default.Close, "Clear search") } },
                shape = RoundedCornerShape(16.dp), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Your library", fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                Spacer(Modifier.weight(1f))
                FilledTonalButton(onClick = onImport, enabled = assetActions,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (state.importing) "Importing…" else "Import songs", fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !favorites, onClick = { onSearch(query, false) }, label = { Text("All songs · ${state.library.songs.size}") })
                FilterChip(selected = favorites, onClick = { onSearch(query, true) }, label = { Text("Favorites") },
                    leadingIcon = { Icon(Icons.Default.FavoriteBorder, null, Modifier.size(16.dp)) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { libraryTool = "keypad" }) { Text("Keypad") }
                TextButton(onClick = { libraryTool = "playlists" }) { Text("Playlists") }
                TextButton(onClick = { libraryTool = "folders" }) { Text("Folders") }
            }
            state.folderStatus?.let { status ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(status, modifier = Modifier.weight(1f), color = Lime, fontSize = 13.sp)
                    TextButton(onClick = model::cancelFolderReview, enabled = !state.folderCommitting) { Text("Cancel scan") }
                }
            }
        }
        items(songs, key = { it.id }) { song ->
            // Resolve full playback/lyric metadata only when the user acts on a result.
            fun act(action: (Song) -> Unit) { state.library.songs.findSong(song.id)?.let(action) }
            SongRow(song, { act(onPlay) }, { act(onReserve) }, { act(onFavorite) }, { act(onLyrics) },
                { codeSongId = song.id }, { playlistSongId = song.id })
        }
        if (state.search.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().testTag("search-loading"), color = Lime) }
        if (state.search.error != null) item {
            Column { Text(state.search.error, color = Muted); TextButton(onClick = onMore) { Text("Retry search") } }
        } else if (!state.search.loading && state.search.nextOffset != null) item {
            OutlinedButton(onClick = onMore, modifier = Modifier.fillMaxWidth().testTag("load-more-songs")) { Text("Load more songs") }
        }
        if (songs.isEmpty() && !state.search.loading && state.search.error == null) item {
            EmptyState(Icons.Default.Search, "No songs here yet", if (query.isNotBlank())
                "Try another title or artist." else "Import a song or add a favorite to get started.")
        }
        item { SongCollectionCard(state, onCollection, onCancelCollection) }
        item {
            Text("MIDI/KAR · Audio · MP4, WebM, MKV and other supported videos · Add LRC lyrics from a song's menu.",
                fontSize = 11.sp, lineHeight = 17.sp, color = Muted)
        }
    }
}

@Composable
private fun SongRow(song: SongSearchItem, onPlay: () -> Unit, onReserve: () -> Unit,
    onFavorite: () -> Unit, onLyrics: () -> Unit, onEditCode: () -> Unit, onPlaylist: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
            .background(if (song.demo) Color(0xFF314332) else Panel).clickable(enabled = !song.missing, onClick = onPlay), Alignment.Center) {
            Icon(if (song.demo) AppIcons.Sun else AppIcons.MusicNote, "Play ${song.title}", tint = Lime)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).clickable(enabled = !song.missing, onClick = onPlay).padding(vertical = 4.dp)) {
            Text(song.title, fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            song.code?.let { Text("No. $it", color = Lime, fontSize = 10.sp) }
            if (song.missing) Text("Missing file · rescan folder", color = Muted, fontSize = 10.sp)
            if (song.format != SongFormat.AUDIO) Text(if (song.format == SongFormat.VIDEO) "VIDEO" else "MIDI · SOUNDFONT", color = Muted, fontSize = 8.sp, letterSpacing = 1.sp)
            if (song.hasLyrics) Text("TIMED LYRICS", color = Lime.copy(alpha = .8f), fontSize = 8.sp, letterSpacing = 1.sp)
        }
        IconButton(onClick = onReserve, enabled = !song.missing) { Icon(AppIcons.AddCircle, "Queue ${song.title}", tint = Muted) }
        Box {
            IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreVert, "Options for ${song.title}", tint = Muted) }
            DropdownMenu(expanded, { expanded = false }) {
                DropdownMenuItem(text = { Text("Play now") }, enabled = !song.missing, onClick = { expanded = false; onPlay() })
                DropdownMenuItem(text = { Text(if (song.favorite) "Remove favorite" else "Add to favorites") },
                    onClick = { expanded = false; onFavorite() })
                DropdownMenuItem(text = { Text(if (song.hasLrc) "Replace LRC lyrics" else "Add LRC lyrics") },
                    onClick = { expanded = false; onLyrics() })
                DropdownMenuItem(text = { Text("Edit song number") }, onClick = { expanded = false; onEditCode() })
                DropdownMenuItem(text = { Text("Add to playlist") }, onClick = { expanded = false; onPlaylist() })
            }
        }
    }
}

@Composable
private fun StageScreen(state: AppState, onToggle: () -> Unit, onSeek: (Long) -> Unit,
    onStop: () -> Unit, onNext: () -> Unit, onLibrary: () -> Unit, onLyrics: (Song) -> Unit,
    onKey: (Int) -> Unit, onTempo: (Int) -> Unit, onOffset: (Int) -> Unit, onEmbedded: () -> Unit,
    onMelody: (Int?, Boolean) -> Unit,
    onSkipInterlude: (Long) -> Unit,
    videoPlayer: Player, onSettings: () -> Unit,
    onMaximize: () -> Unit, recordingCard: @Composable () -> Unit,
    onRecordings: () -> Unit) {
    val song = state.currentSong
    if (song == null) {
        Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            EmptyState(AppIcons.Mic, "The stage is yours", "Pick a song from your library. We'll take it from there.")
            Button(onClick = onLibrary) { Text("Choose a song") }
            TextButton(onClick = onSettings) { Text("Stage settings") }
            TextButton(onClick = onRecordings) { Text("My recordings") }
        }
        return
    }
    var scrubbing by remember(song.id) { mutableStateOf<Float?>(null) }
    val interludes = remember(state.lyrics, state.midiInterludeMarkers, song.lyricOffsetMs) {
        state.lyrics.interludes(state.midiInterludeMarkers, song.lyricOffsetMs)
    }
    val canSkipInterlude = !state.isPreparing && scrubbing == null &&
        (state.sessionPhase == PlaybackPhase.PLAYING || state.sessionPhase == PlaybackPhase.PAUSED) &&
        interludes.any { it.skipTargetAt(state.positionMs, state.durationMs) != null }
    LazyColumn(Modifier.fillMaxSize().testTag("karaoke-stage"), contentPadding = PaddingValues(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            if (song.format == SongFormat.MIDI) Text("Soundfont: ${state.library.soundFont.name}", color = Muted, fontSize = 11.sp)
            Text(if (state.isPreparing) "GETTING READY" else if (state.isPlaying) "NOW SINGING" else "YOUR STAGE",
                color = Lime, fontSize = 10.sp, letterSpacing = 2.sp)
            Spacer(Modifier.height(8.dp))
            Text(song.title, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, textAlign = TextAlign.Center)
            Text(song.artist, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
            if (state.library.currentSinger.isNotBlank()) Text(state.library.currentSinger, color = Lime, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onSettings) { Text("Stage settings") }
                TextButton(onClick = onMaximize) { Text("Maximize Stage") }
            }
        }
        if (state.midiWarnings.isNotEmpty()) item {
            Column(Modifier.fillMaxWidth().testTag("midi-compatibility-notice").clip(RoundedCornerShape(16.dp))
                .background(Panel).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (com.singalong.core.MidiWarning.INCOMPLETE_LYRICS in state.midiWarnings) {
                    Text(if (song.lyrics.isBlank())
                        "Some embedded lyrics were skipped because their timing is damaged. Add an LRC file for complete lyrics."
                        else "The embedded lyrics have damaged timing. Your LRC lyrics are being used instead.",
                        color = MaterialTheme.colorScheme.secondary, fontSize = 13.sp)
                }
                if (com.singalong.core.MidiWarning.IGNORED_TRAILING_NOTE_OFF in state.midiWarnings) {
                    Text("A stray ending event was ignored. The source file has been kept unchanged.",
                        color = MaterialTheme.colorScheme.secondary, fontSize = 13.sp)
                }
            }
        }
        item { StagePresentation(state, videoPlayer) }
        item {
            Column(Modifier.fillMaxWidth()) {
                Slider(value = scrubbing ?: state.positionMs.toFloat().coerceAtMost(state.durationMs.toFloat()),
                    onValueChange = { scrubbing = it },
                    onValueChangeFinished = { scrubbing?.let { onSeek(it.toLong()) }; scrubbing = null },
                    valueRange = 0f..state.durationMs.coerceAtLeast(1).toFloat(), enabled = state.durationMs > 0)
                Row(Modifier.fillMaxWidth()) {
                    Text(formatTime(scrubbing?.toLong() ?: state.positionMs), fontSize = 11.sp, color = Muted)
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(state.durationMs), fontSize = 11.sp, color = Muted)
                }
            }
        }
        if (canSkipInterlude) item {
            OutlinedButton(onClick = { onSkipInterlude(state.sessionGeneration) }) { Text("Skip interlude") }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                IconButton(onClick = onStop, modifier = Modifier.size(52.dp)) { Icon(AppIcons.Stop, "Stop", tint = Muted) }
                FilledIconButton(onClick = onToggle, modifier = Modifier.size(76.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Lime, contentColor = Ink)) {
                    Icon(if (state.isPlaying) AppIcons.Pause else Icons.Default.PlayArrow,
                        if (state.isPlaying) "Pause" else "Play", modifier = Modifier.size(36.dp))
                }
                IconButton(onClick = onNext, modifier = Modifier.size(52.dp)) { Icon(AppIcons.SkipNext, "Next song", tint = Muted) }
            }
        }
        item {
            if (song.format == SongFormat.MIDI) {
                Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Make it your key", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        AdjustmentRow("Key", signed(song.midiTranspose) + " semitones", song.midiTranspose > -12,
                            song.midiTranspose < 12, { onKey(song.midiTranspose - 1) }, { onKey(song.midiTranspose + 1) })
                        AdjustmentRow("Tempo", "${song.midiTempoPercent}%", song.midiTempoPercent > 50,
                            song.midiTempoPercent < 150, { onTempo(song.midiTempoPercent - 5) }, { onTempo(song.midiTempoPercent + 5) })
                        TextButton(onClick = { onKey(0); onTempo(100) },
                            enabled = song.midiTranspose != 0 || song.midiTempoPercent != 100) { Text("Reset key & tempo") }
                        Text("Saved for this song · Drums keep their pitch", color = Muted, fontSize = 11.sp)
                    }
                }
            }
        }
        if (song.format == SongFormat.MIDI) item { MelodyGuideCard(song, state.midiMelody, state.isPreparing, onMelody) }
        item { recordingCard() }
        item {
            if (state.lyrics.lines.isNotEmpty()) {
                Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Lyric timing", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        AdjustmentRow("Lyric offset", "${signed(song.lyricOffsetMs)} ms", song.lyricOffsetMs > -5000,
                            song.lyricOffsetMs < 5000, { onOffset(song.lyricOffsetMs - 50) }, { onOffset(song.lyricOffsetMs + 50) })
                        Text("− earlier · + later · Saved in song time", color = Muted, fontSize = 11.sp)
                        TextButton(onClick = { onOffset(0) }, enabled = song.lyricOffsetMs != 0) { Text("Reset lyric timing") }
                    }
                }
            }
        }
        item {
            Text(if (song.lyrics.isNotBlank()) "Using LRC lyrics" else if (song.embeddedLyrics.lines.isNotEmpty())
                "Using embedded lyrics" else "No timed lyrics yet", color = Muted, fontSize = 11.sp)
            TextButton(onClick = { onLyrics(song) }) {
                Icon(AppIcons.Lyrics, null, Modifier.size(17.dp)); Spacer(Modifier.width(8.dp))
                Text(if (song.lyrics.isEmpty()) "Add LRC lyrics" else "Replace LRC lyrics")
            }
            if (song.lyrics.isNotBlank() && song.embeddedLyrics.lines.isNotEmpty()) {
                TextButton(onClick = onEmbedded) { Text("Use embedded lyrics") }
            }
            Text("${state.library.queue.size} up next · Playback pauses when you leave the app",
                fontSize = 11.sp, color = Muted, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun StagePresentation(state: AppState, videoPlayer: Player, maximized: Boolean = false) {
    val song = state.currentSong ?: return
    val background = state.library.background
    val media: (@Composable () -> Unit)? = when {
        song.format == SongFormat.VIDEO -> ({
            if (state.sessionPhase == PlaybackPhase.ERROR) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Video unavailable. Choose another song.", color = Muted, textAlign = TextAlign.Center)
                }
            } else key(state.sessionGeneration) { StageVideo(videoPlayer, BackgroundScale.FIT, Modifier.fillMaxSize()) }
        })
        background != null -> ({ StageBackdrop(background, state.isPlaying) })
        else -> null
    }
    StageLyricsCard(state, song.lyricOffsetMs, media, song.format != SongFormat.VIDEO || state.lyrics.lines.isNotEmpty(), maximized) {
        Waveform(state.isPlaying)
    }
}

private fun signed(value: Int) = if (value > 0) "+$value" else "$value"

@Composable
internal fun EqualizerCard(settings: EqualizerSettings, unavailable: Boolean, change: (EqualizerSettings) -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Equalizer", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            AdjustmentRow("Bass", "${signed(settings.bassDb)} dB", settings.bassDb > -EQ_LIMIT_DB, settings.bassDb < EQ_LIMIT_DB,
                { change(settings.copy(bassDb = settings.bassDb - 1)) }, { change(settings.copy(bassDb = settings.bassDb + 1)) })
            AdjustmentRow("Mid", "${signed(settings.midDb)} dB", settings.midDb > -EQ_LIMIT_DB, settings.midDb < EQ_LIMIT_DB,
                { change(settings.copy(midDb = settings.midDb - 1)) }, { change(settings.copy(midDb = settings.midDb + 1)) })
            AdjustmentRow("Treble", "${signed(settings.trebleDb)} dB", settings.trebleDb > -EQ_LIMIT_DB, settings.trebleDb < EQ_LIMIT_DB,
                { change(settings.copy(trebleDb = settings.trebleDb - 1)) }, { change(settings.copy(trebleDb = settings.trebleDb + 1)) })
            TextButton(onClick = { change(EqualizerSettings()) }, enabled = settings != EqualizerSettings()) { Text("Reset to flat") }
            Text(if (unavailable) "EQ is unavailable for the current output." else "Saved across songs · ±$EQ_LIMIT_DB dB",
                color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun AdjustmentRow(label: String, value: String, canDecrease: Boolean, canIncrease: Boolean,
    onDecrease: () -> Unit, onIncrease: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Muted, fontSize = 13.sp)
        IconButton(onClick = onDecrease, enabled = canDecrease,
            modifier = Modifier.semantics { contentDescription = "Decrease $label" }) { Text("−", fontSize = 24.sp) }
        Text(value, Modifier.widthIn(min = 100.dp).testTag("$label-value"), textAlign = TextAlign.Center, fontSize = 13.sp)
        IconButton(onClick = onIncrease, enabled = canIncrease) { Icon(Icons.Default.Add, "Increase $label") }
    }
}

@Composable
private fun QueueScreen(state: AppState, onStart: () -> Unit, onRemove: (String) -> Unit, onLibrary: () -> Unit,
    onRoom: () -> Unit, onMove: (String, Int) -> Unit, onName: (String, String) -> Unit, onClear: () -> Unit) {
    var clearing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<com.singalong.core.QueueEntry?>(null) }
    var name by remember { mutableStateOf("") }
    if (clearing) AlertDialog(onDismissRequest = { clearing = false }, title = { Text("Clear the queue?") },
        text = { Text("Remove all ${state.library.queue.size} reservations? The song on stage keeps playing.") },
        confirmButton = { TextButton(onClick = { onClear(); clearing = false }) { Text("Clear all") } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } })
    editing?.let { entry -> AlertDialog(onDismissRequest = { editing = null }, title = { Text("Singer name") },
        text = { OutlinedTextField(name, { if (it.length <= 40) name = it }, singleLine = true, label = { Text("Singer (optional)") }) },
        confirmButton = { TextButton(onClick = { onName(entry.id, name); editing = null }) { Text("Save singer") } },
        dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } }) }
    LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Text("Up next", fontSize = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)
            Text("A good night has a great lineup.", color = Muted, fontSize = 13.sp)
            Row {
                OutlinedButton(onClick = onRoom) { Text(if (state.room.active) "Wi-Fi room · ${state.room.guests} guests" else "Wi-Fi room") }
                Spacer(Modifier.weight(1f))
                if (state.library.queue.isNotEmpty()) TextButton(onClick = { clearing = true }) { Text("Clear queue") }
            }
        }
        state.currentSong?.let { current -> item {
            Surface(color = Panel, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text("ON STAGE", color = Lime, fontSize = 9.sp, letterSpacing = 1.sp)
                    Spacer(Modifier.height(5.dp)); Text(current.title, fontWeight = FontWeight.Medium)
                    Text(current.artist, color = Muted, fontSize = 12.sp)
                    if (state.library.currentSinger.isNotBlank()) Text(state.library.currentSinger, color = Lime, fontSize = 13.sp)
                }
            }
        } }
        items(state.library.queue, key = { it.id }) { entry ->
            val song = state.library.songs.find { it.id == entry.songId }
            val index = state.library.queue.indexOf(entry) + 1
            var menu by remember { mutableStateOf(false) }
            if (song != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(index.toString().padStart(2, '0'), color = Lime, modifier = Modifier.width(38.dp), fontSize = 13.sp)
                Column(Modifier.weight(1f)) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (entry.singer.isNotBlank()) Text(entry.singer, fontSize = 12.sp, color = Lime)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Queue options for ${song.title}") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Edit singer") }, onClick = { editing = entry; name = entry.singer; menu = false })
                        DropdownMenuItem(text = { Text("Move up") }, enabled = index > 1, onClick = { onMove(entry.id, -1); menu = false })
                        DropdownMenuItem(text = { Text("Move down") }, enabled = index < state.library.queue.size, onClick = { onMove(entry.id, 1); menu = false })
                    }
                }
                IconButton(onClick = { onRemove(entry.id) }) { Icon(Icons.Default.Close, "Remove ${song.title} from queue", tint = Muted) }
            }
        }
        item {
            if (state.library.queue.isEmpty()) {
                EmptyState(AppIcons.QueueMusic, "Room for an encore", "Tap + beside a song to add it to the lineup.")
                OutlinedButton(onClick = onLibrary, modifier = Modifier.fillMaxWidth()) { Text("Explore your library") }
            } else {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(8.dp))
                    Text(if (state.currentSong == null) "Start the queue" else "Play next song")
                }
                Text("Songs play in order. Your queue is saved on this device.", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun MiniPlayer(state: AppState, onOpen: () -> Unit, onToggle: () -> Unit) {
    Surface(color = Panel, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.GraphicEq, null, tint = Lime, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(state.currentSong?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                Text(if (state.isPlaying) "Now singing" else "Ready when you are", color = Muted, fontSize = 10.sp)
            }
            IconButton(onClick = onToggle) { Icon(if (state.isPlaying) AppIcons.Pause else Icons.Default.PlayArrow,
                if (state.isPlaying) "Pause" else "Play", tint = Lime) }
        }
    }
}

@Composable
private fun EmptyState(icon: ImageVector, title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = Lime, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(16.dp)); Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp)); Text(body, color = Muted, textAlign = TextAlign.Center, fontSize = 13.sp)
    }
}

@Composable
private fun Waveform(playing: Boolean) {
    // Decorative artwork, not a microphone meter or a measured audio waveform.
    Canvas(Modifier.width(90.dp).height(24.dp)) {
        val heights = listOf(.25f, .55f, .8f, .4f, 1f, .65f, .35f, .8f, .5f, .25f)
        heights.forEachIndexed { index, height ->
            drawRoundRect(Lime.copy(alpha = if (playing) .9f else .35f),
                topLeft = androidx.compose.ui.geometry.Offset(index * size.width / 10, size.height * (1 - height) / 2),
                size = androidx.compose.ui.geometry.Size(size.width / 18, size.height * height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f))
        }
    }
}

internal fun formatTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
internal fun AudioLicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val notices by produceState("Loading notices…") {
        value = withContext(Dispatchers.IO) {
            listOf("FluidSynth (LGPL 2.1)" to "fluidsynth.txt", "GeneralUser GS" to "generaluser-gs.txt",
                "Oboe (Apache 2.0)" to "oboe.txt", "GCEM (Apache 2.0)" to "gcem.txt",
                "NanoHTTPD (BSD 3-clause)" to "nanohttpd.txt", "ZXing (Apache 2.0)" to "zxing.txt")
                .joinToString("\n\n") { (name,file) ->
                    name + "\n\n" + context.assets.open("licenses/$file").bufferedReader().use { it.readText() }
                }
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Open source licenses") },
        text = { Text(notices, fontSize = 12.sp, modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}

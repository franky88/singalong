package com.singalong.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.os.CancellationSignal
import android.os.SystemClock
import com.singalong.app.remote.*
import com.singalong.core.ReservationRequest
import com.singalong.core.ReservationReceipt
import com.singalong.core.RECEIPT_RETENTION_MS
import com.singalong.core.MAX_RESERVATION_RECEIPTS
import com.singalong.core.ROOM_QUEUE_LIMIT
import com.singalong.core.singerName
import com.singalong.core.moveReservation
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.singalong.app.data.LibraryStore
import com.singalong.app.data.LibraryBackup
import com.singalong.app.data.PreparedBackup
import com.singalong.app.data.BackupPreview
import com.singalong.app.data.ManagedStorage
import com.singalong.app.data.StorageCleanupPlan
import com.singalong.app.data.StorageCleanupPreview
import com.singalong.app.data.SongArchive
import com.singalong.app.data.PreparedSongArchive
import com.singalong.app.data.FolderPlan
import com.singalong.app.data.FolderReview
import com.singalong.app.data.SongFolderScanner
import com.singalong.app.data.documentKey
import com.singalong.app.data.localSong
import com.singalong.app.data.localSongFormat
import com.singalong.app.playback.AndroidAudioEngine
import com.singalong.app.playback.MidiAssets
import com.singalong.app.playback.MidiDiagnostics
import com.singalong.app.playback.MidiWork
import com.singalong.core.Library
import com.singalong.core.LrcParser
import com.singalong.core.Lyrics
import com.singalong.core.QueueEntry
import com.singalong.core.Song
import com.singalong.core.SongCatalog
import com.singalong.core.findSong
import com.singalong.core.SongFormat
import com.singalong.core.SoundFont
import com.singalong.core.MidiParser
import com.singalong.core.MidiWarning
import com.singalong.core.PlaybackHistoryTracker
import com.singalong.core.PlaybackRecord
import com.singalong.core.PlaybackOutcome
import com.singalong.core.interruptUnfinished
import com.singalong.core.MAX_HISTORY_RECORDS
import com.singalong.core.SongSearchItem
import com.singalong.core.SongSearchRequest
import com.singalong.core.CatalogChangedException
import com.singalong.core.MAX_SEARCH_TEXT
import com.singalong.core.PLAYLIST_LIMIT
import com.singalong.core.Playlist
import com.singalong.core.PlaylistItem
import com.singalong.core.songCode
import com.singalong.core.withSongCodes
import com.singalong.core.StageSettings
import com.singalong.core.MelodySettings
import com.singalong.core.MidiMelody
import com.singalong.core.EqualizerSettings
import com.singalong.core.InterludeMarker
import com.singalong.core.PlaybackPhase
import com.singalong.core.RoomPlaybackClock
import com.singalong.core.BackgroundScale
import com.singalong.app.data.StageBackgroundFiles
import com.singalong.core.interludes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.io.File
import com.singalong.app.recording.*
import com.singalong.core.RecordingSettings
import androidx.core.content.FileProvider

data class LibrarySearchState(
    val query: String = "",
    val favoritesOnly: Boolean = false,
    val items: List<SongSearchItem> = emptyList(),
    val nextOffset: Int? = null,
    val revision: Long? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

data class AppState(
    val recording: RecordingUiState = RecordingUiState(),
    val library: Library = Library(),
    val loading: Boolean = true,
    val importing: Boolean = false,
    val importingFont: Boolean = false,
    val backgroundBusy: Boolean = false,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val lyrics: Lyrics = Lyrics(emptyList()),
    val midiDiagnostics: MidiDiagnostics? = null,
    val midiWarnings: Set<MidiWarning> = emptySet(),
    val midiMelody: MidiMelody? = null,
    val midiInterludeMarkers: List<InterludeMarker> = emptyList(),
    val equalizerAvailable: Boolean = false,
    val sessionGeneration: Long = 0,
    val sessionPhase: PlaybackPhase = PlaybackPhase.IDLE,
    val sessionOperation: Long = 0,
    val transportSampledAtMs: Long = 0,
    val message: String? = null,
    val backupBusy: Boolean = false,
    val backupStatus: String = "",
    val restorePreview: BackupPreview? = null,
    val room: RoomUiState = RoomUiState(),
    val search: LibrarySearchState = LibrarySearchState(),
    val cleanupBusy: Boolean = false,
    val cleanupStatus: String = "",
    val cleanupPreview: StorageCleanupPreview? = null,
    val collectionBusy: Boolean = false,
    val collectionStatus: String = "",
    val collectionCommitting: Boolean = false,
    val folderStatus: String? = null,
    val folderReview: FolderReview? = null,
    val folderCommitting: Boolean = false,
) {
    val currentSong get() = library.songs.findSong(library.currentSongId)
    val assetActionsEnabled get() = !recording.active && !backgroundBusy && !collectionBusy && !cleanupBusy && cleanupPreview == null &&
        !backupBusy && !importing && !importingFont && restorePreview == null && folderStatus == null && folderReview == null
}

class SingAlongViewModel(application: Application) : AndroidViewModel(application) {
    private val store = LibraryStore(application)
    private val engine = AndroidAudioEngine(application, viewModelScope)
    private val recordings = RecordingController(application)
    private val mutableState = MutableStateFlow(AppState())
    val state = mutableState.asStateFlow()
    val videoPlayer get() = engine.videoPlayer
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val history = PlaybackHistoryTracker { UUID.randomUUID().toString() }
    private val backups = LibraryBackup(application)
    private var backupJob: Job? = null
    private var preparedBackup: PreparedBackup? = null
    private val managedStorage = ManagedStorage(application.filesDir)
    private var cleanupPlan: StorageCleanupPlan? = null
    private var cleanupJob: Job? = null
    private val songArchives = SongArchive(application)
    private var collectionJob: Job? = null
    private val folderScanner = SongFolderScanner(application.contentResolver)
    private var folderJob: Job? = null
    private var folderPlan: FolderPlan? = null
    private var changingSong = false
    private var storageAvailable = false
    private var foreground = true
    private var room: RoomServer? = null
    private var roomEpoch = 0L
    private var roomJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var searchJob: Job? = null
    private var searchCancellation: CancellationSignal? = null
    private var searchGeneration = 0L
    private data class PendingReceipt(val receipt: ReservationReceipt, val result: CompletableDeferred<ReservationReceipt>)
    private val receipts = mutableMapOf<String, PendingReceipt>()
    private val failedReservationEntries = mutableSetOf<String>()

    init {
        viewModelScope.launch { recordings.state.collect { value -> mutableState.update { it.copy(recording = value) } } }
        engine.onChanged = ::refreshTransport
        engine.onEnded = { recordings.stop(); finishHistory(PlaybackOutcome.COMPLETED); next(automatic = true) }
        engine.onError = { recordings.stop("Playback was interrupted."); finishHistory(PlaybackOutcome.ERROR); message(it) }
        engine.onMidiLyrics = { uri,lyrics,encoding ->
            val song=mutableState.value.currentSong
            if (song!=null && song.uri==uri && (song.embeddedLyrics!=lyrics || song.lyricEncoding!=encoding)) {
                changeLibrary { library -> library.copy(songs=library.songs.map {
                    if (it.id==song.id) it.copy(embeddedLyrics=lyrics,lyricEncoding=encoding) else it
                }) }
                mutableState.update { it.copy(lyrics=it.currentSong!!.resolvedLyrics()) }
            }
        }
        viewModelScope.launch {
            for (write in writes) {
                try { write() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { message("Changes couldn't be saved. Check your device's available storage.") }
            }
        }
        viewModelScope.launch {
            try {
                val library = withContext(Dispatchers.IO) {
                    val stored = store.read()
                    val recovered = stored.copy(
                        songs = stored.songs.withSongCodes(),
                        history = stored.history.interruptUnfinished(System.currentTimeMillis()),
                        soundFont = if (stored.soundFont.path == SoundFont.LEGACY_BASIC_PATH) SoundFont() else stored.soundFont,
                    )
                    if (stored != recovered) store.save(recovered)
                    recovered to store.readReservationReceipts()
                }
                library.second.forEach { receipt -> receipts[receipt.request.requestId] = PendingReceipt(receipt, CompletableDeferred(receipt)) }
                storageAvailable = true
                engine.soundFont = library.first.soundFont
                engine.setEqualizer(library.first.equalizer)
                mutableState.update { it.copy(library = library.first, loading = false) }
                refreshSearch(reset = true)
                library.first.songs.findSong(library.first.currentSongId)?.let { song ->
                    mutableState.update { it.copy(lyrics = song.resolvedLyrics()) }
                    loadSong(song,false)
                }
            } catch (_: Exception) {
                storageAvailable = false
                mutableState.update { it.copy(loading = false,
                    search = it.search.copy(error = "Library search is unavailable until storage is recovered."),
                    message = "Your saved library couldn't be opened. Its files have been preserved; library changes are disabled to protect it.") }
            }
        }
        viewModelScope.launch {
            while (isActive) { refreshTransport(); delay(100) }
        }
    }

    private fun refreshTransport() {
        val wasPlaying = mutableState.value.isPlaying
        val transport = engine.snapshot()
        if (transport.isPlaying) recordings.observePlaying(transport.positionMs)
        else if (recordings.playbackStarted) recordings.stop("Playback paused or finished.")
        val sampledAt = SystemClock.elapsedRealtime()
        mutableState.update { it.copy(isPlaying = transport.isPlaying, isPreparing = transport.isPreparing,
            positionMs = transport.positionMs, durationMs = transport.durationMs, midiDiagnostics = transport.midi,
            midiWarnings = transport.warnings, midiMelody = transport.melody,
            midiInterludeMarkers = transport.interludeMarkers, equalizerAvailable = transport.equalizerAvailable,
            sessionGeneration = transport.sessionGeneration, sessionPhase = transport.sessionPhase,
            sessionOperation = transport.sessionOperation,
            transportSampledAtMs = if (it.positionMs != transport.positionMs || it.durationMs != transport.durationMs ||
                it.sessionGeneration != transport.sessionGeneration || it.sessionPhase != transport.sessionPhase ||
                it.sessionOperation != transport.sessionOperation) sampledAt else it.transportSampledAtMs) }
        if (!changingSong && storageAvailable) {
            if (transport.isPlaying) mutableState.value.currentSong?.let { song ->
                history.playing(song, System.currentTimeMillis())?.let(::updateHistory)
            } else if (wasPlaying) history.checkpoint(transport.positionMs)?.let(::updateHistory)
        }
    }

    private fun changeLibrary(transform: (Library) -> Library) {
        if (!storageAvailable) return
        val before = mutableState.value.library
        val transformed = transform(before)
        val library = transformed.copy(songs = transformed.songs.withSongCodes())
        mutableState.update { it.copy(library = library) }
        writes.trySend {
            val snapshot = withoutFailedReservations(library)
            withContext(Dispatchers.IO) { store.save(snapshot) }
            if (before.songs != library.songs) refreshSearch(reset = true)
        }
    }

    fun searchSongs(query: String, favoritesOnly: Boolean) {
        val text = query.take(MAX_SEARCH_TEXT)
        val previous = mutableState.value.search
        if (text == previous.query && favoritesOnly == previous.favoritesOnly) return
        mutableState.update { it.copy(search = it.search.copy(query = text, favoritesOnly = favoritesOnly)) }
        refreshSearch(reset = true, debounce = true)
    }

    fun moreSongs() = refreshSearch(reset = mutableState.value.search.items.isEmpty())

    private fun refreshSearch(reset: Boolean, debounce: Boolean = false) {
        if (!storageAvailable) return
        val previous = mutableState.value.search
        if (!reset && (previous.loading || previous.nextOffset == null)) return
        searchJob?.cancel(); searchCancellation?.cancel()
        val generation = ++searchGeneration
        val cancellation = CancellationSignal().also { searchCancellation = it }
        val request = SongSearchRequest(previous.query, previous.favoritesOnly,
            if (reset) 0 else previous.nextOffset!!, if (reset) null else previous.revision)
        mutableState.update { it.copy(search = if (reset) previous.copy(items = emptyList(), nextOffset = null,
            revision = null, loading = true, error = null) else previous.copy(loading = true, error = null)) }
        searchJob = viewModelScope.launch {
            try {
                if (debounce) delay(200)
                val page = withContext(Dispatchers.IO) { store.searchSongs(request, cancellation) }
                if (generation != searchGeneration) return@launch
                mutableState.update { it.copy(search = it.search.copy(
                    items = if (reset) page.items else it.search.items + page.items,
                    nextOffset = page.nextOffset, revision = page.revision, loading = false)) }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: CatalogChangedException) {
                if (generation == searchGeneration) refreshSearch(reset = true)
            } catch (_: Exception) {
                if (generation == searchGeneration && !cancellation.isCanceled) mutableState.update {
                    it.copy(search = it.search.copy(loading = false, error = "Search couldn't finish. Try again."))
                }
            }
        }
    }

    private fun withoutFailedReservations(library: Library) = if (failedReservationEntries.isEmpty()) library
        else library.copy(queue = library.queue.filterNot { it.id in failedReservationEntries })

    private fun updateHistory(record: PlaybackRecord) = changeLibrary { library ->
        library.copy(history = (listOf(record) + library.history.filterNot { it.id == record.id }).take(MAX_HISTORY_RECORDS))
    }
    private fun finishHistory(outcome: PlaybackOutcome) {
        history.finish(outcome, System.currentTimeMillis(), mutableState.value.positionMs)?.let(::updateHistory)
    }
    private fun canEdit() = storageAvailable && !mutableState.value.backupBusy && !mutableState.value.collectionBusy &&
        mutableState.value.restorePreview == null && !mutableState.value.folderCommitting
    private fun assetWorkAllowed(allowCleanupReview: Boolean = false) = canEdit() && !recordings.state.value.active && !mutableState.value.cleanupBusy &&
        !mutableState.value.importing && !mutableState.value.importingFont && !mutableState.value.backgroundBusy &&
        mutableState.value.folderStatus == null && mutableState.value.folderReview == null &&
        (allowCleanupReview || mutableState.value.cleanupPreview == null)

    private suspend fun <T> storageOperation(action: () -> T): T {
        val result = CompletableDeferred<T>()
        writes.send {
            try { result.complete(withContext(Dispatchers.IO) { action() }) }
            catch (error: Exception) { result.completeExceptionally(error) }
        }
        return result.await()
    }

    internal suspend fun awaitStorageWrites() = storageOperation { Unit }

    fun play(song: Song) {
        if (!canEdit()) return
        if (song.folderTrack?.missing == true) { message("This song's file is missing. Rescan or reconnect its folder."); return }
        recordings.stop("A different song was selected."); recordings.stopPreview()
        finishHistory(PlaybackOutcome.SKIPPED)
        changeLibrary { it.copy(currentSongId = song.id, currentSinger = "") }
        mutableState.update { it.copy(lyrics = song.resolvedLyrics(), positionMs = 0, durationMs = 0) }
        loadSong(song,foreground)
    }

    fun toggle() { if (canEdit()) { recordings.stop("Playback paused."); recordings.stopPreview(); engine.toggle() } }
    fun seek(positionMs: Long) { if (canEdit()) { recordings.stop("Playback position changed."); engine.seek(positionMs) } }
    fun skipInterlude(generation: Long) {
        if (!canEdit()) return
        val state = mutableState.value
        val song = state.currentSong ?: return
        val current = engine.snapshot()
        if (current.sessionGeneration != generation || current.isPreparing ||
            current.sessionPhase !in listOf(PlaybackPhase.PLAYING, PlaybackPhase.PAUSED)) return
        val target = state.lyrics.interludes(current.interludeMarkers, song.lyricOffsetMs)
            .firstNotNullOfOrNull { it.skipTargetAt(current.positionMs, current.durationMs) } ?: return
        recordings.stop("The interlude was skipped."); engine.seek(target)
    }
    fun stop() {
        if (!canEdit()) return
        recordings.stop("Playback stopped."); recordings.stopPreview()
        finishHistory(PlaybackOutcome.STOPPED)
        changingSong = true
        try { engine.stop() } finally { changingSong = false }
        changeLibrary { it.copy(currentSongId = null, currentSinger = "") }
        mutableState.update { it.copy(lyrics = Lyrics(emptyList()), positionMs = 0, durationMs = 0) }
    }

    fun reserve(song: Song) {
        if (!canEdit()) return
        if (song.folderTrack?.missing == true) { message("This song's file is missing. Rescan or reconnect its folder."); return }
        if (mutableState.value.library.queue.size >= ROOM_QUEUE_LIMIT) { message("The queue is full (200 songs). Play or remove a reservation first."); return }
        changeLibrary { it.copy(queue = it.queue + QueueEntry(UUID.randomUUID().toString(), song.id)) }
        message("${song.title} added to the queue")
    }

    fun removeReservation(entryId: String) { if (canEdit()) changeLibrary {
        it.copy(queue = it.queue.filterNot { entry -> entry.id == entryId })
    } }

    fun moveReservation(entryId: String, direction: Int) { if (canEdit()) changeLibrary { it.copy(queue = it.queue.moveReservation(entryId, direction)) } }
    fun clearQueue() { if (canEdit()) changeLibrary { it.copy(queue = emptyList()) } }
    fun nameReservation(entryId: String, name: String) {
        if (!canEdit()) return
        try { val normalized = singerName(name); changeLibrary { it.copy(queue = it.queue.map { entry -> if (entry.id == entryId) entry.copy(singer = normalized) else entry }) } }
        catch (_: IllegalArgumentException) { message("Use a singer name of up to 40 characters without control characters.") }
    }

    fun next(automatic: Boolean = false) {
        if (!canEdit()) return
        recordings.stop(if (automatic) "Song completed." else "Advanced to the next song.")
        if (!automatic) finishHistory(PlaybackOutcome.SKIPPED)
        val library = mutableState.value.library
        val entry = library.queue.firstOrNull()
        if (entry == null) {
            if (!automatic) stop()
            return
        }
        val song = library.songs.findSong(entry.songId) ?: return
        changeLibrary { it.copy(queue = it.queue.drop(1), currentSongId = song.id, currentSinger = entry.singer) }
        mutableState.update { it.copy(lyrics = song.resolvedLyrics(), positionMs = 0, durationMs = 0) }
        loadSong(song,foreground)
    }

    fun favorite(song: Song) { if (canEdit()) changeLibrary { library ->
        library.copy(songs = library.songs.map { if (it.id == song.id) it.copy(favorite = !it.favorite) else it })
    } }

    fun setSongCode(songId: String, input: String): String? {
        if (!canEdit()) return "The library is busy. Try again shortly."
        val code = songCode(input) ?: return "Enter a song number of 1 to 8 digits, greater than zero."
        val catalog = SongCatalog.of(mutableState.value.library.songs)
        if (catalog.findByCode(code)?.id?.let { it != songId } == true) return "That song number is already in use."
        changeLibrary { it.copy(songs = it.songs.map { song -> if (song.id == songId) song.copy(code = code) else song }) }
        return null
    }

    fun savePlaylistName(playlistId: String?, name: String): String? {
        if (!canEdit()) return "The library is busy. Try again shortly."
        val playlists = mutableState.value.library.playlists
        if (playlistId == null && playlists.size >= PLAYLIST_LIMIT) return "The library supports up to $PLAYLIST_LIMIT playlists."
        val existing = playlists.firstOrNull { it.id == playlistId }
        if (playlistId != null && existing == null) return "The playlist is unavailable."
        val playlist = try { Playlist(existing?.id ?: UUID.randomUUID().toString(), name.trim(), existing?.items.orEmpty()) }
        catch (error: IllegalArgumentException) { return error.message }
        changeLibrary { library -> library.copy(playlists = if (existing == null) playlists + playlist
            else playlists.map { if (it.id == playlist.id) playlist else it }) }
        return null
    }

    fun deletePlaylist(playlistId: String) {
        if (canEdit()) changeLibrary { library -> library.copy(playlists = library.playlists.filterNot { it.id == playlistId }) }
    }

    fun addToPlaylist(playlistId: String, songId: String) = editPlaylist(playlistId) { items ->
        when {
            items.any { it.songId == songId } -> items.also { message("This song is already in the playlist.") }
            items.size == ROOM_QUEUE_LIMIT -> items.also { message("This playlist already has $ROOM_QUEUE_LIMIT songs.") }
            mutableState.value.library.songs.findSong(songId) == null -> items
            else -> items + PlaylistItem(UUID.randomUUID().toString(), songId)
        }
    }

    fun removePlaylistItem(playlistId: String, itemId: String) = editPlaylist(playlistId) { items ->
        items.filterNot { it.id == itemId }
    }

    fun movePlaylistItem(playlistId: String, itemId: String, step: Int) = editPlaylist(playlistId) { items ->
        val from = items.indexOfFirst { it.id == itemId }
        val to = from + step
        if (from < 0 || to !in items.indices) items else items.toMutableList().apply { add(to, removeAt(from)) }
    }

    private fun editPlaylist(playlistId: String, edit: (List<PlaylistItem>) -> List<PlaylistItem>) {
        if (canEdit()) changeLibrary { library -> library.copy(playlists = library.playlists.map {
            if (it.id == playlistId) it.copy(items = edit(it.items)) else it
        }) }
    }

    fun reservePlaylist(playlistId: String) {
        if (!canEdit()) return
        val library = mutableState.value.library
        val items = library.playlists.firstOrNull { it.id == playlistId }?.items.orEmpty()
        if (items.isEmpty()) return
        if (items.size > ROOM_QUEUE_LIMIT - library.queue.size) {
            message("This playlist needs ${items.size} spaces in the queue. Remove reservations and try again."); return
        }
        if (items.any { library.songs.findSong(it.songId)?.folderTrack?.missing == true }) {
            message("This playlist contains missing files. Rescan or reconnect the folder first."); return
        }
        val entries = items.map { QueueEntry(UUID.randomUUID().toString(), it.songId) }
        changeLibrary { it.copy(queue = it.queue + entries) }
        message("Queued ${entries.size} songs in playlist order")
    }

    fun scanSongFolder(uri: Uri, reconnectId: String? = null) {
        if (!assetWorkAllowed()) return
        val library = mutableState.value.library
        if (reconnectId != null && library.folders.none { it.id == reconnectId }) return
        mutableState.update { it.copy(folderStatus = "Scanning song folder…") }
        folderJob = viewModelScope.launch {
            try {
                val caller = currentCoroutineContext()
                val plan = withContext(Dispatchers.IO) { folderScanner.scan(library, uri, reconnectId) { caller.ensureActive() } }
                folderPlan = plan
                mutableState.update { it.copy(folderReview = plan.review) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                message(if (error is SecurityException) "Folder access expired. Choose Reconnect and select it again."
                    else error.message ?: "The folder scan could not finish. Try reconnecting it.")
            } finally { mutableState.update { it.copy(folderStatus = null) } }
        }
    }

    fun cancelFolderReview() {
        if (mutableState.value.folderCommitting) return
        folderJob?.cancel()
        folderPlan = null
        mutableState.update { it.copy(folderReview = null) }
    }

    fun confirmFolderReview() {
        val plan = folderPlan ?: return
        if (!canEdit()) return
        folderPlan = null
        finishHistory(PlaybackOutcome.STOPPED)
        changingSong = true
        try { engine.stop() } finally { changingSong = false }
        mutableState.update { it.copy(folderStatus = "Saving folder changes…", folderReview = null, folderCommitting = true) }
        folderJob = viewModelScope.launch {
            try {
                val updated = storageOperation {
                    val resolver = getApplication<Application>().contentResolver
                    val tree = Uri.parse(plan.folder.treeUri)
                    val hadGrant = resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
                    val before = store.read()
                    val next = plan.apply(before)
                    resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    try { store.save(next) }
                    catch (error: Exception) {
                        if (!hadGrant) runCatching { resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        throw error
                    }
                    val oldTree = before.folders.firstOrNull { it.id == plan.folder.id }?.treeUri
                    if (oldTree != null && oldTree != plan.folder.treeUri && next.songs.none { it.uri.startsWith("$oldTree/document/") }) {
                        runCatching { resolver.releasePersistableUriPermission(Uri.parse(oldTree), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    }
                    next
                }
                mutableState.update { it.copy(library = updated, lyrics = updated.songs.findSong(updated.currentSongId)?.resolvedLyrics() ?: Lyrics(emptyList())) }
                refreshSearch(reset = true)
                message("Folder saved · ${plan.review.added} added · ${plan.review.missing} missing")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message("Folder changes could not be saved. Reconnect the folder and try again.") }
            finally {
                mutableState.update { it.copy(folderCommitting = false, folderStatus = null) }
                if (viewModelScope.isActive) mutableState.value.currentSong?.let { loadSong(it, false) }
            }
        }
    }

    fun importSongCollection(uri: Uri) {
        if (!assetWorkAllowed()) return
        stopRoom()
        finishHistory(PlaybackOutcome.STOPPED)
        changingSong = true
        try { engine.stop() } finally { changingSong = false }
        mutableState.update { it.copy(collectionBusy = true, collectionStatus = "Checking song collection…") }
        collectionJob = viewModelScope.launch {
            var prepared: PreparedSongArchive? = null
            try {
                val caller = currentCoroutineContext()
                withContext(Dispatchers.IO) {
                    val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: error("The song ZIP could not be opened.")
                    prepared = songArchives.prepare(input, { caller.ensureActive() }) { progress ->
                        mutableState.update { it.copy(collectionStatus = progress) }
                    }
                }
                caller.ensureActive()
                storageOperation { caller.ensureActive() } // Drain earlier saves before the append commit.
                caller.ensureActive()
                mutableState.update { it.copy(collectionCommitting = true, collectionStatus = "Adding ${prepared!!.songs.size} songs…") }
                val result = withContext(NonCancellable + Dispatchers.IO) { songArchives.install(prepared!!, store) }
                mutableState.update { it.copy(library = result.library) }
                message("Added ${result.added} songs" + if (result.existing > 0) " · ${result.existing} already in your library" else "")
                refreshSearch(reset = true)
            } catch (cancelled: CancellationException) { message("Song collection import cancelled"); throw cancelled }
            catch (error: Exception) { message(backupError(error, "The song ZIP couldn't be imported. Your existing library was preserved. Check free space and choose a ZIP of MIDI/KAR files.")) }
            finally {
                withContext(NonCancellable + Dispatchers.IO) { prepared?.close() }
                mutableState.update { it.copy(collectionBusy = false, collectionCommitting = false, collectionStatus = "") }
                if (viewModelScope.isActive) mutableState.value.currentSong?.let { loadSong(it, false) }
            }
        }
    }

    fun cancelSongCollectionImport() { if (!mutableState.value.collectionCommitting) collectionJob?.cancel() }

    fun importSongs(uris: List<Uri>) {
        if (uris.isEmpty() || !assetWorkAllowed()) return
        mutableState.update { it.copy(importing = true) }
        viewModelScope.launch {
            var failed = 0
            val imported = withContext(Dispatchers.IO) {
                uris.distinct().mapNotNull { uri ->
                    try {
                        val name = store.displayName(uri)
                        val format = requireNotNull(localSongFormat(name))
                        val sequence = if (format == SongFormat.MIDI) MidiParser.parse(MidiAssets.readMidi(getApplication(), uri.toString())) else null
                        getApplication<Application>().contentResolver.takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        localSong(name, uri.toString(), format, sequence)
                    } catch (_: Exception) { failed++; null }
                }
            }
            val existing = mutableState.value.library.songs.mapTo(HashSet()) { documentKey(it.uri) }
            val newSongs = imported.filter { existing.add(documentKey(it.uri)) }
            changeLibrary { it.copy(songs = it.songs + newSongs) }
            mutableState.update { it.copy(importing = false) }
            message("${newSongs.size} song(s) imported" + if (failed > 0) ". $failed couldn't be imported; choose supported audio, video, or a valid MIDI/KAR file." else "")
        }
    }

    fun attachLyrics(songId: String, uri: Uri) {
        if (!assetWorkAllowed()) return
        mutableState.update { it.copy(importing = true) }
        viewModelScope.launch {
            try {
                val (text, parsed) = withContext(Dispatchers.IO) {
                    val text = store.readLyrics(uri)
                    text to LrcParser.parse(text)
                }
                require(parsed.lines.isNotEmpty()) { "No timed lines found. Choose an LRC file with [mm:ss] timestamps." }
                changeLibrary { library -> library.copy(songs = library.songs.map { song ->
                    if (song.id == songId) song.copy(lyrics = text, title = parsed.title ?: song.title,
                        artist = parsed.artist ?: song.artist) else song
                }) }
                if (mutableState.value.library.currentSongId == songId) {
                    mutableState.update { it.copy(lyrics = parsed) }
                }
                message("Timed lyrics added")
            } catch (error: Exception) { message(error.message ?: "The lyrics file could not be read.") }
            finally { mutableState.update { it.copy(importing = false) } }
        }
    }

    fun chooseSoundFont(uri: Uri) {
        if (!assetWorkAllowed()) return
        mutableState.update { it.copy(importingFont = true) }
        viewModelScope.launch {
            try {
                val font = withContext(MidiWork.dispatcher) {
                    MidiAssets.importFont(getApplication(), uri, store.displayName(uri))
                }
                engine.soundFont = font
                changeLibrary { it.copy(soundFont = font) }
                mutableState.value.currentSong?.takeIf { it.format == SongFormat.MIDI }?.let {
                    loadSong(it,false)
                }
                message("${font.name} ready · ${font.presets} preset(s)")
            } catch (error: Exception) { message(error.message ?: "The soundfont could not be loaded.") }
            finally { mutableState.update { it.copy(importingFont = false) } }
        }
    }
    fun useDefaultSoundFont() {
        if (!assetWorkAllowed()) return
        val font = SoundFont()
        engine.soundFont = font
        changeLibrary { it.copy(soundFont = font) }
        mutableState.value.currentSong?.takeIf { it.format == SongFormat.MIDI }?.let { loadSong(it,false) }
    }

    fun chooseStageBackground(uri: Uri) {
        if (!assetWorkAllowed()) return
        mutableState.update { it.copy(backgroundBusy = true) }
        viewModelScope.launch {
            try {
                val caller = currentCoroutineContext()
                val background = withContext(Dispatchers.IO) {
                    StageBackgroundFiles.import(getApplication(), uri, store.displayName(uri)) { caller.ensureActive() }
                }
                changeLibrary { it.copy(background = background) }
                message("Stage background ready")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { message(error.message ?: "The background could not be imported.") }
            finally { mutableState.update { it.copy(backgroundBusy = false) } }
        }
    }

    fun clearStageBackground() {
        if (assetWorkAllowed()) changeLibrary { it.copy(background = null) }
    }

    fun setBackgroundScale(scale: BackgroundScale) {
        if (assetWorkAllowed()) changeLibrary { it.copy(background = it.background?.copy(scale = scale)) }
    }
    private fun loadSong(song: Song, play: Boolean, capture: PlaybackCapture? = null) {
        if (song.folderTrack?.missing == true) {
            engine.stop()
            message("This song's file is missing. Rescan or reconnect its folder.")
            return
        }
        changingSong = true
        try { engine.load(song.uri, play, song.format, song.midiTranspose, song.midiTempoPercent, song.melody, capture) }
        finally { changingSong = false }
        refreshTransport()
    }
    fun setMidiTranspose(value: Int) {
        recordings.stop("The key changed.")
        if (!canEdit()) return
        val song=mutableState.value.currentSong?.takeIf { it.format==SongFormat.MIDI } ?: return
        val key=value.coerceIn(-12,12)
        changeLibrary { library -> library.copy(songs=library.songs.map { if (it.id==song.id) it.copy(midiTranspose=key) else it }) }
        engine.setMidiControls(key,song.midiTempoPercent)
    }
    fun setMidiTempo(value: Int) {
        recordings.stop("The tempo changed.")
        if (!canEdit()) return
        val song=mutableState.value.currentSong?.takeIf { it.format==SongFormat.MIDI } ?: return
        val tempo=value.coerceIn(50,150)
        changeLibrary { library -> library.copy(songs=library.songs.map { if (it.id==song.id) it.copy(midiTempoPercent=tempo) else it }) }
        engine.setMidiControls(song.midiTranspose,tempo)
    }
    fun setMelodyGuide(channel: Int?, muted: Boolean) {
        if (!canEdit()) return
        val state = mutableState.value
        val song = state.currentSong?.takeIf { it.format == SongFormat.MIDI } ?: return
        val available = state.midiMelody ?: return
        if (channel != null && available.channels.none { it.number == channel }) return
        val selection = MelodySettings(channel, muted)
        val next = if (available.selectedChannel(selection) == null) selection.copy(muted = false) else selection
        if (song.melody == next) return
        changeLibrary { library -> library.copy(songs = library.songs.map {
            if (it.id == song.id) it.copy(melody = next) else it
        }) }
        engine.setMidiMelody(next)
    }
    fun setLyricOffset(value: Int) {
        if (!canEdit()) return
        val song=mutableState.value.currentSong ?: return
        changeLibrary { library -> library.copy(songs=library.songs.map {
            if (it.id==song.id) it.copy(lyricOffsetMs=value.coerceIn(-5000,5000)) else it
        }) }
    }
    fun setStageSettings(settings: StageSettings) {
        if (!canEdit()) { message("The library is busy. Try saving stage appearance again shortly."); return }
        if (settings != mutableState.value.library.stageSettings) {
            changeLibrary { it.copy(stageSettings = settings) }
        }
    }
    fun setEqualizer(settings: EqualizerSettings) {
        if (!canEdit() || mutableState.value.library.equalizer == settings) return
        changeLibrary { it.copy(equalizer = settings) }
        engine.setEqualizer(settings)
    }
    fun useEmbeddedLyrics() {
        if (!canEdit()) return
        val song=mutableState.value.currentSong ?: return
        changeLibrary { library -> library.copy(songs=library.songs.map { if (it.id==song.id) it.copy(lyrics="") else it }) }
        mutableState.update { it.copy(lyrics=song.embeddedLyrics) }
    }
    fun onForeground() { foreground = true; engine.setForeground(true) }
    fun onBackground() { foreground = false; recordings.stop("Recording finished when the app left the foreground."); recordings.stopPreview(); stopRoom(); engine.setForeground(false) }
    fun startRecording(settings: RecordingSettings) {
        if (!assetWorkAllowed() || !foreground) return
        val song = mutableState.value.currentSong ?: return
        if (song.folderTrack?.missing == true) return
        engine.pause(); finishHistory(PlaybackOutcome.STOPPED)
        recordings.start(song, mutableState.value.sessionGeneration + 1, settings) { capture ->
            if (foreground && mutableState.value.currentSong?.id == song.id) loadSong(song, true, capture)
            else recordings.stop("The selected song changed before recording started.")
        }
    }
    fun stopRecording(discard: Boolean = false) { recordings.stop(discard = discard) }
    fun setRecordingSettings(settings: RecordingSettings) = recordings.settings(settings)
    fun previewRecording(id: String) { engine.pause(); recordings.preview(id) }
    fun stopRecordingPreview() = recordings.stopPreview()
    fun deleteRecording(id: String) = recordings.delete(id)
    fun recoverRecording(id: String) = recordings.recover(id)
    fun clearRecordingError() = recordings.clearError()
    fun shareRecording(id: String, m4a: Boolean) {
        fun share(file: File?) {
            if (file == null || !foreground) return
            try {
                val context = getApplication<Application>()
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.recordings", file)
                val intent = Intent(Intent.ACTION_SEND).setType(if (m4a) "audio/mp4" else "audio/wav")
                    .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply { clipData = android.content.ClipData.newRawUri("Recording", uri) }
                context.startActivity(Intent.createChooser(intent, "Share recording").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { message("No app could open the recording share sheet.") }
        }
        if (m4a) recordings.export(id, ::share) else share(recordings.wav(id))
    }
    fun dismissMessage() = mutableState.update { it.copy(message = null) }
    private fun message(text: String) = mutableState.update { it.copy(message = text) }
    fun clearFinishedHistory() {
        if (canEdit()) changeLibrary { it.copy(history = it.history.filter { record -> record.outcome == PlaybackOutcome.IN_PROGRESS }) }
    }

    fun exportBackup(uri: Uri) {
        if (!assetWorkAllowed()) return
        engine.pause()
        mutableState.update { it.copy(backupBusy = true, backupStatus = "Creating portable backup…") }
        backupJob = viewModelScope.launch {
            var archive: File? = null
            try {
                val caller = currentCoroutineContext()
                storageOperation {
                    archive = backups.export(store.read()) { caller.ensureActive() }
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { output ->
                        archive!!.inputStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) { caller.ensureActive(); val count = input.read(buffer); if (count < 0) break; output.write(buffer, 0, count) }
                        }
                    } ?: error("The backup destination could not be opened.")
                }
                message("Portable backup saved with song files, soundfont and history")
            } catch (cancelled: CancellationException) { message("Backup cancelled"); throw cancelled }
            catch (error: Exception) { message(backupError(error, "Backup couldn't be saved. Check that song files are available and there is enough free storage.")) }
            finally {
                archive?.delete()
                mutableState.update { it.copy(backupBusy = false, backupStatus = "") }
            }
        }
    }

    fun prepareRestore(uri: Uri) {
        if (!assetWorkAllowed()) return
        engine.pause()
        mutableState.update { it.copy(backupBusy = true, backupStatus = "Checking backup and song files…") }
        backupJob = viewModelScope.launch {
            var loaded: PreparedBackup? = null
            try {
                val caller = currentCoroutineContext()
                withContext(Dispatchers.IO) {
                    val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: error("The backup could not be opened.")
                    loaded = backups.prepare(input) { caller.ensureActive() }
                }
                caller.ensureActive()
                preparedBackup = loaded
                mutableState.update { it.copy(restorePreview = loaded!!.preview) }
                loaded = null
            } catch (cancelled: CancellationException) { message("Restore cancelled"); throw cancelled }
            catch (error: Exception) { message(backupError(error, "Choose a complete SingAlong ZIP backup. The selected file could not be validated.")) }
            finally {
                loaded?.let { pending -> withContext(NonCancellable + Dispatchers.IO) { pending.close() } }
                mutableState.update { it.copy(backupBusy = false, backupStatus = "") }
            }
        }
    }

    fun cancelRestore() {
        val pending = preparedBackup ?: return
        preparedBackup = null
        mutableState.update { it.copy(restorePreview = null) }
        viewModelScope.launch(Dispatchers.IO) { pending.close() }
    }

    fun confirmRestore() {
        val pending = preparedBackup ?: return
        if (mutableState.value.backupBusy) return
        stopRoom()
        preparedBackup = null
        mutableState.update { it.copy(backupBusy = true, backupStatus = "Restoring library…", restorePreview = null) }
        changingSong = true
        try { engine.stop() } finally { changingSong = false }
        backupJob = viewModelScope.launch {
            try {
                val restored = storageOperation { backups.restore(pending, store) }
                history.reset()
                engine.soundFont = restored.soundFont
                engine.setEqualizer(restored.equalizer)
                mutableState.update { it.copy(library = restored, lyrics = restored.songs.findSong(restored.currentSongId)?.resolvedLyrics() ?: Lyrics(emptyList())) }
                refreshSearch(reset = true)
                restored.songs.findSong(restored.currentSongId)?.let { loadSong(it, false) }
                message("Restored ${restored.songs.size} songs with files, settings and history")
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) {
                mutableState.value.currentSong?.let { loadSong(it, false) }
                message("Restore failed. Your existing library was preserved. Check free storage and try restoring again.")
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { pending.close() }
                mutableState.update { it.copy(backupBusy = false, backupStatus = "") }
            }
        }
    }

    fun cancelBackupWork() { if (mutableState.value.backupStatus != "Restoring library…") backupJob?.cancel() }

    fun reviewStorageCleanup() {
        if (!storageAvailable) { message("Open or recover your library before reviewing unused copies."); return }
        if (!assetWorkAllowed()) return
        cleanupPlan = null
        mutableState.update { it.copy(cleanupBusy = true, cleanupStatus = "Checking unused copies…", cleanupPreview = null) }
        cleanupJob = viewModelScope.launch {
            try {
                val caller = currentCoroutineContext()
                val live = mutableState.value.library
                val plan = storageOperation { store.withLibrarySnapshot { stored ->
                    managedStorage.scan(listOf(stored, live)) { caller.ensureActive() }
                } }
                caller.ensureActive()
                if (plan.preview.files == 0) message("No unused copies to remove.") else {
                    cleanupPlan = plan
                    mutableState.update { it.copy(cleanupPreview = plan.preview) }
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { message("Storage review couldn't finish. Your files have been kept. Try again.")
            } finally { mutableState.update { it.copy(cleanupBusy = false, cleanupStatus = "") } }
        }
    }

    fun cancelStorageCleanup() {
        cleanupPlan = null
        mutableState.update { it.copy(cleanupPreview = null) }
    }

    fun confirmStorageCleanup() {
        val plan = cleanupPlan ?: return
        if (!assetWorkAllowed(allowCleanupReview = true)) return
        cleanupPlan = null
        mutableState.update { it.copy(cleanupBusy = true, cleanupStatus = "Removing unused copies…", cleanupPreview = null) }
        cleanupJob = viewModelScope.launch {
            try {
                val live = mutableState.value.library
                val result = storageOperation { store.withLibrarySnapshot { stored -> managedStorage.collect(plan, listOf(stored, live)) } }
                val size = android.text.format.Formatter.formatShortFileSize(getApplication(), result.removedBytes)
                message("Removed ${result.removedFiles} unused copies · $size freed." +
                    if (result.keptFiles > 0) " ${result.keptFiles} kept because they changed or are in use." else "")
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { message("Cleanup couldn't finish. Review unused copies again to check what remains.")
            } finally { mutableState.update { it.copy(cleanupBusy = false, cleanupStatus = "") } }
        }
    }
    private fun backupError(error: Exception, fallback: String): String =
        if (error is IllegalArgumentException && !error.message.isNullOrBlank() && error.message != "Failed requirement.") error.message!! else fallback
    override fun onCleared() {
        recordings.close()
        stopRoom()
        searchCancellation?.cancel()
        cleanupJob?.cancel()
        collectionJob?.cancel()
        folderJob?.cancel()
        engine.release(); writes.close()
        preparedBackup?.let { pending -> viewModelScope.launch(NonCancellable + Dispatchers.IO) { pending.close() } }
    }

    fun startRoom() {
        val binding = lanBinding(getApplication()) ?: run { message("Connect to a private Wi-Fi or Ethernet network first."); return }
        startRoomAt(binding.address, 8787, binding.network)
    }

    /** Loopback is reserved for instrumentation; production always uses the active LAN binding. */
    internal fun startTestRoom(port: Int = 18080) = startRoomAt("127.0.0.1", port, null)

    private fun startRoomAt(address: String, port: Int, network: Network?) {
        if (!foreground || !canEdit() || room != null || mutableState.value.room.starting) return
        val epoch = ++roomEpoch
        mutableState.update { it.copy(room = RoomUiState(starting = true)) }
        viewModelScope.launch {
            var candidate: RoomServer? = null
            try {
                candidate = RoomServer(getApplication(), address, port, UUID.randomUUID().toString(), { count ->
                        viewModelScope.launch { if (roomEpoch == epoch) mutableState.update { it.copy(room = it.room.copy(guests = count)) } }
                    }, { request -> store.searchSongs(request) }, { request -> acceptReservation(epoch, request) })
                withContext(Dispatchers.IO) { candidate.start(5000, true) }
                if (epoch != roomEpoch || !foreground) { withContext(Dispatchers.IO) { candidate.closeRoom() }; return@launch }
                room = candidate
                mutableState.update { it.copy(room = RoomUiState(active = true, url = candidate.url,
                    code = candidate.access.code, codeExpiresAt = candidate.access.codeExpiresAt)) }
                if (network != null) {
                    val manager = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
                    val callback = object : ConnectivityManager.NetworkCallback() {
                        private fun checkNetwork() { viewModelScope.launch {
                            val active = lanBinding(getApplication())
                            if (roomEpoch == epoch && (active?.network != network || active.address != address)) { stopRoom(); message("The network changed. Start a new Wi-Fi room.") }
                        } }
                        override fun onLost(lost: Network) { if (lost == network) checkNetwork() }
                        override fun onAvailable(available: Network) = checkNetwork()
                        override fun onLinkPropertiesChanged(changed: Network, properties: android.net.LinkProperties) = checkNetwork()
                        override fun onCapabilitiesChanged(changed: Network, capabilities: android.net.NetworkCapabilities) = checkNetwork()
                    }
                    networkCallback = callback
                    manager.registerDefaultNetworkCallback(callback)
                }
                roomJob = viewModelScope.launch {
                    var previous: Library? = null; var playing = false; var second = -1L
                    var stageRevision = -1L
                    while (isActive) {
                        val value = state.value
                        val song = value.currentSong
                        val clock = RoomPlaybackClock(value.sessionGeneration, value.sessionOperation, value.sessionPhase,
                            value.positionMs, value.durationMs, value.transportSampledAtMs,
                            if (song?.format == SongFormat.MIDI) song.midiTempoPercent else 100)
                        val revision = candidate.stage.publish(value.room.shareLyrics, song?.id, value.lyrics, song?.lyricOffsetMs ?: 0, clock)
                        if (previous !== value.library || playing != value.isPlaying || second != value.positionMs / 1000 || revision != stageRevision) {
                            previous = value.library; playing = value.isPlaying; second = value.positionMs / 1000
                            stageRevision = revision
                            candidate.publish(value.library, playing, value.positionMs, stageRevision)
                        }
                        delay(100)
                    }
                }
            } catch (_: Exception) {
                candidate?.let { server -> withContext(NonCancellable + Dispatchers.IO) { server.closeRoom() } }
                if (roomEpoch == epoch) { stopRoom(); message("The room couldn't start. Check Wi-Fi and try again; port $port may be in use.") }
            }
        }
    }

    fun rotateRoomCode() {
        val server = room ?: return
        server.access.rotateCode()
        mutableState.update { it.copy(room = it.room.copy(code = server.access.code, codeExpiresAt = server.access.codeExpiresAt)) }
    }

    fun shareRoomLyrics(enabled: Boolean) {
        if (room != null) mutableState.update { it.copy(room = it.room.copy(shareLyrics = enabled)) }
    }

    fun stopRoom() {
        ++roomEpoch
        roomJob?.cancel(); roomJob = null
        networkCallback?.let { callback -> runCatching { getApplication<Application>().getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback) } }
        networkCallback = null
        val server = room; room = null
        // Revoke access immediately; closing sockets may wait for a worker, so do it off the UI thread.
        server?.access?.close()
        if (server != null) viewModelScope.launch(NonCancellable + Dispatchers.IO) { server.closeRoom() }
        mutableState.update { it.copy(room = RoomUiState()) }
    }

    private suspend fun acceptReservation(epoch: Long, request: ReservationRequest): ReservationReceipt {
        val pending = withContext(Dispatchers.Main.immediate) {
            if (epoch != roomEpoch || !foreground || room == null) throw RoomFailure(503, "This room has closed. Check the host screen.")
            val now = System.currentTimeMillis()
            receipts.entries.removeAll { it.value.result.isCompleted && it.value.receipt.acceptedAtMs < now - RECEIPT_RETENTION_MS }
            receipts[request.requestId]?.let {
                if (it.receipt.request != request) throw RoomFailure(409, "This request ID was already used. Check the queue.")
                return@withContext it
            }
            if (!canEdit()) throw RoomFailure(503, "The host is saving or restoring a backup. Try again shortly.")
            val library = mutableState.value.library
            val song = library.songs.findSong(request.songId) ?: throw RoomFailure(404, "This song is no longer in the library.")
            if (song.folderTrack?.missing == true) throw RoomFailure(409, "This song's file is missing. Ask the host to rescan its folder.")
            if (library.queue.size >= ROOM_QUEUE_LIMIT || receipts.size >= MAX_RESERVATION_RECEIPTS) throw RoomFailure(429, "The queue or reservation log is full. Ask the host for help.")
            val receipt = ReservationReceipt(request, UUID.randomUUID().toString(), now)
            val accepted = PendingReceipt(receipt, CompletableDeferred())
            receipts[request.requestId] = accepted
            val updated = library.copy(queue = library.queue + QueueEntry(receipt.entryId, request.songId, request.singer))
            mutableState.update { it.copy(library = updated) }
            writes.trySend {
                try { val snapshot = withoutFailedReservations(updated); withContext(Dispatchers.IO) { store.saveReservation(snapshot, receipt) }; accepted.result.complete(receipt) }
                catch (_: Exception) {
                    failedReservationEntries.add(receipt.entryId)
                    receipts.remove(request.requestId)
                    changeLibrary { it.copy(queue = it.queue.filterNot { entry -> entry.id == receipt.entryId }) }
                    writes.trySend { failedReservationEntries.remove(receipt.entryId) }
                    accepted.result.completeExceptionally(RoomFailure(503, "The reservation couldn't be saved. Retry the same request."))
                }
            }
            accepted
        }
        return pending.result.await()
    }
}

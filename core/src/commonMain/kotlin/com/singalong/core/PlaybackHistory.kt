package com.singalong.core

enum class PlaybackOutcome { IN_PROGRESS, COMPLETED, SKIPPED, STOPPED, ERROR, INTERRUPTED }

data class PlaybackRecord(
    val id: String,
    val songId: String?,
    val title: String,
    val artist: String,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val positionMs: Long = 0,
    val outcome: PlaybackOutcome = PlaybackOutcome.IN_PROGRESS,
) {
    init {
        require(startedAtMs >= 0 && positionMs >= 0)
        require((outcome == PlaybackOutcome.IN_PROGRESS) == (finishedAtMs == null))
        require(finishedAtMs == null || finishedAtMs >= startedAtMs)
    }
}

/** A session starts on actual playback, survives pause/seek, and finishes at most once. */
class PlaybackHistoryTracker(private val newId: () -> String) {
    var active: PlaybackRecord? = null
        private set

    fun playing(song: Song, nowMs: Long): PlaybackRecord? {
        if (active != null) return null
        return PlaybackRecord(newId(), song.id, song.title, song.artist, nowMs.coerceAtLeast(0)).also { active = it }
    }

    fun finish(outcome: PlaybackOutcome, nowMs: Long, positionMs: Long): PlaybackRecord? {
        require(outcome != PlaybackOutcome.IN_PROGRESS)
        val record = active ?: return null
        active = null
        return record.copy(outcome = outcome, finishedAtMs = nowMs.coerceAtLeast(record.startedAtMs),
            positionMs = positionMs.coerceAtLeast(0))
    }

    fun checkpoint(positionMs: Long): PlaybackRecord? {
        val record = active ?: return null
        return record.copy(positionMs = positionMs.coerceAtLeast(0)).also { active = it }
    }

    fun reset() { active = null }
}

fun List<PlaybackRecord>.interruptUnfinished(nowMs: Long) = map { record ->
    if (record.outcome == PlaybackOutcome.IN_PROGRESS) record.copy(outcome = PlaybackOutcome.INTERRUPTED,
        finishedAtMs = nowMs.coerceAtLeast(record.startedAtMs)) else record
}

const val MAX_HISTORY_RECORDS = 1000

fun Library.validate() {
    val catalog = SongCatalog.of(songs)
    fun hasSong(id: String) = catalog.containsId(id)
    require(queue.map { it.id }.toSet().size == queue.size) { "Duplicate reservation IDs in queue." }
    require(queue.all { hasSong(it.songId) }) { "A queue entry refers to a missing song." }
    require(currentSongId == null || hasSong(currentSongId)) { "Selected song is missing." }
    require(currentSinger == singerName(currentSinger) && (currentSongId != null || currentSinger.isEmpty())) { "Invalid current singer." }
    require(soundFont.presets > 0) { "The selected soundfont has no presets." }
    require(history.size <= MAX_HISTORY_RECORDS) { "History exceeds $MAX_HISTORY_RECORDS entries." }
    require(history.map { it.id }.toSet().size == history.size) { "Duplicate history session IDs." }
    require(history.all { it.songId == null || hasSong(it.songId) }) { "History refers to a missing song." }
    require(playlists.size <= PLAYLIST_LIMIT && playlists.map { it.id }.toSet().size == playlists.size &&
        playlists.all { playlist -> playlist.items.all { hasSong(it.songId) } }) { "Invalid library playlists." }
    val folderIds = folders.mapTo(HashSet()) { it.id }
    require(folderIds.size == folders.size && folders.map { it.treeUri }.toSet().size == folders.size &&
        folderIds.containsAll(catalog.folderIds)) { "Invalid library folders." }
}

package com.singalong.core

const val SONG_CODE_DIGITS = 8
const val PLAYLIST_LIMIT = 100
const val PLAYLIST_NAME_LIMIT = 60

fun songCode(input: String): String? {
    val digits = input.trim()
    if (digits.length !in 1..SONG_CODE_DIGITS || digits.any { it !in '0'..'9' }) return null
    val number = digits.toInt()
    return if (number > 0) number.toString().padStart(5, '0') else null
}

data class PlaylistItem(val id: String, val songId: String)

data class Playlist(val id: String, val name: String, val items: List<PlaylistItem> = emptyList()) {
    init {
        require(id.isNotBlank() && name == name.trim() && name.length in 1..PLAYLIST_NAME_LIMIT && name.none(Char::isISOControl)) {
            "Use a playlist name of up to $PLAYLIST_NAME_LIMIT characters on one line."
        }
        require(items.size <= ROOM_QUEUE_LIMIT && items.map { it.id }.toSet().size == items.size &&
            items.all { it.id.isNotBlank() } && items.map { it.songId }.toSet().size == items.size) { "Invalid playlist entries." }
    }
}

data class SongFolder(val id: String, val name: String, val treeUri: String) {
    init { require(id.isNotBlank() && name.isNotBlank() && treeUri.startsWith("content://")) }
}

data class FolderTrack(val folderId: String, val path: String, val sha256: String, val missing: Boolean = false) {
    init { require(folderId.isNotBlank() && path.isNotBlank() && sha256.length == 64 && sha256.all { it in '0'..'9' || it in 'a'..'f' }) }
}

/** Assign numbers only to songs that need one. Once saved, a number follows its song ID. */
fun List<Song>.withSongCodes(): SongCatalog {
    val catalog = SongCatalog.of(this)
    if (catalog.allNumbered) return catalog
    val used = catalog.mapNotNullTo(HashSet()) { it.code }
    var next = 1
    return SongCatalog.of(catalog.map { song ->
        if (song.code != null) song else {
            var code: String
            do { code = requireNotNull(songCode((next++).toString())) } while (!used.add(code))
            song.copy(code = code)
        }
    })
}

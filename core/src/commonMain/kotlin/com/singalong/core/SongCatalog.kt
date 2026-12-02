package com.singalong.core

/** Immutable catalog shared by state-only snapshots, with a reusable ID index. */
class SongCatalog private constructor(source: List<Song>) : AbstractList<Song>() {
    private val entries = source.map { song ->
        val lyrics = song.embeddedLyrics
        if (lyrics.lines is FrozenList || lyrics.lines === emptyList<LyricLine>()) song
        else song.copy(embeddedLyrics = lyrics.copy(lines = FrozenList(lyrics.lines.map { line ->
            line.copy(spans = FrozenList(line.spans))
        })))
    }
    private val index = entries.associateBy { it.id }.also {
        require(it.size == entries.size) { "Duplicate song IDs in library." }
    }
    private val codes = buildMap<String, Song> {
        this@SongCatalog.entries.forEach { song -> song.code?.let { code ->
            require(put(code, song) == null) { "That song number is already in use." }
        } }
    }
    val allNumbered get() = codes.size == entries.size
    internal val folderIds = entries.mapNotNullTo(HashSet()) { it.folderTrack?.folderId }
    override val size get() = entries.size
    override fun get(index: Int) = entries[index]
    fun findById(id: String?) = index[id]
    fun containsId(id: String) = index.containsKey(id)
    fun findByCode(code: String) = codes[code]

    companion object {
        fun of(songs: List<Song>): SongCatalog = songs as? SongCatalog ?: SongCatalog(songs)
    }
}

/** No mutable collection or iterator is exposed, including nested lyric collections. */
private class FrozenList<T>(source: List<T>) : AbstractList<T>() {
    private val entries = source.toList()
    override val size get() = entries.size
    override fun get(index: Int) = entries[index]
}

fun List<Song>.findSong(id: String?): Song? =
    if (this is SongCatalog) findById(id) else firstOrNull { it.id == id }

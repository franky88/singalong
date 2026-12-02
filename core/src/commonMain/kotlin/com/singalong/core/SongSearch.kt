package com.singalong.core

const val SEARCH_PAGE_SIZE = 50
const val MAX_SEARCH_TEXT = 128

/** Metadata only: searching never loads media, LRC text or embedded lyric collections. */
data class SongSearchItem(
    val id: String,
    val title: String,
    val artist: String,
    val format: SongFormat,
    val favorite: Boolean,
    val demo: Boolean,
    val hasLrc: Boolean,
    val hasLyrics: Boolean,
    val code: String? = null,
    val missing: Boolean = false,
)

data class SongSearchRequest(
    val query: String = "",
    val favoritesOnly: Boolean = false,
    val offset: Int = 0,
    val revision: Long? = null,
) {
    init {
        require(query.length <= MAX_SEARCH_TEXT) { "Search text must be at most $MAX_SEARCH_TEXT characters." }
        require(offset in 0..1_000_000) { "Search offset is out of range." }
        require(revision == null || revision >= 0) { "Search revision is out of range." }
        require(offset == 0 || revision != null) { "Load the first search page before requesting more." }
    }
    val words: List<String> get() = query.trim().lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)
}

data class SongSearchPage(val items: List<SongSearchItem>, val nextOffset: Int?, val revision: Long)

/** A caller must start at page one after the catalog changes. */
class CatalogChangedException : IllegalStateException("The library changed. Refresh the search results.")

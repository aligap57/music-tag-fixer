package ir.musictag.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.SavedStateHandle

/**
 * Everything the main screen needs to look the same after rotation, a language/theme switch or process death:
 * search query, filter, selection (MediaStore ids, independent of the filter), scroll position and the open
 * dialog / song view. Kept in the ViewModel (survives configuration changes) and mirrored into [handle]
 * (SavedStateHandle, survives process death). The visible list is always derived from the saved query.
 */
class BrowseState(private val handle: SavedStateHandle) {
    val query = mutableStateOf(handle.get<String>(K_QUERY) ?: "")
    /** "all", "missing", "fixed" or "probable" (Trace scan: probably fixed by an older version, unconfirmed). */
    val filter = mutableStateOf(handle.get<String>(K_FILTER) ?: FILTER_ALL)
    val selected = mutableStateMapOf<Long, Boolean>().apply { handle.get<LongArray>(K_SELECTED)?.forEach { put(it, true) } }
    val detailId = mutableStateOf(handle.get<Long>(K_DETAIL))
    val settingsOpen = mutableStateOf(handle.get<Boolean>(K_SETTINGS) ?: false)
    /** Open playlist in the "Playlists" view (its key = file path); null = the list of playlists. */
    val playlistKey = mutableStateOf(handle.get<String>(K_PLAYLIST))
    /** Trace scan results dialog. */
    val traceOpen = mutableStateOf(handle.get<Boolean>(K_TRACE) ?: false)
    /** Song whose "Edit lyrics" editor is open. */
    val lyricsId = mutableStateOf(handle.get<Long>(K_LYRICS))
    fun openLyrics(id: Long?) { lyricsId.value = id; handle[K_LYRICS] = id }
    /** Song whose "Edit tags" editor is open. */
    val tagsId = mutableStateOf(handle.get<Long>(K_TAGS))
    fun openTags(id: Long?) { tagsId.value = id; handle[K_TAGS] = id }
    /** Player screen (playlists + mini player) instead of the tag list. */
    val playerMode = mutableStateOf(handle.get<Boolean>(K_PLAYER) ?: false)
    val playerModeSaved: Boolean get() = handle.contains(K_PLAYER)
    fun setPlayerMode(v: Boolean) { playerMode.value = v; handle[K_PLAYER] = v }
    /** Playlist open in the Player screen (key = file path); null = list of playlists. */
    val playerPlaylistKey = mutableStateOf(handle.get<String>(K_PLAYER_PLAYLIST))
    fun openPlayerPlaylist(key: String?) { playerPlaylistKey.value = key; handle[K_PLAYER_PLAYLIST] = key }
    var scrollIndex: Int = handle.get<Int>(K_SCROLL_I) ?: 0; private set
    var scrollOffset: Int = handle.get<Int>(K_SCROLL_O) ?: 0; private set

    fun setQuery(q: String) { query.value = q; handle[K_QUERY] = q }
    fun setFilter(v: String) { filter.value = v; handle[K_FILTER] = v }
    fun openDetail(id: Long?) { detailId.value = id; handle[K_DETAIL] = id }
    fun setSettingsOpen(v: Boolean) { settingsOpen.value = v; handle[K_SETTINGS] = v }
    fun openPlaylist(key: String?) { playlistKey.value = key; handle[K_PLAYLIST] = key }
    fun setTraceOpen(v: Boolean) { traceOpen.value = v; handle[K_TRACE] = v }
    fun saveScroll(index: Int, offset: Int) { scrollIndex = index; scrollOffset = offset; handle[K_SCROLL_I] = index; handle[K_SCROLL_O] = offset }

    fun isSelected(id: Long) = selected[id] == true
    fun toggle(id: Long) { if (isSelected(id)) selected.remove(id) else selected[id] = true; persistSelection() }
    fun select(ids: Collection<Long>) { ids.forEach { selected[it] = true }; persistSelection() }
    fun deselect(ids: Collection<Long>) { ids.forEach { selected.remove(it) }; persistSelection() }
    fun clearSelection() { selected.clear(); persistSelection() }
    /** Drops ids that are no longer on the device (after a reload). */
    fun retainSelection(existing: Set<Long>) { selected.keys.filter { it !in existing }.forEach { selected.remove(it) }; persistSelection() }
    private fun persistSelection() { handle[K_SELECTED] = selected.keys.toLongArray() }

    /** Search + filter, from the saved state. */
    fun matches(displayName: String, title: String?, artist: String?, missingInfo: Boolean, fixed: Boolean = false, probable: Boolean = false,
                review: Boolean = false, mix: Boolean = false, rejected: Boolean = false, checkIt: Boolean = false): Boolean {
        val q = query.value.trim()
        val f = when (filter.value) {
            FILTER_MISSING -> missingInfo; FILTER_FIXED -> fixed; FILTER_PROBABLE -> probable && !fixed
            FILTER_REVIEW -> review; FILTER_MIX -> mix; FILTER_REJECTED -> rejected; FILTER_CHECK_IT -> checkIt; else -> true
        }
        return f && (q.isEmpty() ||
            listOfNotNull(displayName, title, artist).any { it.contains(q, ignoreCase = true) })
    }

    fun visible(songs: List<Song>, isProbable: (Long) -> Boolean = { false }, isFixed: (Long) -> Boolean = { false },
                isReview: (Long) -> Boolean = { false }, isMix: (Long) -> Boolean = { false },
                isRejected: (Long) -> Boolean = { false }, isCheckIt: (Long) -> Boolean = { false }) =
        songs.filter { matches(it.displayName, it.title, it.artist, it.missingInfo, isFixed(it.id), isProbable(it.id), isReview(it.id), isMix(it.id), isRejected(it.id), isCheckIt(it.id)) }

    /**
     * Probably-fixed songs (Trace scan) are NOT skipped here: only a confirmed marker makes a song "fixed".
     * "Select all" / "Fix all" leave already fixed songs out, except in the "Already fixed" view (explicit choice).
     * Songs the user rejected in "Needs review", and "Check it" songs, are left out of bulk select / Fix all
     * (manual tap still works). Exception: in the Check it tab, Select all / Fix all are explicit actions. */
    fun <T> bulkTargets(visible: List<T>, id: (T) -> Long, isFixed: (Long) -> Boolean, forSelectAll: Boolean,
                        isRejected: (Long) -> Boolean = { false }, isCheckIt: (Long) -> Boolean = { false }): List<T> {
        val base = if (forSelectAll && filter.value == FILTER_FIXED) visible else visible.filter { !isFixed(id(it)) }
        val allowCheckIt = filter.value == FILTER_CHECK_IT
        return base.filter { !isRejected(id(it)) && (allowCheckIt || !isCheckIt(id(it))) }
    }
    /** Selected songs, whatever the current filter shows. */
    fun selectedSongs(songs: List<Song>) = songs.filter { isSelected(it.id) }

    companion object {
        const val K_QUERY = "browse.query"
        const val K_FILTER = "browse.filter"
        const val FILTER_ALL = "all"
        const val FILTER_MISSING = "missing"
        const val FILTER_FIXED = "fixed"
        const val FILTER_PROBABLE = "probable"
        /** Held back by the sanity check: proposal waiting for Accept / Reject. */
        const val FILTER_REVIEW = "review"
        /** Long files with no Shazam match in 2 samples: probably a podcast / DJ mix. */
        const val FILTER_MIX = "mix"
        /** Songs the user rejected in "Needs review". */
        const val FILTER_REJECTED = "rejected"
        /** Files longer than 15 minutes skipped because full scan was off. */
        const val FILTER_CHECK_IT = "check_it"
        /** Songs of one playlist (search applies, no other filter). */
        const val FILTER_PLAYLISTS = "playlists"
        /** Current song + everything waiting (rest of the batch, then the queue). */
        const val FILTER_QUEUE = "queue"
        /** Songs with no synced lyrics on LRCLIB in the last bulk convert. */
        const val FILTER_LRC_NOT_FOUND = "lrc_not_found"
        const val K_PLAYER = "browse.player"
        const val K_PLAYER_PLAYLIST = "browse.playerPlaylist"
        const val K_PLAYLIST = "browse.playlist"
        const val K_TRACE = "browse.trace"
        const val K_LYRICS = "browse.lyrics"
        const val K_TAGS = "browse.tags"
        const val K_SELECTED = "browse.selected"
        const val K_DETAIL = "browse.detail"
        const val K_SETTINGS = "browse.settings"
        const val K_SCROLL_I = "browse.scrollIndex"
        const val K_SCROLL_O = "browse.scrollOffset"
    }
}

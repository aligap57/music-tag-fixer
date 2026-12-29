package ir.musictag.app

import androidx.media3.common.MediaItem
import androidx.media3.common.Player

/**
 * 1.53: swap the media item of one queue entry without touching the rest of the queue. Writing tags / lyrics /
 * translations / the lyrics offset used to call setMediaItem(), which replaced the whole playlist with a single song,
 * so next / previous stopped working. Shuffle and repeat are player properties and are left unchanged.
 */
object QueueSwap {
    /** Replaces the current item with [item] and seeks back to [positionMs]. Returns the index that was replaced. */
    fun replaceCurrent(player: Player, item: MediaItem, positionMs: Long): Int {
        // Read the live player state so a toggle made while a file is being written is kept.
        val shuffle = player.shuffleModeEnabled
        val repeat = player.repeatMode
        val result = replaceCurrentItem(player, item, positionMs)
        if (player.shuffleModeEnabled != shuffle) player.shuffleModeEnabled = shuffle
        if (player.repeatMode != repeat) player.repeatMode = repeat
        return result
    }

    private fun replaceCurrentItem(player: Player, item: MediaItem, positionMs: Long): Int {
        val idx = player.currentMediaItemIndex
        if (idx < 0 || idx >= player.mediaItemCount) {
            player.setMediaItem(item, positionMs)
            player.prepare()
            return 0
        }
        player.replaceMediaItem(idx, item)
        player.seekTo(idx, positionMs.coerceAtLeast(0L))
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        return idx
    }

    /**
     * 1.55: a queued song was renamed. Other entries get the new item. The current entry is replaced only when its
     * URI changed, so a MediaStore rename (which keeps the content URI) does not interrupt playback.
     */
    fun renamed(player: Player, id: Long, updated: MediaItem, keepCurrentSnapshot: Boolean = false) {
        val shuffle = player.shuffleModeEnabled
        val repeat = player.repeatMode
        val current = player.currentMediaItemIndex
        for (i in 0 until player.mediaItemCount) {
            val old = player.getMediaItemAt(i)
            if (old.mediaId != id.toString()) continue
            if (i == current) {
                if (keepCurrentSnapshot) continue
                if (old.localConfiguration?.uri == updated.localConfiguration?.uri) continue
                val pos = player.currentPosition
                player.replaceMediaItem(i, updated)
                player.seekTo(i, pos.coerceAtLeast(0L))
            } else {
                player.replaceMediaItem(i, updated)
            }
        }
        if (player.shuffleModeEnabled != shuffle) player.shuffleModeEnabled = shuffle
        if (player.repeatMode != repeat) player.repeatMode = repeat
    }

    /** Puts [item] back at [index] if that index still holds the same media id (not the current item). */
    fun restoreAt(player: Player, index: Int, item: MediaItem) {
        val shuffle = player.shuffleModeEnabled
        val repeat = player.repeatMode
        restoreItemAt(player, index, item)
        if (player.shuffleModeEnabled != shuffle) player.shuffleModeEnabled = shuffle
        if (player.repeatMode != repeat) player.repeatMode = repeat
    }

    private fun restoreItemAt(player: Player, index: Int, item: MediaItem) {
        if (index < 0 || index >= player.mediaItemCount) return
        if (index == player.currentMediaItemIndex) return
        if (player.getMediaItemAt(index).mediaId != item.mediaId) return
        runCatching { player.replaceMediaItem(index, item) }
    }
}

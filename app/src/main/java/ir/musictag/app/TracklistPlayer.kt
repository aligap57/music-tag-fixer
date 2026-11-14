package ir.musictag.app

import android.content.Context
import android.media.MediaPlayer
import androidx.compose.runtime.mutableStateOf

/** Full-scan preview player. Owned by the ViewModel so playback continues across rotation; released in onCleared. */
class TracklistPlayer {
    private var mp: MediaPlayer? = null
    val songId = mutableStateOf<Long?>(null)
    val playingIndex = mutableStateOf(-1)

    fun playFrom(context: Context, song: Song, index: Int, sec: Double) {
        try {
            if (songId.value != song.id) { release(); }
            val p = mp ?: MediaPlayer().apply {
                setDataSource(context.applicationContext, song.uri); prepare()
                setOnCompletionListener { playingIndex.value = -1 }
            }.also { mp = it; songId.value = song.id }
            p.seekTo((sec * 1000).toInt()); p.start(); playingIndex.value = index
        } catch (_: Exception) { release() }
    }

    fun pause() { runCatching { mp?.pause() }; playingIndex.value = -1 }

    fun release() { runCatching { mp?.release() }; mp = null; songId.value = null; playingIndex.value = -1 }
}

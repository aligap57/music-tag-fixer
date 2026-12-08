package ir.musictag.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/** What the home-screen widget shows; written by [PlaybackService] from the player, read by [MusicWidget]. */
object WidgetState {
    private const val PREFS = "widget"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastKey: String? = null

    data class State(val title: String, val artist: String, val playing: Boolean, val hasMedia: Boolean, val cover: Bitmap?)

    fun coverFile(ctx: Context) = File(ctx.filesDir, "widget-cover.jpg")

    fun publish(ctx: Context, player: Player) {
        val meta = player.mediaMetadata
        val title = meta.title?.toString().orEmpty()
        val artist = meta.artist?.toString().orEmpty()
        val playing = player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        val has = player.mediaItemCount > 0
        val art = meta.artworkData
        val key = "$title|$artist|$playing|$has|${art?.size ?: 0}|${art?.contentHashCode() ?: 0}"
        if (key == lastKey) return
        lastKey = key
        val app = ctx.applicationContext
        scope.launch {
            runCatching {
                val f = coverFile(app)
                if (art != null && art.isNotEmpty()) {
                    val bmp = AndroidCoverNormalizer.thumbnail(art, 256)
                    if (bmp != null) f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) } else f.delete()
                } else f.delete()
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("title", title).putString("artist", artist)
                    .putBoolean("playing", playing).putBoolean("has", has).commit()
                MusicWidget().updateAll(app)
            }
        }
    }

    /** 1.51: redraw the widget after the accent colour changed. */
    fun refreshAccent(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch { runCatching { MusicWidget().updateAll(app) } }
    }

    fun clear(ctx: Context) {
        lastKey = null
        val app = ctx.applicationContext
        scope.launch {
            runCatching {
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("playing", false).commit()
                MusicWidget().updateAll(app)
            }
        }
    }

    fun read(ctx: Context): State {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val f = coverFile(ctx)
        val bmp = if (f.exists()) runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() else null
        return State(p.getString("title", "").orEmpty(), p.getString("artist", "").orEmpty(), p.getBoolean("playing", false),
            p.getBoolean("has", false), bmp)
    }
}

class MusicWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { WidgetContent(context, WidgetState.read(context)) }
    }

    @Composable
    private fun WidgetContent(ctx: Context, st: WidgetState.State) {
        val white = ColorProvider(Color.White)
        val grey = ColorProvider(Color(0xFFB8B6C2))
        val savedAccent = runCatching { Settings(ctx).accent }.getOrDefault(AccentColor.VIOLET)
        val (accentC, onAccentC) = AccentColor.widgetAccent(ctx, savedAccent)
        val accentCoverBg = AccentColor.roles(accentC, dark = true).primaryContainer
        val open = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(Playback.EXTRA_OPEN_NOW_PLAYING, st.hasMedia)
        }
        Row(
            GlanceModifier.fillMaxSize().background(Color(0xFF0E0E10)).cornerRadius(24.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(GlanceModifier.size(52.dp).cornerRadius(12.dp).background(Color(accentCoverBg)).clickable(actionStartActivity(open)),
                contentAlignment = Alignment.Center) {
                if (st.cover != null) Image(ImageProvider(st.cover), ctx.getString(R.string.widget_name), GlanceModifier.fillMaxSize(),
                    contentScale = ContentScale.Crop)
                else Image(ImageProvider(R.drawable.ic_w_music), null, GlanceModifier.size(26.dp), colorFilter = ColorFilter.tint(ColorProvider(Color(accentC))))
            }
            Spacer(GlanceModifier.width(10.dp))
            Column(GlanceModifier.defaultWeight().clickable(actionStartActivity(open))) {
                Text(st.title.ifBlank { ctx.getString(R.string.widget_nothing) }, maxLines = 1,
                    style = TextStyle(color = white, fontSize = 14.sp, fontWeight = FontWeight.Bold))
                if (st.artist.isNotBlank()) Text(st.artist, maxLines = 1, style = TextStyle(color = grey, fontSize = 12.sp))
            }
            WidgetButton(R.drawable.ic_w_prev, ctx.getString(R.string.player_prev), "prev", 36, accent = accentC)
            WidgetButton(if (st.playing) R.drawable.ic_w_pause else R.drawable.ic_w_play,
                ctx.getString(if (st.playing) R.string.player_pause else R.string.player_play), "toggle", 44, filled = true,
                accent = accentC, onAccent = onAccentC)
            WidgetButton(R.drawable.ic_w_next, ctx.getString(R.string.player_next), "next", 36, accent = accentC)
        }
    }

    @Composable
    private fun WidgetButton(icon: Int, label: String, cmd: String, size: Int, filled: Boolean = false,
                             accent: Int = 0xFFB9A8FF.toInt(), onAccent: Int = 0xFF1C1145.toInt()) {
        Box(GlanceModifier.size(size.dp).cornerRadius((size / 2).dp)
            .background(if (filled) Color(accent) else Color.Transparent)
            .clickable(actionRunCallback<WidgetAction>(actionParametersOf(WidgetAction.CMD to cmd))),
            contentAlignment = Alignment.Center) {
            Image(ImageProvider(icon), label, GlanceModifier.size(if (filled) 26.dp else 24.dp),
                colorFilter = ColorFilter.tint(ColorProvider(if (filled) Color(onAccent) else Color.White)))
        }
    }
}

/** Widget buttons: a short-lived MediaController on the app's session (same as the notification / lock screen). */
class WidgetAction : ActionCallback {
    companion object { val CMD = ActionParameters.Key<String>("cmd") }

    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val cmd = parameters[CMD] ?: return
        withContext(Dispatchers.Main) {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val future = MediaController.Builder(context, token).buildAsync()
            val c = suspendCancellableCoroutine<MediaController?> { cont ->
                future.addListener({ cont.resume(runCatching { future.get() }.getOrNull()) }, ContextCompat.getMainExecutor(context))
            } ?: return@withContext
            try {
                if (c.mediaItemCount == 0) {
                    // Nothing loaded (process was killed): open the app.
                    context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else when (cmd) {
                    "prev" -> c.seekToPrevious()
                    "next" -> c.seekToNextMediaItem()
                    else -> if (c.isPlaying) c.pause() else { if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() }
                }
                delay(400)
                WidgetState.publish(context, c)
            } finally { c.release() }
        }
    }
}

class MusicWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MusicWidget()
}

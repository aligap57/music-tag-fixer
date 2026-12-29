package ir.musictag.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player

/** Shuffle and repeat operate directly on the ExoPlayer / MediaController. */
object PlaybackModes {
    fun nextRepeat(mode: Int): Int = when (mode) {
        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
        else -> Player.REPEAT_MODE_OFF
    }

    fun cycleRepeat(player: Player): Int {
        val next = nextRepeat(player.repeatMode)
        player.repeatMode = next
        return next
    }

    fun toggleShuffle(player: Player): Boolean {
        val next = !player.shuffleModeEnabled
        player.shuffleModeEnabled = next
        return next
    }
}

/** 1.54: Now Playing shuffle toggle, styled with the app's accent. */
@Composable
internal fun ShuffleButton(enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (enabled) R.string.player_shuffle_on else R.string.player_shuffle_off)
    PlaybackModeButton(PlayerIcons.Shuffle, enabled, label, onClick)
}

/** 1.54: Off -> All -> One -> Off. */
@Composable
internal fun RepeatButton(mode: Int, onClick: () -> Unit) {
    val one = mode == Player.REPEAT_MODE_ONE
    val all = mode == Player.REPEAT_MODE_ALL
    val label = stringResource(
        when {
            one -> R.string.player_repeat_one
            all -> R.string.player_repeat_all
            else -> R.string.player_repeat_off
        },
    )
    PlaybackModeButton(if (one) PlayerIcons.RepeatOne else PlayerIcons.Repeat, one || all, label, onClick)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackModeButton(icon: ImageVector, active: Boolean, label: String, onClick: () -> Unit) {
    val tones = AccentColor.LocalAccentTones.current
    val primary = MaterialTheme.colorScheme.primary.toArgb()
    // Now Playing always has a dark background, including when the rest of the app uses the light theme.
    val darkTones = remember(tones, primary) { if (tones.deep) tones else AccentColor.deepTones(primary) }
    val accent = if (tones.deep) MaterialTheme.colorScheme.primary else Color(darkTones.accentText)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(48.dp).semantics { selected = active }) {
            Box(
                Modifier
                    .size(38.dp)
                    .then(
                        if (active) Modifier.background(Color(darkTones.chipFill), CircleShape).metallicBorder(CircleShape)
                        else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (active) accent else Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

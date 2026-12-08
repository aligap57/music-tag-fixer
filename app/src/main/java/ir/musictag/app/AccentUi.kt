package ir.musictag.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SelectableChipElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Neutral metallic silver, light at the top-left fading darker to the bottom-right (brushed metal). Same for every accent. */
val MetallicSilverBrush: Brush = Brush.linearGradient(
    0.00f to Color(0xFFE6E9ED),
    0.30f to Color(0xFF9AA1AA),
    0.62f to Color(0xFF5E646C),
    0.82f to Color(0xFFC9CED4),
    1.00f to Color(0xFF7C828A),
    start = Offset.Zero,
    end = Offset.Infinite,
)

/** 1.51: silver metallic outline for cards, boxes, search field, dialogs and outlined buttons (dark themes only look). */
fun Modifier.metallicBorder(shape: Shape, width: Dp = 1.25.dp): Modifier = this.border(BorderStroke(width, MetallicSilverBrush), shape)

/** Silver border only on dark / AMOLED (light theme keeps its normal outlines). */
@Composable
fun Modifier.darkMetallicBorder(shape: Shape, width: Dp = 1.25.dp): Modifier =
    if (AccentColor.LocalAccentTones.current.deep) metallicBorder(shape, width) else this

/**
 * Filled button in the deep accent style (dark themes): vertical accent gradient (tone ~41 -> ~20 -> ~17), white text and a
 * thin silver border. Light theme: the normal Material 3 filled button.
 */
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val tones = AccentColor.LocalAccentTones.current
    if (!tones.deep || colors != null) {
        androidx.compose.material3.Button(onClick, modifier, enabled, shape, colors ?: ButtonDefaults.buttonColors(), elevation, border,
            contentPadding, interactionSource, content)
        return
    }
    val fill = Brush.verticalGradient(
        0.0f to Color(tones.gradTop), 0.5f to Color(tones.gradMid), 1.0f to Color(tones.gradBottom),
    )
    val disabledFill = Brush.verticalGradient(listOf(Color(0xFF1A1A1C), Color(0xFF141416)))
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.background(if (enabled) fill else disabledFill, shape).metallicBorder(shape),
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent, contentColor = Color.White,
            disabledContainerColor = Color.Transparent, disabledContentColor = Color(0xFF8A8A8E),
        ),
        elevation = null,
        border = null,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = content,
    )
}

/** Secondary / outlined buttons in dark themes: near-black fill (#131313) with the silver metallic border and white text. */
@Composable
private fun SecondaryDarkButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?,
    content: @Composable RowScope.() -> Unit,
) {
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.metallicBorder(shape),
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF131313), contentColor = Color.White,
            disabledContainerColor = Color(0xFF0C0C0C), disabledContentColor = Color(0xFF7A7A7E),
        ),
        elevation = null,
        border = null,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.filledTonalShape,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    if (!AccentColor.LocalAccentTones.current.deep || colors != null) {
        androidx.compose.material3.FilledTonalButton(onClick, modifier, enabled, shape, colors ?: ButtonDefaults.filledTonalButtonColors(),
            elevation, border, contentPadding, interactionSource, content)
        return
    }
    SecondaryDarkButton(onClick, modifier, enabled, shape, contentPadding, interactionSource, content)
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = null,
    border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    if (!AccentColor.LocalAccentTones.current.deep || colors != null) {
        androidx.compose.material3.OutlinedButton(onClick, modifier, enabled, shape, colors ?: ButtonDefaults.outlinedButtonColors(),
            elevation, border, contentPadding, interactionSource, content)
        return
    }
    SecondaryDarkButton(onClick, modifier, enabled, shape, contentPadding, interactionSource, content)
}

/**
 * 1.51 filter chip in the deep "v2connect" look (dark themes): selected = deep accent fill (tone ~20) with a bright accent
 * stroke and accent text; unselected = near-black with the silver metallic border. Light theme: normal Material 3 chip.
 */
@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    shape: Shape = FilterChipDefaults.shape,
    colors: SelectableChipColors? = null,
    elevation: SelectableChipElevation? = FilterChipDefaults.filterChipElevation(),
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val tones = AccentColor.LocalAccentTones.current
    if (!tones.deep || colors != null || border != null) {
        androidx.compose.material3.FilterChip(selected, onClick, label, modifier, enabled, leadingIcon, trailingIcon, shape,
            colors ?: FilterChipDefaults.filterChipColors(), elevation, border ?: if (tones.deep) BorderStroke(1.25.dp, MetallicSilverBrush)
            else FilterChipDefaults.filterChipBorder(enabled, selected), interactionSource)
        return
    }
    val accent = Color(tones.accentText)
    androidx.compose.material3.FilterChip(
        selected = selected, onClick = onClick, label = label, modifier = modifier, enabled = enabled,
        leadingIcon = leadingIcon, trailingIcon = trailingIcon, shape = shape,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color(0xFF0E0E0E), labelColor = Color.White, iconColor = Color.White,
            selectedContainerColor = Color(tones.chipFill), selectedLabelColor = accent, selectedLeadingIconColor = accent,
            selectedTrailingIconColor = accent,
        ),
        elevation = elevation,
        border = if (selected) BorderStroke(1.25.dp, accent.copy(alpha = 0.9f)) else BorderStroke(1.25.dp, MetallicSilverBrush),
        interactionSource = interactionSource,
    )
}

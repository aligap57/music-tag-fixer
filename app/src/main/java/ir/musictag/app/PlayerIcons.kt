package ir.musictag.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Pause / skip / shuffle / repeat are not in material-icons-core, which is all this app ships. */
object PlayerIcons {
    val Pause: ImageVector by lazy {
        icon("Pause") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 5f)
                horizontalLineToRelative(4f)
                verticalLineToRelative(14f)
                horizontalLineTo(6f)
                close()
                moveTo(14f, 5f)
                horizontalLineToRelative(4f)
                verticalLineToRelative(14f)
                horizontalLineTo(14f)
                close()
            }
        }
    }

    val SkipNext: ImageVector by lazy {
        icon("SkipNext") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 18f)
                lineTo(14.5f, 12f)
                lineTo(6f, 6f)
                verticalLineToRelative(12f)
                close()
                moveTo(16f, 6f)
                verticalLineToRelative(12f)
                horizontalLineToRelative(2f)
                verticalLineTo(6f)
                horizontalLineTo(16f)
                close()
            }
        }
    }

    val SkipPrevious: ImageVector by lazy {
        icon("SkipPrevious") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 6f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(12f)
                horizontalLineTo(6f)
                close()
                moveTo(9.5f, 12f)
                lineTo(18f, 18f)
                verticalLineTo(6f)
                close()
            }
        }
    }

    val Shuffle: ImageVector by lazy {
        icon("Shuffle") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(10.59f, 9.17f)
                lineTo(5.12f, 3.7f)
                lineTo(3.71f, 5.11f)
                lineToRelative(5.46f, 5.46f)
                close()
                moveTo(14.5f, 3.69f)
                lineToRelative(2.19f, 2.19f)
                lineToRelative(-9.97f, 9.97f)
                lineToRelative(1.41f, 1.41f)
                lineToRelative(9.97f, -9.97f)
                lineToRelative(2.2f, 2.2f)
                verticalLineTo(3.69f)
                close()
                moveTo(14.83f, 13.18f)
                lineToRelative(-1.41f, 1.41f)
                lineToRelative(3.13f, 3.13f)
                horizontalLineTo(14.5f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(5.8f)
                lineToRelative(-2.2f, -2.2f)
                lineToRelative(3.13f, -3.13f)
                lineToRelative(-1.41f, -1.41f)
                lineToRelative(-3.13f, 3.13f)
                close()
            }
        }
    }

    val Repeat: ImageVector by lazy {
        icon("Repeat") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 7f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(3f)
                lineToRelative(4f, -4f)
                lineToRelative(-4f, -4f)
                verticalLineToRelative(3f)
                horizontalLineTo(5f)
                verticalLineToRelative(6f)
                horizontalLineToRelative(2f)
                close()
                moveTo(17f, 17f)
                horizontalLineTo(7f)
                verticalLineToRelative(-3f)
                lineToRelative(-4f, 4f)
                lineToRelative(4f, 4f)
                verticalLineToRelative(-3f)
                horizontalLineToRelative(12f)
                verticalLineToRelative(-6f)
                horizontalLineToRelative(-2f)
                close()
            }
        }
    }

    val RepeatOne: ImageVector by lazy {
        icon("RepeatOne") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 7f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(3f)
                lineToRelative(4f, -4f)
                lineToRelative(-4f, -4f)
                verticalLineToRelative(3f)
                horizontalLineTo(5f)
                verticalLineToRelative(6f)
                horizontalLineToRelative(2f)
                close()
                moveTo(17f, 17f)
                horizontalLineTo(7f)
                verticalLineToRelative(-3f)
                lineToRelative(-4f, 4f)
                lineToRelative(4f, 4f)
                verticalLineToRelative(-3f)
                horizontalLineToRelative(12f)
                verticalLineToRelative(-6f)
                horizontalLineToRelative(-2f)
                close()
                moveTo(13f, 15f)
                verticalLineTo(9f)
                horizontalLineToRelative(-1f)
                lineToRelative(-2f, 1f)
                verticalLineToRelative(1f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(4f)
                close()
            }
        }
    }
}

private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

package ir.musictag.core

/** A display mode the Now Playing screen can request, independent of the Android Display API. */
data class DisplayModeChoice(
    val id: Int,
    val width: Int,
    val height: Int,
    val refreshHz: Float,
)

/**
 * Picks the highest-refresh mode that matches the current resolution (so the
 * window does not change size). Falls back to the highest refresh among all
 * modes if nothing matches the current size.
 */
object DisplayRefresh {
    fun pickHighest(
        modes: List<DisplayModeChoice>,
        currentWidth: Int,
        currentHeight: Int,
    ): DisplayModeChoice? {
        if (modes.isEmpty()) return null
        val sameRes = modes.filter { it.width == currentWidth && it.height == currentHeight }
        return (sameRes.ifEmpty { modes }).maxByOrNull { it.refreshHz }
    }
}

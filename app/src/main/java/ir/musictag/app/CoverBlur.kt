package ir.musictag.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import ir.musictag.core.BoxBlur

/**
 * Pre-blurs album art for the Now Playing background on API 26–30 (no RenderEffect).
 * The image is downscaled, slightly desaturated and darkened, then box-blurred.
 */
object CoverBlur {
    fun prepare(src: Bitmap, maxSide: Int = 96, radius: Int = 14): Bitmap {
        val longest = maxOf(src.width, src.height).coerceAtLeast(1)
        val scale = maxSide / longest.toFloat()
        val w = (src.width * scale).toInt().coerceAtLeast(8)
        val h = (src.height * scale).toInt().coerceAtLeast(8)
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val matrix = ColorMatrix().apply { setSaturation(0.35f) }
        matrix.postConcat(
            ColorMatrix(
                floatArrayOf(
                    0.55f, 0f, 0f, 0f, 0f,
                    0f, 0.55f, 0f, 0f, 0f,
                    0f, 0f, 0.55f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )
        Canvas(out).drawBitmap(
            scaled,
            0f,
            0f,
            Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) },
        )
        if (scaled !== src) scaled.recycle()
        val pix = IntArray(w * h)
        out.getPixels(pix, 0, w, 0, 0, w, h)
        BoxBlur.blur(pix, w, h, radius, passes = 2)
        out.setPixels(pix, 0, w, 0, 0, w, h)
        return out
    }
}

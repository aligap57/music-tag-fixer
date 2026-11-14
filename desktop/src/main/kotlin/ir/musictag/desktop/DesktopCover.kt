package ir.musictag.desktop

import ir.musictag.core.CoverNormalizer
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

object DesktopCoverNormalizer : CoverNormalizer {
    private const val MAX = 2 * 1024 * 1024
    private const val MAX_EDGE = 1200

    override fun normalize(data: ByteArray): Pair<ByteArray, String>? {
        if (data.size > 3 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() && data.size <= MAX) {
            val img = read(data) ?: return null
            if (maxOf(img.width, img.height) <= MAX_EDGE) return data to "image/jpeg"
        }
        val img = read(data) ?: return null
        val scaled = scale(img, MAX_EDGE)
        var q = 0.90f
        while (q >= 0.50f) {
            val jpeg = encodeJpeg(scaled, q)
            if (jpeg.size <= MAX) return jpeg to "image/jpeg"
            q -= 0.10f
        }
        return null
    }

    fun read(data: ByteArray): BufferedImage? = runCatching {
        ImageIO.read(ByteArrayInputStream(data))
    }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }

    private fun scale(src: BufferedImage, maxEdge: Int): BufferedImage {
        val edge = maxOf(src.width, src.height)
        if (edge <= maxEdge) return src
        val scale = maxEdge / edge.toDouble()
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val dst = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = dst.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(src, 0, 0, w, h, null)
        g.dispose()
        return dst
    }

    private fun encodeJpeg(img: BufferedImage, quality: Float): ByteArray {
        val writers = ImageIO.getImageWritersByFormatName("jpeg")
        check(writers.hasNext())
        val writer = writers.next()
        val bos = ByteArrayOutputStream()
        writer.output = ImageIO.createImageOutputStream(bos)
        val param = writer.defaultWriteParam
        if (param.canWriteCompressed()) {
            param.compressionMode = ImageWriteParam.MODE_EXPLICIT
            param.compressionQuality = quality
        }
        val rgb = if (img.type == BufferedImage.TYPE_INT_RGB) img else {
            BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_RGB).also { dst ->
                val g = dst.createGraphics()
                g.drawImage(img, 0, 0, null)
                g.dispose()
            }
        }
        writer.write(null, IIOImage(rgb, null, null), param)
        writer.dispose()
        return bos.toByteArray()
    }
}

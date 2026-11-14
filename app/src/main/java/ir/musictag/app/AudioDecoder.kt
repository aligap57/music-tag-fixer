package ir.musictag.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import ir.musictag.core.Chromaprint
import ir.musictag.core.Resampler
import ir.musictag.core.ShazamSignature
import java.nio.ByteOrder

/** Decodes a window of an audio file to 16 kHz mono PCM with MediaExtractor + MediaCodec. */
object AudioDecoder {
    private const val WINDOW_US = 14_000_000L

    /** 16 kHz window centered at [position] (fraction of the duration). */
    fun decodeWindow(context: Context, uri: Uri, position: Double): ShortArray? =
        decode(context, uri, ShazamSignature.SAMPLE_RATE_HZ, WINDOW_US) { durationUs ->
            if (durationUs > WINDOW_US) ((durationUs * position).toLong() - WINDOW_US / 2).coerceIn(0L, durationUs - WINDOW_US) else 0L
        }

    /** 16 kHz PCM from [startSec] for [seconds] (loudness scan + Shazam samples). */
    fun decodeRange(context: Context, uri: Uri, startSec: Double, seconds: Double): ShortArray? =
        decode(context, uri, ShazamSignature.SAMPLE_RATE_HZ, (seconds * 1_000_000).toLong()) { durationUs ->
            (startSec * 1_000_000).toLong().coerceIn(0L, maxOf(0L, durationUs - (seconds * 1_000_000).toLong()))
        }

    /** First [seconds] of the track at 11025 Hz (Chromaprint input). */
    fun decodeHead(context: Context, uri: Uri, seconds: Int): ShortArray? =
        decode(context, uri, Chromaprint.SAMPLE_RATE, seconds * 1_000_000L) { 0L }

    private fun decode(context: Context, uri: Uri, targetRate: Int, lengthUs: Long, startFor: (Long) -> Long): ShortArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; format = f; break }
            }
            if (track < 0 || format == null) return null
            extractor.selectTrack(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val startUs = startFor(durationUs)
            val endUs = startUs + lengthUs
            if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val mime = format.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmFloat = false
            var resampler: Resampler? = null
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var floatBuf = FloatArray(0)
            val deadline = System.currentTimeMillis() + 60_000
            while (!outputDone && System.currentTimeMillis() < deadline) {
                ir.musictag.core.CancelToken.checkCurrent()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        val t = extractor.sampleTime
                        if (size < 0 || t > endUs) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, t, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0 && info.presentationTimeUs >= startUs) {
                            val out = codec.getOutputBuffer(outIdx)!!.order(ByteOrder.nativeOrder())
                            out.position(info.offset); out.limit(info.offset + info.size)
                            val r = resampler ?: Resampler(sampleRate, targetRate).also { resampler = it }
                            val frames: Int
                            if (pcmFloat) {
                                val fb = out.asFloatBuffer()
                                frames = fb.remaining() / channels
                                if (floatBuf.size < frames) floatBuf = FloatArray(frames)
                                for (f in 0 until frames) {
                                    var s = 0f
                                    for (c in 0 until channels) s += fb.get()
                                    floatBuf[f] = s / channels
                                }
                            } else {
                                val sb = out.asShortBuffer()
                                frames = sb.remaining() / channels
                                if (floatBuf.size < frames) floatBuf = FloatArray(frames)
                                for (f in 0 until frames) {
                                    var s = 0f
                                    for (c in 0 until channels) s += sb.get() / 32768f
                                    floatBuf[f] = s / channels
                                }
                            }
                            r.push(floatBuf, frames)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            return resampler?.finish()
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }
}

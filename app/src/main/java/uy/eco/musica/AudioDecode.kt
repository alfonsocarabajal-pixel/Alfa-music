package uy.eco.musica

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import uy.eco.musica.karaoke.Analysis
import uy.eco.musica.karaoke.Downsampler
import uy.eco.musica.karaoke.Features
import java.nio.ByteOrder

/**
 * Decodifica el comienzo de una canción (ya bajado en memoria) con el decodificador de Android
 * y calcula sus rasgos para comparar. No reproduce nada. Bloquea: llamar fuera del hilo principal.
 */
object AudioDecode {

    private class Bytes(private val b: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= b.size) return -1
            val n = minOf(size.toLong(), b.size - position).toInt()
            System.arraycopy(b, position.toInt(), buffer, offset, n)
            return n
        }
        override fun getSize(): Long = b.size.toLong()
        override fun close() {}
    }

    fun features(data: ByteArray, maxSec: Int, wallLimitMs: Long = 20_000): Features {
        val start = System.currentTimeMillis()
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        var down: Downsampler? = null
        try {
            ex.setDataSource(Bytes(data))
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return Analysis.features(FloatArray(0))
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
                .apply { configure(format, null, null, 0); start() }

            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            down = Downsampler(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), maxSec)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone && !down!!.full) {
                if (System.currentTimeMillis() - start > wallLimitMs) break
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        // El archivo está cortado a propósito: al llegar al final, se termina.
                        val size = runCatching { ex.readSampleData(buf, 0) }.getOrDefault(-1)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        val rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (down!!.seconds == 0f) down = Downsampler(rate, maxSec)
                    }
                    outIdx >= 0 -> {
                        val out = codec.getOutputBuffer(outIdx)!!.order(ByteOrder.nativeOrder())
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        val d = down!!
                        if (floatPcm) {
                            val fb = out.asFloatBuffer()
                            while (fb.remaining() >= channels) {
                                var s = 0f
                                repeat(channels) { s += fb.get() }
                                d.add(s / channels)
                            }
                        } else {
                            val sb = out.asShortBuffer()
                            while (sb.remaining() >= channels) {
                                var s = 0f
                                repeat(channels) { s += sb.get() / 32768f }
                                d.add(s / channels)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } catch (e: Exception) {
            // Un pedazo cortado puede hacer fallar al final: sirve lo que se alcanzó a decodificar.
            if ((down?.seconds ?: 0f) < 15f) throw e
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
        val d = down ?: return Analysis.features(FloatArray(0))
        return Analysis.features(d.samples(), d.outRate)
    }
}

package uy.eco.musica

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Le pasa a los efectos una copia del audio que se reproduce (sin micrófono ni permisos).
 * Solo trabaja mientras hay un efecto en pantalla.
 */
@OptIn(UnstableApi::class)
object AudioTap : TeeAudioProcessor.AudioBufferSink {
    @Volatile private var channels = 2
    @Volatile private var encoding = C.ENCODING_PCM_16BIT
    private var mono = FloatArray(4096)

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (!Sound.active) return
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val ch = channels
        val frames = when (encoding) {
            C.ENCODING_PCM_16BIT -> b.remaining() / (2 * ch)
            C.ENCODING_PCM_FLOAT -> b.remaining() / (4 * ch)
            else -> return
        }
        if (mono.size < frames) mono = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until ch) sum += if (encoding == C.ENCODING_PCM_16BIT) b.short / 32768f else b.float
            mono[f] = sum / ch
        }
        Sound.feed(mono, frames)
    }

    /** Fábrica del reproductor con la «copia» del audio enganchada. */
    fun renderers(context: Context) = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(TeeAudioProcessor(AudioTap)))
                .build()
    }
}

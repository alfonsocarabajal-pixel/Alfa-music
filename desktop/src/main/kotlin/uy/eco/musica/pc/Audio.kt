package uy.eco.musica.pc

import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.FrameGrabber
import java.nio.ShortBuffer
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reproduce una dirección de audio (YouTube o una radio en vivo) con FFmpeg y la placa de sonido.
 * Corre en su propio hilo. También calcula el espectro (para la pantalla retro).
 */
class AudioEngine {

    companion object {
        const val RATE = 44_100
        const val BANDS = 20
        init { runCatching { avutil.av_log_set_level(avutil.AV_LOG_ERROR) } }
    }

    @Volatile var volume = 0.8f
    @Volatile var paused = false
    @Volatile var positionMs = 0L
        private set
    @Volatile var durationMs = 0L
        private set
    /** Espectro: 20 bandas entre 0 y 1. */
    val bands = FloatArray(BANDS)

    @Volatile private var seekRequest = -1L
    @Volatile private var stopRequested = false
    private var thread: Thread? = null

    /**
     * Empieza a sonar. [onReady] cuando ya hay audio; [onEnded] al terminar; [onError] si falla.
     * Los avisos llegan desde el hilo del audio.
     */
    fun play(url: String, userAgent: String?, startMs: Long, onReady: () -> Unit, onEnded: () -> Unit, onError: (Throwable) -> Unit) {
        stop()
        stopRequested = false
        paused = false
        positionMs = startMs
        durationMs = 0
        bands.fill(0f)
        val t = Thread({ run(url, userAgent, startMs, onReady, onEnded, onError) }, "audio").apply { isDaemon = true }
        thread = t
        t.start()
    }

    fun seek(ms: Long) { seekRequest = ms.coerceAtLeast(0) }

    fun stop() {
        stopRequested = true
        thread?.let { if (it !== Thread.currentThread()) it.join(1500) }
        thread = null
        bands.fill(0f)
    }

    private fun run(url: String, ua: String?, startMs: Long, onReady: () -> Unit, onEnded: () -> Unit, onError: (Throwable) -> Unit) {
        var grabber: FFmpegFrameGrabber? = null
        var line: SourceDataLine? = null
        var ended = false
        try {
            val g = FFmpegFrameGrabber(url)
            grabber = g
            ua?.let { g.setOption("user_agent", it) }
            g.setOption("reconnect", "1")
            g.setOption("reconnect_streamed", "1")
            g.setOption("reconnect_delay_max", "5")
            g.setOption("rw_timeout", "20000000")
            g.sampleMode = FrameGrabber.SampleMode.SHORT
            g.sampleRate = RATE
            g.audioChannels = 2
            g.start()
            if (stopRequested) return
            val len = g.lengthInTime
            durationMs = if (len > 0) len / 1000 else 0
            if (startMs > 0 && durationMs > 0) g.setTimestamp(startMs * 1000)

            val fmt = AudioFormat(RATE.toFloat(), 16, 2, true, false)
            val l = AudioSystem.getSourceDataLine(fmt)
            // Lo que demora el audio en salir (el colchón de ¼ s), para que los efectos queden al ritmo.
            Sound.latencyMs = 250
            line = l
            l.open(fmt, RATE / 4 * 4) // ¼ s de colchón
            l.start()
            onReady()

            var bytes = ByteArray(0)
            val mono = FloatArray(512)
            var monoN = 0
            while (!stopRequested) {
                val s = seekRequest
                if (s >= 0) {
                    seekRequest = -1
                    runCatching { g.setTimestamp(s * 1000) }
                    l.flush()
                    positionMs = s
                }
                if (paused) {
                    if (l.isRunning) l.stop()
                    Thread.sleep(30)
                    continue
                } else if (!l.isRunning) l.start()

                val frame = g.grabSamples() ?: run { ended = true; null } ?: break
                val sb = frame.samples?.getOrNull(0) as? ShortBuffer ?: continue
                val n = sb.remaining()
                if (bytes.size < n * 2) bytes = ByteArray(n * 2)
                val v = volume * volume // el volumen se siente más natural al cuadrado
                var o = 0
                for (i in 0 until n) {
                    val x = (sb.get(sb.position() + i) * v).toInt().coerceIn(-32768, 32767)
                    bytes[o++] = x.toByte()
                    bytes[o++] = (x shr 8).toByte()
                    // Espectro: se junta la mezcla de los dos canales.
                    if (i % 2 == 1 && monoN < mono.size) {
                        mono[monoN++] = (sb.get(sb.position() + i - 1) + sb.get(sb.position() + i)) / 65536f
                    }
                }
                if (monoN == mono.size) { spectrum(mono); Sound.feed(mono); monoN = 0 }
                if (frame.timestamp > 0) positionMs = frame.timestamp / 1000
                l.write(bytes, 0, n * 2)
            }
            if (ended && !stopRequested) {
                l.drain()
                onEnded()
            }
        } catch (e: Throwable) {
            if (!stopRequested) onError(e)
        } finally {
            runCatching { line?.stop(); line?.close() }
            runCatching { grabber?.stop(); grabber?.release() }
            bands.fill(0f)
        }
    }

    // ── Espectro (FFT de 512 muestras → 20 bandas, escala logarítmica) ──

    private val re = FloatArray(512)
    private val im = FloatArray(512)
    private val window = FloatArray(512) { (0.5 - 0.5 * cos(2 * PI * it / 512)).toFloat() }

    private fun spectrum(x: FloatArray) {
        val n = 512
        for (i in 0 until n) { re[i] = x[i] * window[i]; im[i] = 0f }
        // Reordenamiento por bits invertidos y FFT iterativa.
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val ang = -2 * PI / size
            for (start in 0 until n step size) for (k in 0 until half) {
                val wr = cos(ang * k).toFloat()
                val wi = sin(ang * k).toFloat()
                val a = start + k
                val b = a + half
                val tr = wr * re[b] - wi * im[b]
                val ti = wr * im[b] + wi * re[b]
                re[b] = re[a] - tr; im[b] = im[a] - ti
                re[a] += tr; im[a] += ti
            }
            size *= 2
        }
        // Bandas logarítmicas de ~60 Hz a ~16 kHz.
        for (bnd in 0 until BANDS) {
            val lo = (2 * Math.pow(128.0, bnd / BANDS.toDouble())).toInt().coerceIn(1, 255)
            val hi = (2 * Math.pow(128.0, (bnd + 1) / BANDS.toDouble())).toInt().coerceIn(lo + 1, 256)
            var sum = 0f
            for (k in lo until hi) sum += sqrt(re[k] * re[k] + im[k] * im[k])
            val level = (ln(1f + sum / (hi - lo) * 4f) / 3.2f).coerceIn(0f, 1f)
            // Sube rápido y baja de a poco (como las barritas de los equipos).
            bands[bnd] = if (level > bands[bnd]) level else bands[bnd] * 0.85f + level * 0.15f
        }
    }
}

package uy.eco.musica.karaoke

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Baja solo el comienzo de un archivo de audio, en varios pedazos a la vez.
 * (YouTube limita la velocidad de una descarga larga de corrido, pero no la de pedazos chicos.)
 */
object RangeFetch {

    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "karaoke-descarga").apply { isDaemon = true } }

    /** Los primeros [bytes] (o menos, si el archivo es más corto). */
    fun head(url: String, userAgent: String, bytes: Int, parts: Int = 6, timeoutMs: Long = 15_000): ByteArray {
        val chunk = (bytes + parts - 1) / parts
        val jobs = (0 until parts).map { i ->
            val from = i * chunk
            val to = minOf(bytes, from + chunk) - 1
            pool.submit(Callable { get(url, userAgent, from, to) })
        }
        val out = ByteArrayOutputStream(bytes)
        val deadline = System.currentTimeMillis() + timeoutMs
        for ((i, job) in jobs.withIndex()) {
            val wait = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
            val part = runCatching { job.get(wait, TimeUnit.MILLISECONDS) }.getOrNull()
            if (part == null) {
                jobs.drop(i).forEach { it.cancel(true) }
                break
            }
            out.write(part)
            // Pedazo incompleto: el archivo terminó (o se cortó); lo que sigue no sirve.
            if (part.size < chunk) {
                jobs.drop(i + 1).forEach { it.cancel(true) }
                break
            }
        }
        return out.toByteArray()
    }

    private fun get(url: String, userAgent: String, from: Int, to: Int): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Range", "bytes=$from-$to")
            when (c.responseCode) {
                206 -> return c.inputStream.use { it.readBytes() }
                // El servidor no entendió el pedazo y manda todo: sirve solo para el primero.
                200 -> return if (from == 0) c.inputStream.use { readUpTo(it, to + 1) } else ByteArray(0)
                416 -> return ByteArray(0)
                else -> throw java.io.IOException("HTTP ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }

    // (readNBytes no existe en los Android viejos.)
    private fun readUpTo(input: java.io.InputStream, max: Int): ByteArray {
        val buf = ByteArray(max)
        var n = 0
        while (n < max) {
            val r = input.read(buf, n, max - n)
            if (r < 0) break
            n += r
        }
        return buf.copyOf(n)
    }
}

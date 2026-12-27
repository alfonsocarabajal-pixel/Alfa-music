package uy.eco.musica

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * El audio llega entero aunque YouTube corte con 403 a mitad del tema:
 * se pide de a pedazos y, si uno es rechazado, se renueva el enlace y se sigue del mismo byte.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YtDataSourceTest {
    private val file = Random(7).nextBytes(250_000)
    private lateinit var server: HttpServer
    private val requests = AtomicInteger()
    private var badToken = "viejo"   // enlace que el servidor rechaza a partir de cierto byte
    private var failFrom = 100_000L

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/audio") { ex ->
            requests.incrementAndGet()
            val token = ex.requestURI.query.split("&").first { it.startsWith("t=") }.removePrefix("t=")
            val range = ex.requestHeaders.getFirst("Range")
            val m = Regex("bytes=(\\d+)-(\\d*)").find(range ?: "bytes=0-")!!
            val a = m.groupValues[1].toLong()
            val b = m.groupValues[2].toLongOrNull()?.coerceAtMost(file.size - 1L) ?: (file.size - 1L)
            if (token == badToken && a >= failFrom) {
                ex.sendResponseHeaders(403, -1); ex.close(); return@createContext
            }
            ex.responseHeaders.add("Content-Range", "bytes $a-$b/${file.size}")
            ex.sendResponseHeaders(206, b - a + 1)
            ex.responseBody.use { it.write(file, a.toInt(), (b - a + 1).toInt()) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private val resolves = AtomicInteger()
    private fun source(withClen: Boolean = true) = YtDataSource(
        DefaultHttpDataSource.Factory(),
        resolver = { _, refresh ->
            resolves.incrementAndGet()
            val t = if (refresh) "nuevo" else "viejo"
            val clen = if (withClen) "&clen=${file.size}" else ""
            uy.eco.musica.api.Audio("http://127.0.0.1:${server.address.port}/audio?t=$t$clen", "prueba")
        },
        chunkSize = 64 * 1024,
    )

    private fun readAll(src: YtDataSource, from: Long = 0): Pair<Long, ByteArray> {
        val len = src.open(DataSpec.Builder().setUri("ytm://abcdefghijk").setPosition(from).build())
        val out = ByteArrayOutputStream()
        val buf = ByteArray(10_000)
        while (true) {
            val n = src.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, n)
        }
        src.close()
        return len to out.toByteArray()
    }

    @Test
    fun llegaEnteroAunqueCorteCon403() {
        val (len, got) = readAll(source())
        assertEquals(file.size.toLong(), len)
        assertArrayEquals(file, got)
        assertEquals("pidió un enlace nuevo una sola vez", 2, resolves.get())
        assertTrue("se pidió de a pedazos", requests.get() >= 4)
    }

    @Test
    fun sinLargoEnElEnlaceTambien() {
        val (len, got) = readAll(source(withClen = false))
        assertEquals("el largo sale de la respuesta", file.size.toLong(), len)
        assertArrayEquals(file, got)
    }

    @Test
    fun desdeLaMitadAlAdelantar() {
        val (len, got) = readAll(source(), from = 150_000)
        assertEquals(file.size - 150_000L, len)
        assertArrayEquals(file.copyOfRange(150_000, file.size), got)
    }

    @Test
    fun sinCortesNoRenueva() {
        failFrom = Long.MAX_VALUE
        val (_, got) = readAll(source())
        assertArrayEquals(file, got)
        assertEquals(1, resolves.get())
    }
}

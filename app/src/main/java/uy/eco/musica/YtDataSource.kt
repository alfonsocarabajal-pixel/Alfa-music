package uy.eco.musica

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import java.io.IOException

/**
 * Trae el audio de YouTube de a pedazos («ytm://ID»).
 *
 * YouTube corta con «403» las conexiones largas (y los enlaces dejan de servir si el teléfono
 * cambia de red). En vez de una sola conexión para todo el tema, se pide de a [CHUNK] bytes;
 * si un pedazo da 403, se pide un enlace nuevo y se sigue desde el mismo byte, sin que el
 * reproductor se entere. Las emisoras (http/https) pasan directo.
 */
@OptIn(UnstableApi::class)
class YtDataSource(
    private val http: DefaultHttpDataSource.Factory,
    /** Da el enlace del audio; con `refresh` descarta el guardado y pide uno nuevo. */
    private val resolver: (id: String, refresh: Boolean) -> uy.eco.musica.api.Audio = { id, refresh ->
        if (refresh) Repo.invalidate(id)
        Repo.resolve(id)
    },
    private val chunkSize: Long = CHUNK,
) : BaseDataSource(true) {

    class Factory(private val http: DefaultHttpDataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = YtDataSource(http)
    }

    private var direct: DataSource? = null // emisoras

    private var spec: DataSpec? = null
    private var id = ""
    private var audio: uy.eco.musica.api.Audio? = null
    private var pos = 0L                  // próximo byte a leer (absoluto en el archivo)
    private var end = C.LENGTH_UNSET.toLong() // primer byte que NO se pide (si se sabe)
    private var total = C.LENGTH_UNSET.toLong()
    private var chunk: DataSource? = null
    private var chunkLeft = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.uri.scheme != SCHEME) {
            val d = http.createDataSource()
            direct = d
            return d.open(dataSpec)
        }
        spec = dataSpec
        id = dataSpec.uri.toString().removePrefix("$SCHEME://").takeIf { it.length == 11 }
            ?: throw IOException("Canción inválida")
        transferInitializing(dataSpec)
        audio = fetch(refresh = false)
        pos = dataSpec.position
        total = clen(audio!!.url)
        end = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> pos + dataSpec.length
            total != C.LENGTH_UNSET.toLong() -> total
            else -> C.LENGTH_UNSET.toLong()
        }
        openChunk()
        opened = true
        transferStarted(dataSpec)
        return if (end != C.LENGTH_UNSET.toLong()) end - dataSpec.position else C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        direct?.let { return it.read(buffer, offset, length) }
        if (length == 0) return 0
        if (end != C.LENGTH_UNSET.toLong() && pos >= end) return C.RESULT_END_OF_INPUT
        var drops = 0
        while (true) {
            if (chunk == null || chunkLeft == 0L) {
                if (end != C.LENGTH_UNSET.toLong() && pos >= end) return C.RESULT_END_OF_INPUT
                openChunk()
                if (chunk == null) return C.RESULT_END_OF_INPUT
            }
            val n = try {
                chunk!!.read(buffer, offset, minOf(length.toLong(), chunkLeft).toInt())
            } catch (e: IOException) {
                // Se cortó a mitad de un pedazo (red inestable): se retoma una vez desde el mismo byte.
                closeChunk()
                if (++drops > 2) throw e
                continue
            }
            if (n == C.RESULT_END_OF_INPUT) {
                closeChunk()
                // El servidor mandó menos de lo pedido: si se sabe que falta, se pide lo que sigue.
                if (end == C.LENGTH_UNSET.toLong() || pos >= end) return C.RESULT_END_OF_INPUT
                if (++drops > 2) throw IOException("El audio se cortó antes de terminar")
                continue
            }
            pos += n
            chunkLeft -= n
            bytesTransferred(n)
            return n
        }
    }

    /** Abre el pedazo que empieza en [pos]. Si YouTube lo rechaza, renueva el enlace (hasta 2 veces). */
    private fun openChunk() {
        closeChunk()
        var refreshes = 0
        while (true) {
            val a = audio!!
            val len = if (end != C.LENGTH_UNSET.toLong()) minOf(chunkSize, end - pos) else chunkSize
            if (len <= 0) return
            val s = DataSpec.Builder()
                .setUri(a.url)
                .setPosition(pos)
                .setLength(len)
                .setHttpRequestHeaders(spec!!.httpRequestHeaders + ("User-Agent" to a.userAgent))
                .build()
            val src = http.createDataSource()
            try {
                val got = src.open(s)
                chunk = src
                chunkLeft = if (got == C.LENGTH_UNSET.toLong()) len else got
                learnTotal(src)
                return
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                runCatching { src.close() }
                if (e.responseCode == 416) { // pedimos después del final: no hay más
                    end = pos
                    return
                }
                if (e.responseCode !in REFRESH_CODES || refreshes >= 2) throw e
                refreshes++
                val fresh = fetch(refresh = true)
                // Tiene que ser el mismo archivo; si no, los bytes no coinciden y se empieza de nuevo.
                val freshLen = clen(fresh.url)
                if (total != C.LENGTH_UNSET.toLong() && freshLen != C.LENGTH_UNSET.toLong() && freshLen != total) throw e
                audio = fresh
            } catch (e: IOException) {
                runCatching { src.close() }
                throw e
            }
        }
    }

    private fun learnTotal(src: DataSource) {
        if (total != C.LENGTH_UNSET.toLong()) return
        val range = src.responseHeaders.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }?.value?.firstOrNull() ?: return
        val t = range.substringAfterLast('/').trim().toLongOrNull() ?: return
        total = t
        if (spec!!.length == C.LENGTH_UNSET.toLong()) end = t
    }

    private fun fetch(refresh: Boolean): uy.eco.musica.api.Audio = try {
        resolver(id, refresh)
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        throw IOException(e)
    }

    private fun clen(url: String): Long =
        runCatching { Uri.parse(url).getQueryParameter("clen")?.toLong() }.getOrNull() ?: C.LENGTH_UNSET.toLong()

    private fun closeChunk() {
        chunk?.let { runCatching { it.close() } }
        chunk = null
        chunkLeft = 0
    }

    override fun getUri(): Uri? = direct?.uri ?: audio?.url?.let(Uri::parse)

    override fun getResponseHeaders(): Map<String, List<String>> =
        direct?.responseHeaders ?: chunk?.responseHeaders ?: emptyMap()

    override fun close() {
        direct?.let { d -> direct = null; d.close(); return }
        closeChunk()
        if (opened) {
            opened = false
            transferEnded()
        }
        spec = null
        audio = null
    }

    companion object {
        /** ~1 minuto de audio por pedido. */
        const val CHUNK = 1L shl 20
        private val REFRESH_CODES = setOf(401, 403, 410)
    }
}

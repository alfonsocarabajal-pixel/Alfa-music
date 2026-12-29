package uy.eco.musica.motor

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException

/**
 * Artistas y discos de YouTube Music. La búsqueda de artistas y las canciones de cada disco
 * salen de NewPipe; la lista de discos de un artista se lee de la página del artista en
 * YouTube Music (la misma que ve cualquiera en music.youtube.com).
 */
internal object Discos {
    private const val BROWSE = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"
    private const val FALLBACK_VERSION = "1.20251215.01.00"

    fun searchArtists(query: String): List<Map<String, String>> {
        val extractor = ServiceList.YouTube.getSearchExtractor(query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS), "")
        extractor.fetchPage()
        return extractor.initialPage.items.filterIsInstance<ChannelInfoItem>().mapNotNull { c ->
            val id = Regex("/channel/(UC[A-Za-z0-9_-]+)").find(c.url)?.groupValues?.get(1) ?: return@mapNotNull null
            mapOf(
                "id" to id,
                "nombre" to c.name.orEmpty(),
                "foto" to (c.thumbnails.maxByOrNull { it.height }?.url ?: ""),
            )
        }.distinctBy { it["id"] }
    }

    fun artistAlbums(artistId: String): List<Map<String, String>> {
        val page = browse(artistId, null)
        val found = LinkedHashMap<String, Map<String, String>>()
        collectAlbums(page, found)
        // «Ver todo» de Álbumes y de Sencillos/EP: la discografía completa (si tiene muchos).
        val more = mutableListOf<Pair<String, String?>>()
        more += moreEndpoints(page, artistId)
        more.distinct().take(4).forEach { (id, params) ->
            runCatching { collectAlbums(browse(id, params), found) }
        }
        return found.values.toList()
    }

    fun albumSongs(albumId: String): List<uy.eco.musica.api.Song> {
        val id = albumId.trim()
        // El disco es una lista de YouTube (OLAK5uy_…): se pide su número a YouTube Music.
        val listId = if (id.startsWith("OLAK")) id else {
            val text = browseText(id, null)
            Regex("OLAK5uy_[A-Za-z0-9_-]+").find(text)?.value ?: throw IOException("No se encontró la lista del disco")
        }
        val yt = ServiceList.YouTube
        val info = PlaylistInfo.getInfo(yt, "https://www.youtube.com/playlist?list=$listId")
        val items = info.relatedItems.toMutableList()
        var next: Page? = info.nextPage
        var guard = 0
        while (next != null && guard++ < 10) {
            val more = PlaylistInfo.getMoreItems(yt, info.url, next)
            items += more.items
            next = more.nextPage
        }
        return items.filterIsInstance<StreamInfoItem>().mapNotNull { MotorImpl.songOf(it) }
            .map { it.copy(artist = it.artist.removeSuffix(" - Topic").removeSuffix(" – Topic")) }
    }

    /** Los «Ver todo» de la página del artista (discos y sencillos), con sus parámetros. */
    internal fun moreEndpoints(page: Map<String, Any?>, artistId: String): List<Pair<String, String?>> {
        val out = mutableListOf<Pair<String, String?>>()
        walk(page) { o ->
            val ep = o.obj("browseEndpoint")
            val id = ep.str("browseId")
            val params = ep.str("params")
            if (id.startsWith("MPAD") || (id == artistId && params.isNotBlank())) out += id to params.ifBlank { null }
        }
        return out.distinct()
    }

    /** Para las pruebas: todos los enlaces internos de la página del artista. */
    internal fun debugEndpoints(artistId: String): List<String> {
        val out = mutableListOf<String>()
        walk(browse(artistId, null)) { o ->
            val ep = o.obj("browseEndpoint")
            if (ep.isNotEmpty()) out += ep.str("browseId") + " · " + ep.str("params").take(30) + " · " +
                ep.obj("browseEndpointContextSupportedConfigs").obj("browseEndpointContextMusicConfig").str("pageType")
        }
        return out.distinct()
    }

    // ── Interno ──

    private fun collectAlbums(page: Map<String, Any?>, out: MutableMap<String, Map<String, String>>) {
        walk(page) { o ->
            val r = o.obj("musicTwoRowItemRenderer")
            if (r.isEmpty()) return@walk
            val browseId = r.obj("navigationEndpoint").obj("browseEndpoint").str("browseId")
            if (!browseId.startsWith("MPREb")) return@walk
            if (browseId in out) return@walk
            val title = runs(r.obj("title"))
            val subtitle = runs(r.obj("subtitle"))
            val low = subtitle.lowercase()
            val type = when {
                Regex("\\bep\\b").containsMatchIn(low) -> "ep"
                "sencillo" in low || "single" in low -> "single"
                else -> "album"
            }
            val year = Regex("\\b(19|20)\\d{2}\\b").find(subtitle)?.value ?: ""
            val art = r.obj("thumbnailRenderer").obj("musicThumbnailRenderer").obj("thumbnail").arr("thumbnails")
                .mapNotNull { it as? Map<*, *> }.maxByOrNull { (it["width"] as? Number)?.toInt() ?: 0 }?.get("url") as? String ?: ""
            if (title.isNotBlank()) out[browseId] = mapOf(
                "id" to browseId, "titulo" to title, "tipo" to type, "anio" to year, "portada" to bigger(art), "detalle" to subtitle,
            )
        }
    }

    /** Las portadas vienen chiquitas (=w226-h226): se piden de 544. */
    private fun bigger(url: String) = url.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")

    private fun runs(o: Map<String, Any?>): String =
        o.arr("runs").joinToString("") { ((it as? Map<*, *>)?.get("text") as? String).orEmpty() }.trim()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.obj(k: String): Map<String, Any?> = (this[k] as? Map<String, Any?>) ?: emptyMap()
    private fun Map<String, Any?>.arr(k: String): List<Any?> = (this[k] as? List<Any?>) ?: emptyList()
    private fun Map<String, Any?>.str(k: String): String = (this[k] as? String).orEmpty()

    /** Recorre toda la respuesta (la forma de la página cambia seguido; así no depende del lugar exacto). */
    @Suppress("UNCHECKED_CAST")
    private fun walk(node: Any?, visit: (Map<String, Any?>) -> Unit) {
        when (node) {
            is Map<*, *> -> { visit(node as Map<String, Any?>); node.values.forEach { walk(it, visit) } }
            is List<*> -> node.forEach { walk(it, visit) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun browse(browseId: String, params: String?): Map<String, Any?> =
        Json.parse(browseText(browseId, params)) as? Map<String, Any?> ?: emptyMap()

    private fun browseText(browseId: String, params: String?): String {
        val loc = NewPipe.getPreferredLocalization()
        val country = NewPipe.getPreferredContentCountry().countryCode
        val version = clientVersion()
        val body = "{\"context\":{\"client\":{\"clientName\":\"WEB_REMIX\",\"clientVersion\":${Json.quote(version)}," +
            "\"hl\":${Json.quote(loc.languageCode)},\"gl\":${Json.quote(country)}}},\"browseId\":${Json.quote(browseId)}" +
            (if (params != null) ",\"params\":${Json.quote(params)}" else "") + "}"
        val headers = mapOf(
            "Content-Type" to listOf("application/json"),
            "Origin" to listOf("https://music.youtube.com"),
            "Referer" to listOf("https://music.youtube.com/"),
            "X-YouTube-Client-Name" to listOf("67"),
            "X-YouTube-Client-Version" to listOf(version),
        )
        val res = NewPipe.getDownloader().post(BROWSE, headers, body.toByteArray(Charsets.UTF_8))
        if (res.responseCode() !in 200..299) throw IOException("YouTube Music respondió ${res.responseCode()}")
        return res.responseBody()
    }

    /** La versión de YouTube Music que usa el extractor (si cambia de nombre, una fija). */
    private fun clientVersion(): String = runCatching {
        val helper = Class.forName("org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper")
        helper.getMethod("getYoutubeMusicClientVersion").invoke(null) as String
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: FALLBACK_VERSION
}

/** Un lector de JSON chiquito (el motor no trae librerías propias de JSON). */
internal object Json {
    fun quote(s: String): String = buildString {
        append('"')
        s.forEach { c ->
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }

    fun parse(text: String): Any? = Reader(text).run { val v = value(); v }

    private class Reader(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> num()
            }
        }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++; ws()
            if (s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); i++ // ':'
                m[k] = value(); ws()
                if (s[i++] == '}') return m
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++; ws()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l += value(); ws()
                if (s[i++] == ']') return l
            }
        }
        fun str(): String {
            val b = StringBuilder()
            i++ // comilla
            while (true) {
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> when (val e = s[i++]) {
                        'n' -> b.append('\n')
                        't' -> b.append('\t')
                        'r' -> b.append('\r')
                        'b' -> b.append('\b')
                        'f' -> b.append('\u000c')
                        'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> b.append(e)
                    }
                    else -> b.append(c)
                }
            }
        }
        fun num(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val t = s.substring(start, i)
            return t.toLongOrNull() ?: t.toDouble()
        }
    }
}

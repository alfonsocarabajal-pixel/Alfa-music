package uy.eco.musica.motor

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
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
        walk(page) { o ->
            val ep = o.getObject("browseEndpoint")
            val id = ep.getString("browseId", "")
            if (id.startsWith("MPAD")) more += id to ep.getString("params", null)
        }
        more.distinct().take(4).forEach { (id, params) ->
            runCatching { collectAlbums(browse(id, params), found) }
        }
        return found.values.toList()
    }

    fun albumSongs(albumId: String): List<uy.eco.musica.api.Song> {
        val id = albumId.trim()
        // El disco es una lista de YouTube (OLAK5uy_…): se pide su número a YouTube Music.
        val listId = if (id.startsWith("OLAK")) id else {
            val text = JsonWriter.string(browse(id, null))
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

    // ── Interno ──

    private fun collectAlbums(page: JsonObject, out: MutableMap<String, Map<String, String>>) {
        walk(page) { o ->
            val r = o.getObject("musicTwoRowItemRenderer")
            if (r.isEmpty()) return@walk
            val browseId = r.getObject("navigationEndpoint").getObject("browseEndpoint").getString("browseId", "")
            if (!browseId.startsWith("MPREb")) return@walk
            if (browseId in out) return@walk
            val title = runs(r.getObject("title"))
            val subtitle = runs(r.getObject("subtitle"))
            val low = subtitle.lowercase()
            val type = when {
                Regex("\\bep\\b").containsMatchIn(low) -> "ep"
                "sencillo" in low || "single" in low -> "single"
                else -> "album"
            }
            val year = Regex("\\b(19|20)\\d{2}\\b").find(subtitle)?.value ?: ""
            val thumbs = r.getObject("thumbnailRenderer").getObject("musicThumbnailRenderer").getObject("thumbnail").getArray("thumbnails")
            val art = (0 until thumbs.size).map { thumbs.getObject(it) }.maxByOrNull { it.getInt("width", 0) }?.getString("url", "") ?: ""
            if (title.isNotBlank()) out[browseId] = mapOf(
                "id" to browseId, "titulo" to title, "tipo" to type, "anio" to year, "portada" to bigger(art), "detalle" to subtitle,
            )
        }
    }

    /** Las portadas vienen chiquitas (=w226-h226): se piden de 544. */
    private fun bigger(url: String) = url.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")

    private fun runs(o: JsonObject): String {
        val r = o.getArray("runs")
        return (0 until r.size).joinToString("") { r.getObject(it).getString("text", "") }.trim()
    }

    /** Recorre toda la respuesta (la forma de la página cambia seguido; así no depende del lugar exacto). */
    private fun walk(node: Any?, visit: (JsonObject) -> Unit) {
        when (node) {
            is JsonObject -> { visit(node); node.values.forEach { walk(it, visit) } }
            is JsonArray -> node.forEach { walk(it, visit) }
        }
    }

    private fun browse(browseId: String, params: String?): JsonObject {
        val loc = NewPipe.getPreferredLocalization()
        val country = NewPipe.getPreferredContentCountry().countryCode
        val version = clientVersion()
        val body = JsonObject().apply {
            put("context", JsonObject().apply {
                put("client", JsonObject().apply {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", version)
                    put("hl", loc.languageCode)
                    put("gl", country)
                })
            })
            put("browseId", browseId)
            if (params != null) put("params", params)
        }
        val headers = mapOf(
            "Content-Type" to listOf("application/json"),
            "Origin" to listOf("https://music.youtube.com"),
            "Referer" to listOf("https://music.youtube.com/"),
            "X-YouTube-Client-Name" to listOf("67"),
            "X-YouTube-Client-Version" to listOf(version),
        )
        val res = NewPipe.getDownloader().post(BROWSE, headers, JsonWriter.string(body).toByteArray(Charsets.UTF_8))
        if (res.responseCode() !in 200..299) throw IOException("YouTube Music respondió ${res.responseCode()}")
        return JsonParser.`object`().from(res.responseBody())
    }

    /** La versión de YouTube Music que usa el extractor (si cambia de nombre, una fija). */
    private fun clientVersion(): String = runCatching {
        val helper = Class.forName("org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper")
        helper.getMethod("getYoutubeMusicClientVersion").invoke(null) as String
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: FALLBACK_VERSION
}

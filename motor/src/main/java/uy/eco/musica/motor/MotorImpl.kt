package uy.eco.musica.motor

import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import uy.eco.musica.api.Audio
import uy.eco.musica.api.Motor
import uy.eco.musica.api.Song
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * El motor: busca y obtiene el audio de YouTube con NewPipe Extractor.
 * Se compila aparte de la app y se carga en tiempo de ejecución, así cuando YouTube cambia
 * algo se publica un motor nuevo y los teléfonos lo descargan solos, sin reinstalar.
 */
class MotorImpl : Motor {

    private val yt get() = ServiceList.YouTube

    // Los enlaces de audio de YouTube vencen a las ~6 h; los renovamos antes.
    private val ttlMs = 3 * 60 * 60 * 1000L

    private class Resolved(val info: StreamInfo, val audio: Audio, val time: Long)

    private val cache = ConcurrentHashMap<String, Resolved>()

    override fun version(): String = BuildInfo.NPE_VERSION

    override fun init(language: String, country: String) {
        NewPipe.init(Http, Localization(language, country), ContentCountry(country))
    }

    override fun search(query: String): List<Song> {
        val extractor = yt.getSearchExtractor(query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "")
        extractor.fetchPage()
        return extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { it.toSong() }
            .distinctBy { it.id }
    }

    override fun searchKaraoke(query: String): List<Song> {
        val extractor = yt.getSearchExtractor("$query karaoke", listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")
        extractor.fetchPage()
        return extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .filter { it.duration in 60..900 }
            .mapNotNull { it.toSong() }
            .distinctBy { it.id }
    }

    override fun suggestions(query: String): List<String> =
        yt.suggestionExtractor.suggestionList(query)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .take(8)

    override fun resolve(id: String): Audio = resolveFull(id).audio

    private fun resolveFull(id: String): Resolved {
        cache[id]?.let { if (System.currentTimeMillis() - it.time < ttlMs) return it }
        val info = StreamInfo.getInfo(yt, "https://www.youtube.com/watch?v=$id")
        val audio = info.audioStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
            .maxByOrNull { it.averageBitrate }
            ?: throw IOException("No hay audio disponible para esta canción")
        val url = audio.content
        return Resolved(info, Audio(url, userAgentFor(url)), System.currentTimeMillis()).also { cache[id] = it }
    }

    override fun invalidate(id: String) {
        cache.remove(id)
    }

    override fun related(id: String): List<Song> = runCatching {
        resolveFull(id).info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .filter { it.duration in 60..600 } // descarta videos largos y fragmentos
            .mapNotNull { it.toSong() }
    }.getOrDefault(emptyList())

    override fun searchArtists(query: String): List<Map<String, String>> = Discos.searchArtists(query)

    override fun artistAlbums(artistId: String): List<Map<String, String>> = Discos.artistAlbums(artistId)

    override fun albumSongs(albumId: String): List<Song> = Discos.albumSongs(albumId)

    private fun StreamInfoItem.toSong(): Song? = songOf(this)

    companion object {
        internal fun songOf(item: StreamInfoItem): Song? {
            val id = videoId(item.url) ?: return null
            return Song(
                id = id,
                title = item.name ?: return null,
                artist = item.uploaderName.orEmpty(),
                durationSec = item.duration,
                thumb = pickImage(item.thumbnails, small = true),
                art = pickImage(item.thumbnails, small = false),
            )
        }

        private fun pickImage(images: List<Image>, small: Boolean): String? {
            if (images.isEmpty()) return null
            val sorted = images.sortedBy { it.height }
            return if (small) (sorted.firstOrNull { it.height >= 120 } ?: sorted.last()).url
            else sorted.last().url
        }

        private val idRegex = Regex("(?:[?&]v=|youtu\\.be/|/shorts/)([A-Za-z0-9_-]{11})")

        private fun videoId(url: String): String? = idRegex.find(url)?.groupValues?.get(1)
    }

    /**
     * YouTube exige que el reproductor se identifique igual que el cliente con el que se
     * obtuvo el enlace (Android, iOS o web). Se consulta al extractor por reflexión para
     * que un cambio interno de la librería no rompa la compilación.
     */
    private fun userAgentFor(url: String): String = runCatching {
        val helper = Class.forName("org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper")
        val loc: Localization = NewPipe.getPreferredLocalization()
        fun check(test: String, getter: String): String? {
            val matches = helper.getMethod(test, String::class.java).invoke(null, url) as Boolean
            return if (matches) helper.getMethod(getter, Localization::class.java).invoke(null, loc) as String else null
        }
        check("isAndroidStreamingUrl", "getAndroidUserAgent") ?: check("isIosStreamingUrl", "getIosUserAgent")
    }.getOrNull() ?: Http.USER_AGENT
}

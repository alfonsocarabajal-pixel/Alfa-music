package uy.eco.musica

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.io.IOException

/** Una canción (definida en el contrato con el motor). */
typealias Song = uy.eco.musica.api.Song

const val SCHEME = "ytm"
const val EXTRA_RADIO = "eco_radio"
private const val EXTRA_DURATION = "eco_dur"
private const val EXTRA_THUMB = "eco_thumb"
private const val EXTRA_KARAOKE = "eco_karaoke"

/** Convierte una canción en un elemento de la cola. El audio se resuelve recién al reproducir. */
fun Song.toMediaItem(radio: Boolean = false, karaokeQuery: String? = null): MediaItem =
    MediaItem.Builder()
        .setMediaId(id)
        .setUri("$SCHEME://$id")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(art?.let(Uri::parse))
                .setExtras(Bundle().apply {
                    putBoolean(EXTRA_RADIO, radio)
                    putLong(EXTRA_DURATION, durationSec)
                    putString(EXTRA_THUMB, thumb)
                    karaokeQuery?.let { putString(EXTRA_KARAOKE, it) }
                })
                .build()
        )
        .build()

val MediaItem.isRadio: Boolean
    get() = mediaMetadata.extras?.getBoolean(EXTRA_RADIO) == true

/** Lo que se buscó en la pestaña Karaoke para esta canción (null si no es de karaoke). */
val MediaItem.karaokeQuery: String?
    get() = mediaMetadata.extras?.getString(EXTRA_KARAOKE)

/** Recupera los datos de la canción desde un elemento de la cola. */
fun MediaItem.toSong(): Song {
    val m = mediaMetadata
    val art = m.artworkUri?.toString()
    return Song(
        id = mediaId,
        title = m.title?.toString().orEmpty(),
        artist = m.artist?.toString().orEmpty(),
        durationSec = m.extras?.getLong(EXTRA_DURATION) ?: 0L,
        thumb = m.extras?.getString(EXTRA_THUMB) ?: art,
        art = art,
    )
}

/** Búsqueda y audio de YouTube: todo lo hace el motor (que se actualiza solo). */
object Repo {
    fun search(query: String): List<Song> = MotorHost.call { it.search(query) }
    fun searchKaraoke(query: String): List<Song> = MotorHost.call { it.searchKaraoke(query) }
    fun suggestions(query: String): List<String> = MotorHost.call { it.suggestions(query) }

    /** La dirección del audio de mejor calidad. Bloquea: llamar fuera del hilo principal. */
    fun resolve(id: String): uy.eco.musica.api.Audio = MotorHost.call { it.resolve(id) }

    fun invalidate(id: String) = MotorHost.call { it.invalidate(id) }

    /** Canciones relacionadas para la radio automática. */
    fun related(id: String): List<Song> = runCatching { MotorHost.call { it.related(id) } }.getOrDefault(emptyList())

    private val idRegex = Regex("(?:[?&]v=|youtu\\.be/|/shorts/)([A-Za-z0-9_-]{11})")

    fun videoId(url: String): String? = idRegex.find(url)?.groupValues?.get(1)
}

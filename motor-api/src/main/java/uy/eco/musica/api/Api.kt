package uy.eco.musica.api

/**
 * Contrato entre la app y el motor (el extractor de YouTube). El motor se descarga y se
 * cambia sin reinstalar la app, así que este contrato solo usa tipos de Java y estas clases.
 * Si alguna vez cambia de forma incompatible, se sube [API_VERSION] y los motores viejos se ignoran.
 */
const val API_VERSION = 1

/** Una canción (o video) de YouTube. */
data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val thumb: String?,
    val art: String?,
)

/** Dirección directa del audio y cómo hay que pedirlo. */
class Audio(val url: String, val userAgent: String)

interface Motor {
    /** Versión del motor (incluye la del extractor), por ejemplo "v0.27.2". */
    fun version(): String

    /** Se llama una vez, antes de usarlo. */
    fun init(language: String, country: String)

    /** Solo canciones (filtro de YouTube Music). */
    fun search(query: String): List<Song>

    /** Versiones karaoke / instrumentales. */
    fun searchKaraoke(query: String): List<Song>

    fun suggestions(query: String): List<String>

    /** La dirección del audio de mejor calidad. Bloquea. */
    fun resolve(id: String): Audio

    /** Olvida la dirección guardada (por ejemplo, si venció). */
    fun invalidate(id: String)

    /** Canciones relacionadas, para la radio automática. */
    fun related(id: String): List<Song>
}

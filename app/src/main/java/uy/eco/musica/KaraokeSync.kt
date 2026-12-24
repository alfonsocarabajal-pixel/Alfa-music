package uy.eco.musica

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Busca la grabación original de la letra en YouTube Music y la compara con la versión karaoke
 * para saber cuánto correr la letra. Devuelve el corrimiento en ms (lo que hay que restarle a la
 * posición de la karaoke), o null si no se pudo determinar con seguridad.
 */
object KaraokeSync {

    suspend fun offsetFor(match: LyricsMatch, karaokeId: String, karaokeDurationSec: Long): Long? =
        withContext(Dispatchers.IO) {
            runCatching {
                val original = Repo.search("${match.artist} ${match.track}")
                    .firstOrNull { match.durationSec > 0 && abs(it.durationSec - match.durationSec) <= 3 }
                    ?: return@runCatching null
                if (original.id == karaokeId) return@runCatching 0L
                coroutineScope {
                    val o = async { Repo.resolve(original.id).let { AudioEnvelope.read(it.url, it.userAgent, maxSec = 45) } }
                    val k = async { Repo.resolve(karaokeId).let { AudioEnvelope.read(it.url, it.userAgent, maxSec = 80) } }
                    val r = Sync.align(o.await(), k.await())
                    when {
                        r != null -> r.offsetMs
                        // Misma duración que la original (una versión instrumental oficial): suele coincidir tal cual.
                        abs(karaokeDurationSec - match.durationSec) <= 2 -> 0L
                        else -> null
                    }
                }
            }.onFailure { ErrorLog.report("Sincronizar karaoke", ErrorLog.describe(it)) }.getOrNull()
        }
}

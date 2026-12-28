package uy.eco.musica

import android.content.Context
import android.content.res.Configuration
import org.json.JSONObject

/** Si alguien está usando la app ahora (solo lo ve el administrador, en Invitaciones). */
data class Presence(
    val user: String,
    val name: String,
    val device: String,     // "teléfono" o "tele"
    val updated: Long,
) {
    /** Usando la app ahora: avisó hace menos de 3 minutos. */
    val live get() = System.currentTimeMillis() - updated < 3 * 60_000
    /** La usó hace poco: hasta media hora. */
    val recent get() = System.currentTimeMillis() - updated < 30 * 60_000
}

/**
 * Tiempo real: mientras la app está abierta o sonando, cada teléfono avisa cada minuto que está
 * en uso (Firebase `presencia/{usuario}`). No se manda qué se escucha.
 */
object Presences {
    private val path get() = "${Cloud.groupPath}/presencia"

    fun isTv(c: Context) =
        (c.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION

    @Volatile private var lastSent = 0L

    /** Avisa «estoy usando la app» (como mucho una vez cada 50 s). Bloquea: llamar fuera del hilo principal. */
    fun publish(c: Context) {
        if (!Cloud.enabled || Cloud.userId.isBlank()) return
        val now = System.currentTimeMillis()
        if (now - lastSent < 50_000) return
        lastSent = now
        val f = JSONObject()
            .put("nombre", Cloud.str(Cloud.userName.ifBlank { "Sin nombre" }.take(40)))
            .put("equipo", Cloud.str(if (isTv(c)) "tele" else "teléfono"))
            .put("actualizado", JSONObject().put("integerValue", now.toString()))
        runCatching { Cloud.commit(JSONObject().put("update", JSONObject().put("name", "$path/${Cloud.userId}").put("fields", f))) }
            .onFailure { lastSent = 0 }
    }

    /** Los que usaron la app en la última media hora. */
    fun list(): List<Presence> {
        val res = try {
            JSONObject(Cloud.http("GET", "${Cloud.API}$path?pageSize=300"))
        } catch (e: HttpError) {
            if (e.code == 404) return emptyList() else throw e
        }
        val docs = res.optJSONArray("documents") ?: return emptyList()
        return (0 until docs.length()).mapNotNull { i ->
            val d = docs.getJSONObject(i)
            val f = d.optJSONObject("fields") ?: return@mapNotNull null
            Presence(
                user = d.optString("name").substringAfterLast('/'),
                name = f.optJSONObject("nombre")?.optString("stringValue").orEmpty(),
                device = f.optJSONObject("equipo")?.optString("stringValue").orEmpty().ifBlank { "teléfono" },
                updated = f.optJSONObject("actualizado")?.optString("integerValue")?.toLongOrNull() ?: 0,
            )
        }.filter { it.recent }
    }
}

/** Texto para el administrador (Invitaciones). */
internal fun presenceLine(p: Presence?): String? {
    p ?: return null
    val where = when (p.device) { "tele" -> " (en la tele)"; "compu" -> " (en la compu)"; else -> "" }
    val mins = ((System.currentTimeMillis() - p.updated) / 60_000).toInt()
    return when {
        p.live -> "🟢 Usando la app ahora$where"
        p.recent -> "Usó la app hace ${mins.coerceAtLeast(1)} min$where"
        else -> null
    }
}

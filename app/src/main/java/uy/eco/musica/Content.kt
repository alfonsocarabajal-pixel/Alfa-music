package uy.eco.musica

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.Cloud.str

/**
 * Contenido que vive en Firebase y cambia sin actualizar la app: saludos, radios y fondos del widget.
 * Se guarda una copia en el teléfono (para usar sin internet y al abrir la app);
 * si no hay nada, se usa lo que trae la app.
 */
object Content {

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("contenido", Context.MODE_PRIVATE)

    /** Aplica lo guardado (rápido, al abrir la app). */
    fun applyCached(context: Context) {
        prefs(context).getString("saludos", null)?.let { runCatching { Greetings.remote = parseGreetings(it) } }
    }

    /** Fondos del widget para fechas especiales, desde Firebase (null si no hay). */
    fun cachedBackgrounds(context: Context): String? = prefs(context).getString("fondos", null)

    /** Fotos de paisajes para la tele (null si no hay). */
    fun cachedLandscapes(context: Context): String? = prefs(context).getString("paisajes", null)

    /** Radios guardadas desde Firebase (null si no hay). */
    fun cachedStations(context: Context): String? = prefs(context).getString("radios", null)

    /** Trae lo último de Firebase. Bloquea. */
    fun refresh(context: Context) {
        if (!Cloud.enabled) return
        val p = prefs(context)
        fetch("saludos")?.let { json ->
            runCatching { parseGreetings(json) }.onSuccess { Greetings.remote = it; p.edit().putString("saludos", json).apply() }
        }
        fetch("radios")?.let { json ->
            if (runCatching { JSONArray(json).length() > 0 }.getOrDefault(false)) {
                p.edit().putString("radios", json).apply()
                Stations.reset()
            }
        }
        fetch("paisajes")?.let { json ->
            if (runCatching { JSONArray(json).length() > 0 }.getOrDefault(false)) {
                p.edit().putString("paisajes", json).apply()
                Landscapes.reset()
            }
        }
        fetch("fondos")?.let { json ->
            if (runCatching { WidgetLook.parseDates(json).isNotEmpty() }.getOrDefault(false)) {
                p.edit().putString("fondos", json).apply()
                WidgetLook.reset()
                Widget.refresh(context)
            }
        }
    }

    private fun fetch(doc: String): String? = runCatching {
        JSONObject(Cloud.http("GET", "${Cloud.API}${Cloud.groupPath}/contenido/$doc"))
            .optJSONObject("fields")?.str("json")?.ifBlank { null }
    }.getOrNull()

    internal fun parseGreetings(json: String): Map<String, List<Greeting>> {
        val o = JSONObject(json)
        return o.keys().asSequence().associateWith { key ->
            val arr = o.getJSONArray(key)
            (0 until arr.length()).mapNotNull { i ->
                val g = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = g.optString("titulo").ifBlank { return@mapNotNull null }
                Greeting(title, g.optString("linea"), special = g.optBoolean("especial"))
            }
        }
    }
}

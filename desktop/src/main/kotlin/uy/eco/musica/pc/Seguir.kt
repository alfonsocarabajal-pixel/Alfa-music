package uy.eco.musica.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.api.Song

/** «Seguir escuchando»: las últimas playlists y radios que sonaron (como en el celular). */
data class Reciente(val type: String, val id: String, val name: String, val art: List<String>) {
    val isRadio get() = type == "radio"
}

object Recientes {
    private const val MAX = 8
    var list by mutableStateOf(load())
        private set

    private fun load(): List<Reciente> = runCatching {
        val arr = JSONArray(Store.get("seguir", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val a = o.optJSONArray("art") ?: JSONArray()
            Reciente(o.getString("tipo"), o.getString("id"), o.optString("nombre"), (0 until a.length()).map { a.getString(it) })
        }
    }.getOrDefault(emptyList())

    private fun add(r: Reciente) {
        list = (listOf(r) + list.filterNot { it.type == r.type && it.id == r.id }).take(MAX)
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("tipo", it.type).put("id", it.id).put("nombre", it.name).put("art", JSONArray(it.art))) }
        Store.put("seguir", arr.toString())
    }

    fun playlist(id: String, name: String, songs: List<Song>) =
        add(Reciente("pl", id, name, songs.mapNotNull { it.thumb }.distinct().take(4)))

    fun radio(st: Station) = add(Reciente("radio", st.id, st.name, listOfNotNull(st.logo)))
}

/** La fila de «Seguir escuchando» (arriba en la pestaña Música). */
@Composable
fun ContinueRow() {
    val list = Recientes.list
    if (list.isEmpty()) return
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf<String?>(null) }
    Column {
        Text("Seguir escuchando", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.type + it.id }) { r ->
                Column(
                    Modifier.width(132.dp).clip(RoundedCornerShape(12.dp)).clickable {
                        if (r.isRadio) {
                            val all = Stations.all()
                            val i = all.indexOfFirst { it.id == r.id }
                            if (i >= 0) Player.playStations(all, i) else Toast.show("Esa radio ya no está")
                        } else if (r.id.startsWith(Artistas.PREFIX) && loading == null) {
                            // Un disco (o un artista entero) de la pestaña Artistas.
                            loading = r.id
                            scope.launch {
                                if (!Artistas.loaded) Artistas.refresh()
                                loading = null
                                val key = r.id.removePrefix(Artistas.PREFIX)
                                val a = Artistas.list.firstOrNull { a -> key == "todo-" + a.id || a.discos.any { it.id == key } }
                                val d = a?.discos?.firstOrNull { it.id == key }
                                when {
                                    a != null && d != null -> Artistas.play(a, d)
                                    a != null -> Artistas.playAll(a)
                                    else -> Toast.show("Ese disco ya no está en tus artistas")
                                }
                            }
                        } else if (loading == null) {
                            loading = r.id
                            scope.launch {
                                val p = withContext(Dispatchers.IO) {
                                    runCatching { (Nube.listMine() + Nube.listOfficial()).firstOrNull { it.id == r.id } }.getOrNull()
                                }
                                loading = null
                                if (p == null || p.songs.isEmpty()) Toast.show("No se encontró la playlist «${r.name}»")
                                else Player.playList(p.name, p.songs, id = p.id)
                            }
                        }
                    }.padding(4.dp),
                ) {
                    Box(Modifier.size(124.dp).clip(RoundedCornerShape(if (r.isRadio) 62.dp else 10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                        if (r.art.size >= 4 && !r.isRadio) Column {
                            Row { Thumb(r.art[0], 62.dp, square = true); Thumb(r.art[1], 62.dp, square = true) }
                            Row { Thumb(r.art[2], 62.dp, square = true); Thumb(r.art[3], 62.dp, square = true) }
                        } else Thumb(r.art.firstOrNull(), if (r.isRadio) 90.dp else 124.dp)
                        if (loading == r.id) CircularProgressIndicator()
                    }
                    Text(r.name, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(when {
                        r.isRadio -> "Radio"
                        r.id.startsWith(Artistas.PREFIX + "todo-") -> "Artista"
                        r.id.startsWith(Artistas.PREFIX) -> "Disco"
                        else -> "Playlist"
                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

package uy.eco.musica.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.api.Song
import uy.eco.musica.pc.Nube.str

/*
 * Pestaña Artistas en la PC (igual que en el celular, y con los mismos datos en Firebase:
 * grupos/G/artistas/{usuario}_{artista}). Cada persona tiene sus artistas y elige los discos.
 */

data class Disco(val id: String, val title: String, val kind: String, val year: String, val art: String?, val songs: List<Song>)
data class ArtistaGuardado(val id: String, val name: String, val photo: String?, val discos: List<Disco>)
data class DiscoDisponible(val id: String, val title: String, val kind: String, val year: String, val art: String?)

object TipoDisco {
    val order = listOf("album", "vivo", "recopilatorio", "ep", "single")
    fun label(k: String) = when (k) { "vivo" -> "En vivo"; "recopilatorio" -> "Recopilatorios"; "ep" -> "EP"; "single" -> "Sencillos"; else -> "Álbumes" }
    fun one(k: String) = when (k) { "vivo" -> "En vivo"; "recopilatorio" -> "Recopilatorio"; "ep" -> "EP"; "single" -> "Sencillo"; else -> "Álbum" }
    fun checkedByDefault(k: String) = k == "album" || k == "vivo" || k == "recopilatorio"
    private val live = Regex("\\b(live|en vivo|ao vivo|unplugged|in concert|en concierto|desde el|live at|live in)\\b")
    private val best = Regex(
        "(greatest hits|grandes [eé]xitos|best of|lo mejor de|the collection|colecci[oó]n|anthology|antolog[ií]a|" +
            "essential|the very best|hits|singles|[eé]xitos|grandes canciones|gold\\b|lo esencial|\\bwith the\\b|\\bstuff\\b)"
    )
    fun classify(type: String, title: String): String {
        if (type == "single") return "single"
        if (type == "ep") return "ep"
        val t = title.lowercase()
        if (live.containsMatchIn(t)) return "vivo"
        if (best.containsMatchIn(t)) return "recopilatorio"
        return "album"
    }
}

object Artistas {
    const val PREFIX = "disco:"
    var list by mutableStateOf<List<ArtistaGuardado>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Pedido desde «Seguir escuchando». */
    var open by mutableStateOf<String?>(null)

    private val path get() = "${Nube.groupPath}/artistas"

    suspend fun refresh() {
        val r = withContext(Dispatchers.IO) { runCatching { load() } }
        r.onSuccess { list = it; error = null; loaded = true }.onFailure { error = "No se pudieron cargar tus artistas. Revisá la conexión." }
    }

    private fun load(): List<ArtistaGuardado> {
        if (Nube.userId.isBlank()) return emptyList()
        val q = JSONObject().put("structuredQuery", JSONObject()
            .put("from", JSONArray().put(JSONObject().put("collectionId", "artistas")))
            .put("where", JSONObject().put("fieldFilter", JSONObject()
                .put("field", JSONObject().put("fieldPath", "usuario")).put("op", "EQUAL").put("value", Nube.str(Nube.userId)))))
        val res = JSONArray(Nube.http("POST", "https://firestore.googleapis.com/v1/${Nube.groupPath}:runQuery", q.toString()))
        return (0 until res.length()).mapNotNull { i ->
            val f = res.optJSONObject(i)?.optJSONObject("document")?.optJSONObject("fields") ?: return@mapNotNull null
            runCatching {
                val arr = JSONArray(f.str("discos").ifBlank { "[]" })
                val discos = (0 until arr.length()).map { k ->
                    val d = arr.getJSONObject(k)
                    val s = d.optJSONArray("temas") ?: JSONArray()
                    Disco(d.getString("id"), d.optString("t"), d.optString("tipo", "album"), d.optString("anio"), d.optString("art").ifBlank { null },
                        (0 until s.length()).mapNotNull { songFromJson(s.getJSONObject(it)) })
                }
                ArtistaGuardado(f.str("artista"), f.str("nombre"), f.str("foto").ifBlank { null }, discos)
            }.getOrNull()
        }.sortedBy { it.name.lowercase() }
    }

    suspend fun save(a: ArtistaGuardado): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val arr = JSONArray()
            a.discos.forEach { d ->
                val s = JSONArray(); d.songs.forEach { s.put(it.toJson()) }
                arr.put(JSONObject().put("id", d.id).put("t", d.title).put("tipo", d.kind).put("anio", d.year).put("art", d.art ?: "").put("temas", s))
            }
            val fields = JSONObject()
                .put("usuario", Nube.str(Nube.userId)).put("artista", Nube.str(a.id)).put("nombre", Nube.str(a.name.take(120)))
                .put("foto", Nube.str((a.photo ?: "").take(600))).put("discos", Nube.str(arr.toString()))
                .put("actualizado", Nube.int(System.currentTimeMillis()))
            Nube.http("PATCH", "https://firestore.googleapis.com/v1/$path/${Nube.userId}_${a.id}", JSONObject().put("fields", fields).toString())
        }.isSuccess
    }.also { ok -> if (ok) list = (list.filterNot { it.id == a.id } + a).sortedBy { it.name.lowercase() } }

    suspend fun delete(a: ArtistaGuardado): Boolean = withContext(Dispatchers.IO) {
        runCatching { Nube.http("DELETE", "https://firestore.googleapis.com/v1/$path/${Nube.userId}_${a.id}") }.isSuccess
    }.also { ok -> if (ok) list = list.filterNot { it.id == a.id } }

    fun play(a: ArtistaGuardado, d: Disco, start: Int = 0, shuffled: Boolean = false) =
        Player.playList("${d.title} · ${a.name}", d.songs, start, shuffled, id = PREFIX + d.id)

    fun playAll(a: ArtistaGuardado) {
        val all = a.discos.sortedBy { it.year }.flatMap { it.songs }
        if (all.isNotEmpty()) Player.playList(a.name, all, shuffled = true, id = PREFIX + "todo-" + a.id)
    }

    // ── YouTube Music (motor) ──
    fun search(q: String) = Motor.impl.searchArtists(q).map { Triple(it["id"].orEmpty(), it["nombre"].orEmpty(), it["foto"]?.ifBlank { null }) }
        .filter { it.first.isNotBlank() }

    fun albums(id: String) = Motor.impl.artistAlbums(id).map {
        val t = it["titulo"].orEmpty()
        DiscoDisponible(it["id"].orEmpty(), t, TipoDisco.classify(it["tipo"].orEmpty(), t), it["anio"].orEmpty(), it["portada"]?.ifBlank { null })
    }.filter { it.id.isNotBlank() }

    fun songs(d: DiscoDisponible): List<Song> {
        val small = d.art?.replace(Regex("=w\\d+-h\\d+"), "=w226-h226")
        return Motor.impl.albumSongs(d.id).map { it.copy(thumb = small ?: it.thumb, art = d.art ?: it.art) }
    }
}

private fun discCount(n: Int) = if (n == 1) "1 disco" else "$n discos"

@Composable
fun ArtistasTab() {
    var artistId by remember { mutableStateOf<String?>(null) }
    var albumId by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    LaunchedEffect(Unit) { if (!Artistas.loaded) Artistas.refresh() }
    LaunchedEffect(Artistas.open, Artistas.list) {
        val want = Artistas.open ?: return@LaunchedEffect
        if (want.startsWith("todo-")) Artistas.list.firstOrNull { it.id == want.removePrefix("todo-") }?.let { artistId = it.id; albumId = null }
        else Artistas.list.firstOrNull { a -> a.discos.any { it.id == want } }?.let { artistId = it.id; albumId = want }
        if (Artistas.loaded) Artistas.open = null
    }
    val artist = artistId?.let { id -> Artistas.list.firstOrNull { it.id == id } }
    val album = albumId?.let { id -> artist?.discos?.firstOrNull { it.id == id } }
    when {
        adding != null -> {
            val existing = Artistas.list.firstOrNull { it.id == adding }
            val target = picked ?: existing?.let { Triple(it.id, it.name, it.photo) }
            if (target == null) ArtistSearch(onBack = { adding = null }, onPick = { picked = it })
            else AlbumPicker(target, existing, onBack = { if (existing != null) adding = null else picked = null }) { saved ->
                adding = null; picked = null; artistId = saved.id; albumId = null
                Toast.show("Listo: ${saved.name} con ${discCount(saved.discos.size)}")
            }
        }
        artist != null && album != null -> AlbumDetail(artist, album) { albumId = null }
        artist != null -> ArtistDetail(artist, onOpen = { albumId = it.id }, onAddAlbums = { adding = artist.id }) { artistId = null }
        else -> ArtistList(onOpen = { artistId = it.id }, onAdd = { adding = "" })
    }
}

@Composable
private fun Photo(url: String?, size: Int) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Text("🎤")
        if (url != null) Thumb(url, size.dp, square = true)
    }
}

@Composable
private fun Cover(url: String?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Text("💿")
        if (url != null) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) { Thumb(url, maxWidth, square = true) }
    }
}

@Composable
private fun ArtistList(onOpen: (ArtistaGuardado) -> Unit, onAdd: () -> Unit) {
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Tus artistas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onBackground)
                FilledTonalButton(onClick = onAdd) { Icon(Ico.Add, null); Text(" Agregar artista") }
            }
        }
        when {
            !Artistas.loaded && Artistas.error == null -> item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            Artistas.error != null && Artistas.list.isEmpty() -> item {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Artistas.error.orEmpty()); TextButton(onClick = { scope.launch { Artistas.refresh() } }) { Text("Reintentar") }
                }
            }
            Artistas.list.isEmpty() -> item {
                Text("Agregá tus artistas y elegí sus discos: se escuchan completos y en el orden original.",
                    Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> items(Artistas.list, key = { it.id }) { a ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(a) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Photo(a.photo, 56)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(a.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
                        Text(discCount(a.discos.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistDetail(a: ArtistaGuardado, onOpen: (Disco) -> Unit, onAddAlbums: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf(false) }
    LazyVerticalGrid(GridCells.Adaptive(170.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Ico.ArrowBack, "Volver", tint = MaterialTheme.colorScheme.onBackground) }
                Photo(a.photo, 96)
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Text(a.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Text(discCount(a.discos.size) + " · " + a.discos.sumOf { it.songs.size } + " temas", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = { Artistas.playAll(a) }) { Icon(Ico.Shuffle, null); Text(" Aleatorio") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onAddAlbums) { Icon(Ico.Add, null); Text(" Sumar discos") }
                IconButton(onClick = { removing = true }) { Icon(Ico.Delete, "Quitar artista", tint = MaterialTheme.colorScheme.onBackground) }
            }
        }
        TipoDisco.order.forEach { kind ->
            val group = a.discos.filter { it.kind == kind }.sortedByDescending { it.year }
            if (group.isEmpty()) return@forEach
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(TipoDisco.label(kind), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            items(group, key = { it.id }) { d ->
                Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { onOpen(d) }.padding(4.dp)) {
                    Cover(d.art, Modifier.fillMaxWidth().aspectRatio(1f))
                    Text(d.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp),
                        color = MaterialTheme.colorScheme.onBackground)
                    Text(listOf(d.year, "${d.songs.size} temas").filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("¿Quitar a ${a.name}?") },
        text = { Text("Se sacan sus ${discCount(a.discos.size)} de tu lista. Lo podés volver a agregar cuando quieras.") },
        confirmButton = { TextButton(onClick = { removing = false; scope.launch { if (Artistas.delete(a)) onBack() else Toast.show("No se pudo. Revisá la conexión.") } }) { Text("Quitar") } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun AlbumDetail(a: ArtistaGuardado, d: Disco, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Ico.ArrowBack, "Volver", tint = MaterialTheme.colorScheme.onBackground) }
                Cover(d.art, Modifier.size(160.dp))
                Column(Modifier.weight(1f).padding(start = 18.dp)) {
                    Text(TipoDisco.one(d.kind).uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(d.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Text(a.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(listOf(d.year, "${d.songs.size} temas", "${d.songs.sumOf { it.durationSec } / 60} min").filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { Artistas.play(a, d) }) { Icon(Ico.PlayArrow, null); Text(" Reproducir") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { Artistas.play(a, d, shuffled = true) }) { Icon(Ico.Shuffle, null); Text(" Aleatorio") }
                        if (Nube.enabled) IconButton(onClick = {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { runCatching { Nube.save(Playlist("", "${d.title} · ${a.name}".take(80), Acceso.name, 0, d.songs)) }.isSuccess }
                                Toast.show(if (ok) "Guardado en «Mis playlists»: ahí sí la podés cambiar" else "No se pudo. Revisá la conexión.")
                                Dialogs.playlistsVersion++
                            }
                        }) { Icon(Ico.Save, "Guardar como playlist", tint = MaterialTheme.colorScheme.onBackground) }
                        IconButton(onClick = { removing = true }) { Icon(Ico.Delete, "Quitar disco", tint = MaterialTheme.colorScheme.onBackground) }
                    }
                }
            }
            Text("Podés cambiar el orden en la cola mientras suena: el disco no cambia. Para guardar tu orden, usá 💾 (guardar como playlist).",
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        itemsIndexed(d.songs, key = { i, s -> "$i-${s.id}" }) { i, s ->
            val current = Player.current?.song?.id == s.id && Player.loadedName.startsWith(d.title)
            SongRow(null, "${i + 1}. ${s.title}", listOf(s.artist.takeIf { !it.equals(a.name, true) }.orEmpty(), formatTime(s.durationSec))
                .filter { it.isNotBlank() }.joinToString(" · "), current, onClick = { Artistas.play(a, d, start = i) }) {
                if (Nube.enabled) IconButton(onClick = { Dialogs.addTo = s }) { Icon(Ico.PlaylistAdd, "Agregar a playlist", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(onClick = { Player.enqueue(s) }) { Icon(Ico.Add, "Agregar a la cola", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("¿Quitar «${d.title}»?") },
        text = { Text("Se saca de los discos de ${a.name}. Lo podés volver a sumar con «Sumar discos».") },
        confirmButton = {
            TextButton(onClick = {
                removing = false
                scope.launch { if (Artistas.save(a.copy(discos = a.discos.filterNot { it.id == d.id }))) onBack() else Toast.show("No se pudo. Revisá la conexión.") }
            }) { Text("Quitar") }
        },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun ArtistSearch(onBack: () -> Unit, onPick: (Triple<String, String, String?>) -> Unit) {
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Triple<String, String, String?>>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun go() {
        val t = q.trim(); if (t.isBlank()) return
        loading = true; message = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Artistas.search(t) } }
            loading = false
            r.onSuccess { results = it; if (it.isEmpty()) message = "No encontré artistas con ese nombre." }
                .onFailure { results = emptyList(); message = "No se pudo conectar con YouTube Music. Probá de nuevo." }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Ico.ArrowBack, "Volver", tint = MaterialTheme.colorScheme.onBackground) }
            Text("Agregar artista", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(q, { q = it }, label = { Text("Nombre del artista") }, singleLine = true,
                modifier = Modifier.weight(1f).onKeyEvent { if (it.key == Key.Enter) { go(); true } else false })
            Spacer(Modifier.width(8.dp))
            Button(onClick = { go() }) { Icon(Ico.Search, null); Text(" Buscar") }
        }
        when {
            loading -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            message != null -> Text(message.orEmpty(), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(results, key = { it.first }) { r ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(r) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Photo(r.third, 52)
                        Text(r.second, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 14.dp), color = MaterialTheme.colorScheme.onBackground)
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumPicker(artist: Triple<String, String, String?>, existing: ArtistaGuardado?, onBack: () -> Unit, onDone: (ArtistaGuardado) -> Unit) {
    val scope = rememberCoroutineScope()
    var available by remember { mutableStateOf<List<DiscoDisponible>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val chosen = remember { mutableStateListOf<String>() }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val have = existing?.discos?.map { it.id }?.toSet().orEmpty()
    LaunchedEffect(artist.first) {
        withContext(Dispatchers.IO) { runCatching { Artistas.albums(artist.first) } }
            .onSuccess { l -> available = l; chosen.clear(); if (existing == null) chosen.addAll(l.filter { TipoDisco.checkedByDefault(it.kind) }.map { it.id }) }
            .onFailure { error = "No se pudo conectar con YouTube Music. Probá de nuevo." }
    }
    fun save() {
        val picks = available.orEmpty().filter { it.id in chosen && it.id !in have }
        if (picks.isEmpty()) return
        progress = 0 to picks.size
        scope.launch {
            val gate = Semaphore(3)
            var done = 0
            val loaded = picks.map { d ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        val songs = runCatching { Artistas.songs(d) }.getOrDefault(emptyList())
                        withContext(Dispatchers.Main) { done++; progress = done to picks.size }
                        if (songs.isEmpty()) null else Disco(d.id, d.title, d.kind, d.year, d.art, songs)
                    }
                }
            }.awaitAll().filterNotNull()
            progress = null
            if (loaded.isEmpty()) { error = "No se pudo abrir ningún disco. Probá de nuevo en un rato."; return@launch }
            val base = existing ?: ArtistaGuardado(artist.first, artist.second, artist.third, emptyList())
            val merged = base.copy(discos = base.discos + loaded)
            if (Artistas.save(merged)) onDone(merged) else error = "No se pudo guardar. Revisá la conexión."
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = progress == null) { Icon(Ico.ArrowBack, "Volver", tint = MaterialTheme.colorScheme.onBackground) }
            Photo(artist.third, 44)
            Column(Modifier.padding(start = 12.dp)) {
                Text(artist.second, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                Text(if (existing != null) "Sumar discos" else "Elegí los discos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val list = available
        when {
            error != null && list == null -> Text(error.orEmpty(), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
            list == null -> Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(); Text("Buscando sus discos…", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onBackground)
            }
            list.isEmpty() -> Text("No encontré discos de este artista en YouTube Music.", Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
            else -> {
                LazyColumn(Modifier.weight(1f)) {
                    TipoDisco.order.forEach { kind ->
                        val group = list.filter { it.kind == kind }
                        if (group.isEmpty()) return@forEach
                        item(key = "h-$kind") {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(TipoDisco.label(kind), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                val ids = group.map { it.id }.filter { it !in have }
                                val all = ids.isNotEmpty() && ids.all { it in chosen }
                                TextButton(onClick = { if (all) chosen.removeAll(ids) else chosen.addAll(ids.filter { it !in chosen }) }, enabled = ids.isNotEmpty() && progress == null) {
                                    Text(if (all) "Ninguno" else "Todos")
                                }
                            }
                        }
                        items(group, key = { it.id }) { d ->
                            val already = d.id in have
                            Row(Modifier.fillMaxWidth().clickable(enabled = !already && progress == null) { if (d.id in chosen) chosen.remove(d.id) else chosen.add(d.id) }
                                .padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(already || d.id in chosen, onCheckedChange = null, enabled = !already)
                                Cover(d.art, Modifier.size(52.dp))
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(d.title, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onBackground)
                                    Text(listOf(d.year, if (already) "ya está" else "").filter { it.isNotBlank() }.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        val p = progress
                        if (p != null) {
                            Text("Cargando los discos… ${p.first} de ${p.second}")
                            LinearProgressIndicator(progress = { if (p.second == 0) 0f else p.first / p.second.toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        } else {
                            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp)) }
                            val n = chosen.count { it !in have }
                            Button(onClick = { save() }, enabled = n > 0, modifier = Modifier.fillMaxWidth()) {
                                Text(if (n == 0) "Marcá los discos que querés" else "Agregar ${discCount(n)}")
                            }
                        }
                    }
                }
            }
        }
    }
}

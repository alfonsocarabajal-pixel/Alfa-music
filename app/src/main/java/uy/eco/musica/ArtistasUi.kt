package uy.eco.musica

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import uy.eco.musica.api.Song

/** La pestaña Artistas: lista → artista → disco, y agregar artistas o discos. */
@Composable
fun ArtistsScreen(
    state: ArtistasState,
    ui: PlayerUi,
    lists: SharedLists,
    onAdd: ((Song) -> Unit)?,
    notify: (String) -> Unit,
) {
    var artistId by rememberSaveable { mutableStateOf<String?>(null) }
    var albumId by rememberSaveable { mutableStateOf<String?>(null) }
    // Agregar: null = no; "" = buscar artista nuevo; un id = sumar discos a ese artista.
    var adding by rememberSaveable { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Triple<String, String, String?>?>(null) }

    LaunchedEffect(Cloud.userId) { if (!state.loaded) state.refresh() }
    // Desde «Seguir escuchando».
    LaunchedEffect(state.openAlbum, state.list) {
        val want = state.openAlbum ?: return@LaunchedEffect
        if (want.startsWith("todo-")) {
            state.list.firstOrNull { it.id == want.removePrefix("todo-") }?.let { adding = null; picked = null; artistId = it.id; albumId = null }
            if (state.loaded) state.openAlbum = null
            return@LaunchedEffect
        }
        state.findAlbum(want)?.let { (a, d) -> adding = null; picked = null; artistId = a.id; albumId = d.id; state.openAlbum = null }
            ?: run { if (state.loaded) { state.openAlbum = null; notify("Ese disco ya no está en tus artistas") } }
    }

    BackHandler(enabled = adding != null || artistId != null) {
        when {
            picked != null -> picked = null
            adding != null -> adding = null
            albumId != null -> albumId = null
            else -> artistId = null
        }
    }

    val artist = artistId?.let { id -> state.list.firstOrNull { it.id == id } }
    val album = albumId?.let { id -> artist?.discos?.firstOrNull { it.id == id } }

    when {
        adding != null -> {
            val existing = state.list.firstOrNull { it.id == adding }
            val target = picked ?: existing?.let { Triple(it.id, it.name, it.photo) }
            if (target == null) ArtistSearch(onBack = { adding = null }, onPick = { picked = it })
            else AlbumPicker(
                artist = target,
                existing = existing,
                state = state,
                onBack = { if (existing != null) adding = null else picked = null },
                onDone = { saved ->
                    adding = null; picked = null
                    artistId = saved.id; albumId = null
                    notify("Listo: ${saved.name} con ${saved.discos.size} discos")
                },
            )
        }
        artist != null && album != null -> AlbumDetail(artist, album, ui, lists, state, onAdd, notify, onBack = { albumId = null })
        artist != null -> ArtistDetail(artist, ui, state, notify,
            onOpen = { albumId = it.id }, onAddAlbums = { adding = artist.id }, onBack = { artistId = null })
        else -> ArtistList(state, onOpen = { artistId = it.id }, onAdd = { adding = "" })
    }
}

@Composable
private fun ArtistList(state: ArtistasState, onOpen: (ArtistaGuardado) -> Unit, onAdd: () -> Unit) {
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Tus artistas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = onAdd, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Agregar artista")
                }
            }
        }
        when {
            state.loading && state.list.isEmpty() -> item { Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            state.error != null && state.list.isEmpty() -> item {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(state.error.orEmpty(), textAlign = TextAlign.Center)
                    TextButton(onClick = { scope.launch { state.refresh() } }) { Text("Reintentar") }
                }
            }
            state.list.isEmpty() -> item {
                EmptyState(Icons.Default.Person, "Agregá tus artistas y elegí sus discos: se escuchan completos y en el orden original.")
            }
            else -> items(state.list, key = { it.id }) { a ->
                Row(
                    Modifier.fillMaxWidth().tvFocus().clickable { onOpen(a) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtistPhoto(a.photo, 56)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(a.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(discCount(a.discos.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun discCount(n: Int) = if (n == 1) "1 disco" else "$n discos"

@Composable
private fun ArtistPhoto(url: String?, size: Int) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        if (url != null) CoverImage(url, Modifier.fillMaxSize(), max = size * 3)
    }
}

@Composable
private fun ArtistDetail(
    a: ArtistaGuardado,
    ui: PlayerUi,
    state: ArtistasState,
    notify: (String) -> Unit,
    onOpen: (Disco) -> Unit,
    onAddAlbums: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf(false) }
    val groups = TipoDisco.order.mapNotNull { k ->
        a.discos.filter { it.kind == k }.sortedByDescending { it.year }.takeIf { it.isNotEmpty() }?.let { k to it }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth()) {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocus(CircleShape)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                }
                ArtistPhoto(a.photo, 128)
                Text(a.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                Text(discCount(a.discos.size) + " · " + a.discos.sumOf { it.songs.size } + " temas",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val all = a.discos.sortedBy { it.year }.flatMap { it.songs }
                        if (all.isNotEmpty()) ui.playPlaylist(Playlist(ArtistasState.PREFIX + "todo-" + a.id, a.name, a.name, 0, all, official = true), shuffled = true)
                    }, modifier = Modifier.tvFocus(RoundedCornerShape(50))) { Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Aleatorio") }
                    OutlinedButton(onClick = onAddAlbums, modifier = Modifier.tvFocus(RoundedCornerShape(50))) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Sumar discos") }
                    IconButton(onClick = { removing = true }, modifier = Modifier.tvFocus(CircleShape)) { Icon(Icons.Default.Delete, "Quitar artista") }
                }
            }
        }
        groups.forEach { (kind, discos) ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(TipoDisco.label(kind), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
            }
            items(discos, key = { it.id }) { d ->
                Column(Modifier.tvFocus(RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).clickable { onOpen(d) }.padding(4.dp)) {
                    AlbumCover(d.art, Modifier.fillMaxWidth().aspectRatio(1f))
                    Text(d.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    Text(listOf(d.year, "${d.songs.size} temas").filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("¿Quitar a ${a.name}?") },
        text = { Text("Se sacan sus ${discCount(a.discos.size)} de tu lista de artistas. Lo podés volver a agregar cuando quieras.") },
        confirmButton = {
            TextButton(onClick = {
                removing = false
                scope.launch { if (state.delete(a)) { onBack(); notify("Se quitó a ${a.name}") } else notify("No se pudo quitar. Revisá la conexión.") }
            }) { Text("Quitar") }
        },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun AlbumCover(url: String?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Album, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (url != null) CoverImage(url, Modifier.fillMaxSize(), max = 480)
    }
}

@Composable
private fun AlbumDetail(
    a: ArtistaGuardado,
    d: Disco,
    ui: PlayerUi,
    lists: SharedLists,
    state: ArtistasState,
    onAdd: ((Song) -> Unit)?,
    notify: (String) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val p = remember(a, d) { ArtistasState.asPlaylist(a, d) }
    var saving by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth()) {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocus(CircleShape)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                }
                AlbumCover(d.art, Modifier.size(220.dp))
                Text(d.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
                Text(a.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    listOf(TipoDisco.one(d.kind), d.year, "${d.songs.size} temas", "${d.durationSec / 60} min").filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { ui.playPlaylist(p) }, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                        Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Reproducir")
                    }
                    OutlinedButton(onClick = { ui.playPlaylist(p, shuffled = true) }, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                        Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Aleatorio")
                    }
                    if (Cloud.enabled) IconButton(onClick = { saving = true }, modifier = Modifier.tvFocus(CircleShape)) { Icon(Icons.Default.Save, "Guardar como playlist") }
                    IconButton(onClick = { removing = true }, modifier = Modifier.tvFocus(CircleShape)) { Icon(Icons.Default.Delete, "Quitar disco") }
                }
                Text(
                    "Podés cambiar el orden en la cola mientras suena: el disco no cambia. Para guardar tu orden, usá «Guardar como playlist».",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }
        itemsIndexed(d.songs, key = { i, s -> "$i-${s.id}" }) { i, s ->
            val isCurrent = ui.loadedId == p.id && ui.current?.mediaId == s.id
            SongRow(
                thumb = null,
                title = s.title,
                subtitle = listOf(s.artist.takeIf { !it.equals(a.name, true) }.orEmpty(), formatTime(s.durationSec)).filter { it.isNotBlank() }.joinToString(" · "),
                highlighted = isCurrent,
                onClick = { ui.playPlaylist(p, start = i) },
                art = {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                playing = if (isCurrent) ui.isPlaying else null,
            ) {
                if (onAdd != null) IconButton(onClick = { onAdd(s) }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Agregar a playlist") }
                IconButton(onClick = { ui.enqueue(s) }) { Icon(Icons.Default.Add, "Agregar a la cola") }
            }
        }
    }
    if (saving) {
        var name by remember { mutableStateOf("${d.title} · ${a.name}".take(80)) }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) saving = false },
            title = { Text("Guardar como playlist") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it.take(80) }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Queda como una playlist tuya: ahí sí podés cambiar el orden, sacar o agregar temas.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !busy, onClick = {
                    busy = true
                    scope.launch {
                        val saved = lists.save(Playlist("", name.trim(), Cloud.userName, 0, d.songs))
                        busy = false
                        if (saved == null) notify("No se pudo guardar. Revisá la conexión.")
                        else { saving = false; notify("Playlist «${saved.name}» guardada") }
                    }
                }) { Text(if (busy) "Guardando…" else "Guardar") }
            },
            dismissButton = { TextButton(onClick = { saving = false }, enabled = !busy) { Text("Cancelar") } },
        )
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("¿Quitar «${d.title}»?") },
        text = { Text("Se saca de los discos de ${a.name}. Lo podés volver a sumar con «Sumar discos».") },
        confirmButton = {
            TextButton(onClick = {
                removing = false
                scope.launch {
                    val ok = state.save(a.copy(discos = a.discos.filterNot { it.id == d.id }))
                    if (ok) { onBack(); notify("Se quitó «${d.title}»") } else notify("No se pudo quitar. Revisá la conexión.")
                }
            }) { Text("Quitar") }
        },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancelar") } },
    )
}

/** Buscar un artista para agregarlo. */
@Composable
private fun ArtistSearch(onBack: () -> Unit, onPick: (Triple<String, String, String?>) -> Unit) {
    val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Triple<String, String, String?>>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun go() {
        val text = q.trim()
        if (text.isBlank()) return
        loading = true; message = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { ArtistasRepo.search(text) } }
            loading = false
            r.onSuccess { results = it; if (it.isEmpty()) message = "No encontré artistas con ese nombre." }
                .onFailure { results = emptyList(); message = ArtistasRepo.friendly(it) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.tvFocus(CircleShape)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
            Text("Agregar artista", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        OutlinedTextField(
            value = q, onValueChange = { q = it },
            label = { Text("Nombre del artista") },
            singleLine = true,
            trailingIcon = { IconButton(onClick = { go() }) { Icon(Icons.Default.Search, "Buscar") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { go() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        when {
            loading -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            message != null -> Text(message.orEmpty(), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
                items(results, key = { it.first }) { r ->
                    Row(Modifier.fillMaxWidth().tvFocus().clickable { onPick(r) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        ArtistPhoto(r.third, 52)
                        Text(r.second, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 14.dp))
                    }
                }
            }
        }
    }
}

/** Elegir qué discos agregar (para un artista nuevo o para sumar a uno que ya está). */
@Composable
private fun AlbumPicker(
    artist: Triple<String, String, String?>,
    existing: ArtistaGuardado?,
    state: ArtistasState,
    onBack: () -> Unit,
    onDone: (ArtistaGuardado) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var available by remember { mutableStateOf<List<DiscoDisponible>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val chosen = remember { mutableStateListOf<String>() }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val have = existing?.discos?.map { it.id }?.toSet().orEmpty()

    LaunchedEffect(artist.first) {
        val r = withContext(Dispatchers.IO) { runCatching { ArtistasRepo.albums(artist.first) } }
        r.onSuccess { list ->
            available = list
            chosen.clear()
            // Para un artista nuevo vienen marcados álbumes, en vivo y recopilatorios.
            if (existing == null) chosen.addAll(list.filter { TipoDisco.checkedByDefault(it.kind) }.map { it.id })
        }.onFailure { error = ArtistasRepo.friendly(it) }
    }

    fun save() {
        val list = available ?: return
        val picks = list.filter { it.id in chosen && it.id !in have }
        if (picks.isEmpty()) return
        progress = 0 to picks.size
        scope.launch {
            val gate = Semaphore(3)
            var done = 0
            val loaded = picks.map { d ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        val songs = runCatching { ArtistasRepo.songs(d) }.getOrDefault(emptyList())
                        withContext(Dispatchers.Main) { done++; progress = done to picks.size }
                        if (songs.isEmpty()) null else Disco(d.id, d.title, d.kind, d.year, d.art, songs)
                    }
                }
            }.awaitAll().filterNotNull()
            val failed = picks.size - loaded.size
            val base = existing ?: ArtistaGuardado(artist.first, artist.second, artist.third, emptyList(), 0)
            val merged = base.copy(discos = base.discos + loaded)
            progress = null
            if (loaded.isEmpty()) { error = "No se pudo abrir ningún disco. Probá de nuevo en un rato."; return@launch }
            if (state.save(merged)) {
                if (failed > 0) error = null
                onDone(merged)
            } else error = "No se pudo guardar. Revisá la conexión."
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = progress == null, modifier = Modifier.tvFocus(CircleShape)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
            ArtistPhoto(artist.third, 40)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(artist.second, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (existing != null) "Sumar discos" else "Elegí los discos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val list = available
        when {
            error != null && list == null -> Text(error.orEmpty(), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
            list == null -> Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(); Text("Buscando sus discos…", Modifier.padding(top = 12.dp))
            }
            list.isEmpty() -> Text("No encontré discos de este artista en YouTube Music.", Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
            else -> {
                LazyColumn(Modifier.weight(1f)) {
                    TipoDisco.order.forEach { kind ->
                        val group = list.filter { it.kind == kind }
                        if (group.isEmpty()) return@forEach
                        item(key = "h-$kind") {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(TipoDisco.label(kind), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                val ids = group.map { it.id }.filter { it !in have }
                                val all = ids.isNotEmpty() && ids.all { it in chosen }
                                TextButton(onClick = { if (all) chosen.removeAll(ids) else chosen.addAll(ids.filter { it !in chosen }) }, enabled = ids.isNotEmpty() && progress == null) {
                                    Text(if (all) "Ninguno" else "Todos")
                                }
                            }
                        }
                        items(group, key = { it.id }) { d ->
                            val already = d.id in have
                            val on = already || d.id in chosen
                            Row(
                                Modifier.fillMaxWidth().tvFocus()
                                    .clickable(enabled = !already && progress == null) { if (d.id in chosen) chosen.remove(d.id) else chosen.add(d.id) }
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = on, onCheckedChange = null, enabled = !already)
                                AlbumCover(d.art, Modifier.size(52.dp))
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(d.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
                            Text("Cargando los discos… ${p.first} de ${p.second}", style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(progress = { if (p.second == 0) 0f else p.first / p.second.toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        } else {
                            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp)) }
                            val n = chosen.count { it !in have }
                            Button(onClick = { save() }, enabled = n > 0, modifier = Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(50))) {
                                Text(if (n == 0) "Marcá los discos que querés" else "Agregar ${discCount(n)}")
                            }
                        }
                    }
                }
            }
        }
    }
}

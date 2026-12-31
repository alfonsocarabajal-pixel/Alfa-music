package uy.eco.musica.pc

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.eco.musica.api.Song

fun formatTime(seconds: Long): String = if (seconds <= 0) "0:00" else "%d:%02d".format(seconds / 60, seconds % 60)

/** Mensajes cortos abajo (como en el celular). */
object Toast {
    var text by mutableStateOf<String?>(null)
    fun show(t: String) { text = t }
}

@Composable
fun App() {
    var activated by remember { mutableStateOf(Acceso.activated) }
    var revoked by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activated) {
        if (activated) {
            val ok = withContext(Dispatchers.IO) { Acceso.stillValid() }
            if (!ok) {
                Acceso.logout()
                Player.engine.stop()
                revoked = "Tu acceso fue revocado o el código ya no es válido."
                activated = false
            }
        }
    }

    AlfaTheme {
        Box(Modifier.fillMaxSize()) {
            if (!activated) ActivationScreen(revoked) { revoked = null; activated = true }
            else if (Look.retro) RetroScreen()
            else MainScreen()
            // Efectos al ritmo de la música, encima de todo.
            if (activated && Fx.open) PcEffects()
            // «Hay una versión nueva → Actualizar».
            UpdateBanner(Modifier.align(Alignment.TopCenter))
            if (activated) PcDialogs()
        }
    }
}

@Composable
private fun ActivationScreen(notice: String?, onDone: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(notice) }
    val scope = rememberCoroutineScope()
    AppBackground {
        Column(
            Modifier.align(Alignment.Center).widthIn(max = 420.dp).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Alfa Music", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            Text("Escribí el mismo código de invitación que usás en el celular.", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(code, { code = it; error = null }, singleLine = true, placeholder = { Text("Código, por ejemplo LUNA27") }, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp), textAlign = TextAlign.Center) }
            Spacer(Modifier.height(16.dp))
            Button(enabled = code.isNotBlank() && !busy, onClick = {
                busy = true
                scope.launch {
                    when (val r = withContext(Dispatchers.IO) { Acceso.activate(code) }) {
                        Acceso.Result.Ok -> onDone()
                        is Acceso.Result.Rejected -> error = r.message
                        Acceso.Result.Offline -> error = "Sin conexión. Revisá internet y probá de nuevo."
                    }
                    busy = false
                }
            }) { Text(if (busy) "Activando…" else "Entrar") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MainScreen() {
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showResults by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var lastSearched by remember { mutableStateOf("") }
    var recent by remember { mutableStateOf(Store.get("busquedas").split("\n").filter { it.isNotBlank() }) }
    var nowPlaying by remember { mutableStateOf(false) }
    var showPrefs by remember { mutableStateOf(false) }
    var saveQueue by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2 || q.equals(lastSearched, true)) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250)
        suggestions = withContext(Dispatchers.IO) { runCatching { Motor.impl.suggestions(q) }.getOrDefault(emptyList()) }.take(8)
    }

    fun search(text: String = query) {
        val q = text.trim()
        if (q.isEmpty()) return
        query = q; lastSearched = q; suggestions = emptyList(); showResults = true; tab = 0; loading = true; message = null
        recent = (listOf(q) + recent.filterNot { it.equals(q, true) }).take(8)
        Store.put("busquedas", recent.joinToString("\n"))
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Motor.impl.search(q) } }
            loading = false
            r.onSuccess { results = it; if (it.isEmpty()) message = "Sin resultados" }
                .onFailure { results = emptyList(); message = "No se pudo buscar. Revisá la conexión." }
        }
    }

    AppBackground {
        Column(Modifier.fillMaxSize()) {
            // Arriba: buscador, pestañas y la ruedita.
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Alfa Music", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(20.dp))
                Box(Modifier.weight(1f)) {
                    OutlinedTextField(
                        query, { query = it }, singleLine = true,
                        placeholder = { Text("Canciones o artistas") },
                        leadingIcon = { Icon(Ico.Search, null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) IconButton(onClick = { query = ""; lastSearched = ""; showResults = false }) { Icon(Ico.Close, "Borrar") }
                        },
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth().onKeyEvent { if (it.key == Key.Enter) { search(); true } else false },
                    )
                    DropdownMenu(expanded = suggestions.isNotEmpty(), onDismissRequest = { suggestions = emptyList() }) {
                        suggestions.forEach { s -> DropdownMenuItem(text = { Text(s) }, onClick = { search(s) }) }
                    }
                }
                TvButton()
                IconButton(onClick = { showPrefs = true }) { Icon(Ico.Settings, "Preferencias", tint = MaterialTheme.colorScheme.onBackground) }
            }
            // Pestañas en el orden en que se ven (el número es el de cada una: 4 = Artistas).
            val tabs = listOf(0 to "Música", 1 to "Playlists", 4 to "Artistas", 2 to "Radios", 3 to "Karaoke")
            TabRow(selectedTabIndex = tabs.indexOfFirst { it.first == tab }.coerceAtLeast(0), containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onBackground, divider = {}) {
                tabs.forEach { (i, label) ->
                    Tab(selected = tab == i, onClick = { if (i == 0 && tab == 0) showResults = false; tab = i }, text = { Text(label) })
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    1 -> PlaylistsTab()
                    2 -> RadiosTab()
                    3 -> KaraokeTab()
                    4 -> ArtistasTab()
                    else -> if (showResults || loading) ResultsList(loading, results, message, onBack = { showResults = false })
                    else Column(Modifier.fillMaxSize()) {
                        // Arriba: «Seguir escuchando», lo que pasa la radio y la música que quedó en pausa.
                        ContinueRow()
                        OnAirCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        PausedMusicCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        Box(Modifier.weight(1f)) {
                            if (Player.queue.isNotEmpty()) QueueList(onSave = { saveQueue = true })
                            else RecentList(recent, onPick = { search(it) }, onClear = { recent = emptyList(); Store.remove("busquedas") })
                        }
                    }
                }
            }
            if (Tele.target != null) TvBar()
            else if (Player.current != null) PlayerBar(onOpen = { nowPlaying = true })
        }
        if (nowPlaying) NowPlaying(onClose = { nowPlaying = false })
        Toast.text?.let { t ->
            LaunchedEffect(t) { delay(2500); Toast.text = null }
            Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 100.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.inverseSurface) {
                Text(t, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.inverseOnSurface)
            }
        }
    }
    if (showPrefs) PrefsDialog { showPrefs = false }
    if (OnAir.dialog) IdentifyDialog { OnAir.dialog = false }
    if (saveQueue) SaveQueueDialog { saveQueue = false }
}

@Composable
fun SongRow(thumb: String?, title: String, subtitle: String, highlighted: Boolean, onClick: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (highlighted) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(thumb, 48.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium,
                color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground)
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
}

@Composable
private fun ResultsList(loading: Boolean, results: List<Song>, message: String?, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        when {
            loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            results.isEmpty() -> Text(message.orEmpty(), Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> LazyColumn(Modifier.fillMaxSize()) {
                if (Player.queue.isNotEmpty()) item {
                    AssistChip(onClick = onBack, label = { Text("Volver a la cola (${Player.queue.size})") },
                        leadingIcon = { Icon(Ico.ArrowBack, null) }, modifier = Modifier.padding(start = 12.dp, top = 4.dp))
                }
                items(results, key = { it.id }) { s ->
                    SongRow(s.thumb, s.title, listOf(s.artist, formatTime(s.durationSec)).filter { it.isNotBlank() }.joinToString(" · "),
                        Player.current?.song?.id == s.id, onClick = { Player.playNow(s) }) {
                        IconButton(onClick = { Dialogs.addTo = s }) { Icon(Ico.PlaylistAdd, "Agregar a una playlist") }
                        IconButton(onClick = { Player.enqueue(s); Toast.show("Agregada a la cola") }) { Icon(Ico.Add, "Agregar a la cola") }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueList(onSave: () -> Unit) {
    val listState = rememberLazyListState()
    // Mientras se arrastra se usa una copia, para que la lista se acomode al instante.
    var dragKey by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var items by remember { mutableStateOf(Player.queue) }
    val q = if (dragKey != null) items else Player.queue
    fun onDrag(dy: Float) {
        val key = dragKey ?: return
        dragOffset += dy
        val info = listState.layoutInfo.visibleItemsInfo
        val cur = info.firstOrNull { it.key == key } ?: return
        val center = cur.offset + dragOffset + cur.size / 2f
        val target = info.firstOrNull { it.key != key && it.key is Long && center.toInt() in it.offset until it.offset + it.size } ?: return
        val from = items.indexOfFirst { it.key == key }
        val to = items.indexOfFirst { it.key == target.key }
        if (from < 0 || to < 0) return
        items = items.toMutableList().apply { add(to, removeAt(from)) }
        dragOffset += cur.offset - target.offset
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item(key = "cabecera") {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Player.loadedName.ifBlank { "Tu cola" }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                    Text("${q.size} canciones" + (if (Player.shuffle) " · Aleatorio" else "") + " · arrastrá un tema para moverlo",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!Player.stationsMode && Nube.enabled) IconButton(onClick = onSave) { Icon(Ico.Save, "Guardar como playlist", tint = MaterialTheme.colorScheme.onBackground) }
                if (!Player.stationsMode) IconButton(onClick = { Player.toggleShuffle() }) {
                    Icon(Ico.Shuffle, "Aleatorio", tint = if (Player.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val firstSuggestion = q.indexOfFirst { it.suggestion }
        itemsIndexed(q, key = { _, it -> it.key }) { i, item ->
            val dragging = dragKey == item.key
            Column(
                (if (dragging) Modifier.zIndex(1f).graphicsLayer { translationY = dragOffset; shadowElevation = 16f; scaleX = 1.01f; scaleY = 1.01f }
                else Modifier.animateItem())
                    .then(if (!Player.stationsMode) Modifier.pointerInput(item.key) {
                        // Hacer clic y arrastrar mueve el tema; un clic sin mover lo reproduce.
                        detectDragGestures(
                            onDragStart = { items = Player.queue; dragOffset = 0f; dragKey = item.key },
                            onDrag = { change, amount -> change.consume(); onDrag(amount.y) },
                            onDragEnd = {
                                val from = Player.queue.indexOfFirst { it.key == item.key }
                                val to = items.indexOfFirst { it.key == item.key }
                                dragKey = null; dragOffset = 0f
                                if (from >= 0 && to >= 0) Player.move(from, to)
                            },
                            onDragCancel = { dragKey = null; dragOffset = 0f },
                        )
                    } else Modifier)
            ) {
                if (i == firstSuggestion && dragKey == null) Text("Sugerencias de la radio", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                val idx = Player.queue.indexOfFirst { it.key == item.key }
                SongRow(item.song.thumb, item.song.title, item.song.artist + if (item.suggestion) " · Sugerencia" else "",
                    idx == Player.index || dragging, onClick = { if (idx >= 0) Player.playAt(idx) }) {
                    if (item.station == null) IconButton(onClick = { Dialogs.addTo = item.song }) {
                        Icon(Ico.PlaylistAdd, "Agregar a una playlist", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (idx != Player.index) IconButton(onClick = { Player.remove(idx) }) { Icon(Ico.Close, "Quitar", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

@Composable
private fun RecentList(recent: List<String>, onPick: (String) -> Unit, onClear: () -> Unit) {
    if (recent.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Buscá una canción o un artista", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Últimas búsquedas", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground)
                TextButton(onClick = onClear) { Text("Borrar") }
            }
        }
        items(recent) { q ->
            Row(Modifier.fillMaxWidth().clickable { onPick(q) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Ico.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(q, Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.onBackground)
            }
        }
    }
}

// ── Playlists ──

@Composable
private fun PlaylistsTab() {
    var mine by remember { mutableStateOf<List<Playlist>?>(null) }
    var official by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var open by remember { mutableStateOf<Playlist?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Dialogs.playlistsVersion) {
        withContext(Dispatchers.IO) {
            runCatching { mine = Nube.listMine(); official = Nube.listOfficial() }.onFailure { error = "No se pudieron cargar las playlists. Revisá la conexión." }
        }
    }
    val p = open
    if (p != null) {
        // Si se cambió (nombre, temas), se muestra la versión nueva.
        val fresh = (mine.orEmpty() + official).firstOrNull { it.id == p.id } ?: p
        PlaylistDetail(fresh) { open = null }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        error?.let { e -> item { Text(e, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
        if (mine == null && error == null) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        item { Header("Mis playlists") }
        if (mine?.isEmpty() == true) item { Text("Todavía no tenés playlists. Armá la cola y guardala con el botón 💾.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(mine.orEmpty(), key = { "m" + it.id }) { pl -> PlaylistRow(pl) { open = pl } }
        if (official.isNotEmpty()) {
            item { Header("De Alfa Music") }
            items(official, key = { "o" + it.id }) { pl -> PlaylistRow(pl) { open = pl } }
        }
    }
}

@Composable
private fun Header(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp))

@Composable
private fun PlaylistRow(p: Playlist, onClick: () -> Unit) {
    val shared = p.members.size > 1
    SongRow(p.songs.firstOrNull()?.thumb, p.name,
        "${p.songs.size} canciones" + (if (p.author.isNotBlank() && !p.official) " · de ${p.author}" else "") + if (shared) " · compartida" else "",
        Player.loadedName == p.name, onClick)
}

@Composable
private fun PlaylistDetail(p: Playlist, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val isOwner = !p.official && p.owner == Nube.userId
    val canEdit = !p.official && (isOwner || Nube.userId in p.editors)
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    fun update(block: () -> Unit, okText: String) = scope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching { block() }.isSuccess }
        Toast.show(if (ok) okText else "No se pudo. Revisá la conexión.")
        Dialogs.playlistsVersion++
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Ico.ArrowBack, "Volver", tint = MaterialTheme.colorScheme.onBackground) }
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                    Text("${p.songs.size} canciones" + (if (p.author.isNotBlank() && !p.official) " · de ${p.author}" else "") +
                        (if (p.members.size > 1) " · compartida" else ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = { Player.playList(p.name, p.songs, id = p.id) }, enabled = p.songs.isNotEmpty()) { Icon(Ico.PlayArrow, null); Text(" Reproducir") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { Player.playList(p.name, p.songs, shuffled = true, id = p.id) }, enabled = p.songs.isNotEmpty()) { Icon(Ico.Shuffle, null); Text(" Aleatorio") }
                Spacer(Modifier.width(4.dp))
                if (isOwner) {
                    IconButton(onClick = { Dialogs.share = p }) { Icon(Ico.PersonAdd, "Compartir", tint = MaterialTheme.colorScheme.onBackground) }
                    IconButton(onClick = { renaming = true }) { Icon(Ico.Edit, "Cambiar nombre", tint = MaterialTheme.colorScheme.onBackground) }
                    IconButton(onClick = { deleting = true }) { Icon(Ico.Delete, "Borrar playlist", tint = MaterialTheme.colorScheme.onBackground) }
                } else {
                    // De Alfa Music o de otra persona: se puede guardar una copia propia.
                    IconButton(onClick = {
                        update({ Nube.save(Playlist("", p.name, Acceso.name, 0, p.songs)) }, "Copia guardada en «Mis playlists»")
                    }) { Icon(Ico.ContentCopy, "Guardar una copia para mí", tint = MaterialTheme.colorScheme.onBackground) }
                    if (!p.official) IconButton(onClick = {
                        update({ Nube.setAccess(p.id, p.members - Nube.userId, p.editors - Nube.userId) }, "Quitada de tu lista")
                        onBack()
                    }) { Icon(Ico.ExitToApp, "Quitar de mi lista", tint = MaterialTheme.colorScheme.onBackground) }
                }
            }
        }
        itemsIndexed(p.songs) { i, s ->
            SongRow(s.thumb, s.title, s.artist, Player.current?.song?.id == s.id, onClick = { Player.playList(p.name, p.songs, start = i, id = p.id) }) {
                IconButton(onClick = { Dialogs.addTo = s }) { Icon(Ico.PlaylistAdd, "Agregar a otra playlist", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (canEdit) IconButton(onClick = {
                    update({ val f = Nube.get(p.id) ?: p; Nube.save(f.copy(songs = f.songs.filterIndexed { k, x -> !(x.id == s.id && (f.songs.size != p.songs.size || k == i)) })) },
                        "Quitada de «${p.name}»")
                }) { Icon(Ico.Close, "Sacar de la playlist", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    if (renaming) {
        var name by remember { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Cambiar el nombre") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                renaming = false
                update({ val f = Nube.get(p.id) ?: p; Nube.save(f.copy(name = name.trim())) }, "Nombre cambiado")
            }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancelar") } },
        )
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("¿Borrar «${p.name}»?") },
        text = { Text(if (p.members.size > 1) "Está compartida: también desaparece para los demás." else "No se puede deshacer.") },
        confirmButton = { TextButton(onClick = { deleting = false; update({ Nube.delete(p.id) }, "Playlist borrada"); onBack() }) { Text("Borrar") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun SaveQueueDialog(onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(Player.loadedName) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Guardar la cola como playlist") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Nombre") }) },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !busy, onClick = {
                busy = true
                scope.launch {
                    val songs = Player.queue.filter { it.station == null && it.karaokeQuery == null && (!it.suggestion || Player.queue.indexOf(it) <= Player.index) }.map { it.song }
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { Nube.save(Playlist("", name.trim(), Acceso.name, 0, songs)) }.isSuccess
                    }
                    Toast.show(if (ok) "Playlist «${name.trim()}» guardada" else "No se pudo guardar. Revisá la conexión.")
                    onDismiss()
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ── Radios ──

@Composable
private fun RadiosTab() {
    var list by remember { mutableStateOf<List<Station>?>(null) }
    LaunchedEffect(Unit) { list = withContext(Dispatchers.IO) { Stations.all() } }
    val all = list ?: run { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    var band by remember { mutableStateOf("") } // "" todas, "AM"/"FM" Uruguay, "AR" Argentina
    val l = when (band) {
        "" -> all
        "AR" -> all.filter { it.country == "AR" }
        else -> all.filter { it.band == band && it.country == "UY" }
    }
    Column(Modifier.fillMaxSize()) {
    Row(Modifier.padding(start = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("" to "Todas", "AM" to "AM", "FM" to "FM", "AR" to "AR").forEach { (v, t) ->
            FilterChip(selected = band == v, onClick = { band = v }, label = { Text(t) })
        }
    }
    OnAirCard(Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    LazyVerticalGrid(GridCells.Adaptive(220.dp), Modifier.fillMaxSize().padding(8.dp)) {
        items(l, key = { it.id }) { st ->
            val playing = Player.current?.station?.id == st.id
            Row(
                Modifier.padding(6.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (playing) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { Player.playStations(l, l.indexOf(st)) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Thumb(st.logo, 44.dp)
                Column(Modifier.padding(start = 10.dp)) {
                    Text(st.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium,
                        color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    Text(st.dial, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    }
}

// ── Reproductor de abajo ──

@Composable
private fun PlayerBar(onOpen: () -> Unit) {
    val item = Player.current ?: return
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(item.key) {
        while (true) { if (!dragging) pos = Player.engine.positionMs; dur = Player.engine.durationMs; delay(250) }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically) {
                Thumb(item.song.thumb, 52.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(item.song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    val onAir = if (item.station != null) OnAir.title else null
                    Text(onAir?.let { "🎵 $it" } ?: item.song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = if (onAir != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1.4f), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { Player.toggleShuffle() }, enabled = !Player.stationsMode) {
                        Icon(Ico.Shuffle, "Aleatorio", tint = if (Player.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { Player.previous() }) { Icon(Ico.SkipPrevious, "Anterior", tint = MaterialTheme.colorScheme.onSurface) }
                    Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { Player.toggle() }, contentAlignment = Alignment.Center) {
                        if (Player.buffering) CircularProgressIndicator(Modifier.size(22.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                        else Icon(if (Player.playing) Ico.Pause else Ico.PlayArrow, if (Player.playing) "Pausa" else "Reproducir", tint = MaterialTheme.colorScheme.onPrimary)
                    }
                    IconButton(onClick = { Player.next() }) { Icon(Ico.SkipNext, "Siguiente", tint = MaterialTheme.colorScheme.onSurface) }
                }
                if (item.station == null && dur > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime((if (dragging) (drag * dur).toLong() else pos) / 1000), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = if (dragging) drag else (pos.toFloat() / dur).coerceIn(0f, 1f),
                        onValueChange = { dragging = true; drag = it },
                        onValueChangeFinished = { Player.seek((drag * dur).toLong()); pos = (drag * dur).toLong(); dragging = false },
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp).height(24.dp),
                    )
                    Text(formatTime(dur / 1000), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text(if (item.station != null) "En vivo" else " ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                var vol by remember { mutableFloatStateOf(Player.volume) }
                if (item.station == null) {
                    IconButton(onClick = { Dialogs.addTo = item.song }) {
                        Icon(Ico.PlaylistAdd, "Agregar a una playlist", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (Nube.enabled) IconButton(onClick = { Dialogs.dedicate = item.song }) {
                        Icon(Ico.CardGiftcard, "Dedicar", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (item.station != null) TextButton(onClick = { OnAir.dialog = true }) { Text("¿Qué tema es?") }
                IconButton(onClick = { Fx.open = true }) {
                    Icon(Ico.AutoAwesome, "Efectos", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Ico.VolumeUp, "Volumen", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(vol, { vol = it; Player.volume = it }, Modifier.width(140.dp).padding(start = 8.dp))
            }
        }
    }
}

// ── Preferencias ──

@Composable
fun PrefsDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Preferencias") },
        text = {
            Column {
                if (Nube.enabled) androidx.compose.material3.FilledTonalButton(onClick = { onDismiss(); Dialogs.history = true },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) { Text("🎁 Dedicatorias") }
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Skin retro", style = MaterialTheme.typography.bodyLarge)
                        Text("Como los reproductores de compu de los 90", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(Look.retro, { Look.chooseRetro(it) })
                }
                Text("Cómo se ve la app", style = MaterialTheme.typography.titleSmall)
                ThemeMode.entries.forEach { m ->
                    Row(Modifier.fillMaxWidth().clickable { Look.chooseMode(m) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(Look.mode == m, { Look.chooseMode(m) })
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(m.title, style = MaterialTheme.typography.bodyLarge)
                            Text(m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (m == ThemeMode.NORMAL && Look.mode == ThemeMode.NORMAL) Column(Modifier.padding(start = 48.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Palette.entries.chunked(4).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { p ->
                                    val chosen = Look.palette == p
                                    Box(
                                        Modifier.size(32.dp).clip(CircleShape)
                                            .background(if (p.glow.isNotEmpty()) Brush.linearGradient(p.glow) else SolidColor(p.bg))
                                            .border(if (chosen) 3.dp else 1.dp, if (chosen) p.primary else p.high, CircleShape)
                                            .clickable { Look.choosePalette(p) },
                                        contentAlignment = Alignment.Center,
                                    ) { Box(Modifier.size(12.dp).clip(CircleShape).background(p.primary)) }
                                }
                            }
                        }
                        Text(Look.palette.title + if (Look.palette.animated) " · se mueve" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Alfa Music para PC · versión ${Config.VERSION}" + if (Acceso.name.isNotBlank()) " · ${Acceso.name}" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(PcUpdater.status.ifBlank { " " }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (PcUpdater.ready != null) TextButton(onClick = { PcUpdater.install() }) { Text("Actualizar") }
                    else TextButton(onClick = { PcUpdater.checkInBackground() }, enabled = PcUpdater.downloading == null) { Text("Buscar actualizaciones") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
    )
}

// ── Sonando ahora ──

@Composable
private fun NowPlaying(onClose: () -> Unit) {
    val item = Player.current ?: run { onClose(); return }
    Box(Modifier.fillMaxSize().clickable(enabled = false) {}) {
        BlurredArt(item.song.thumb, Modifier.fillMaxSize(), 0.5f)
        Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth()) {
                IconButton(onClick = onClose) { Icon(Ico.Close, "Cerrar", tint = Color.White) }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Ico.QueueMusic, "Cola", tint = Color.White) }
            }
            Spacer(Modifier.weight(0.3f))
            Thumb(item.song.art ?: item.song.thumb, 360.dp)
            Spacer(Modifier.height(24.dp))
            Text(item.song.title, style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2)
            Text(item.song.artist, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.75f))
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                IconButton(onClick = { Player.previous() }, Modifier.size(56.dp)) { Icon(Ico.SkipPrevious, "Anterior", tint = Color.White, modifier = Modifier.size(36.dp)) }
                Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { Player.toggle() }, contentAlignment = Alignment.Center) {
                    Icon(if (Player.playing) Ico.Pause else Ico.PlayArrow, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(40.dp))
                }
                IconButton(onClick = { Player.next() }, Modifier.size(56.dp)) { Icon(Ico.SkipNext, "Siguiente", tint = Color.White, modifier = Modifier.size(36.dp)) }
            }
            Spacer(Modifier.weight(0.7f))
        }
    }
}

package uy.eco.musica

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.MusicNote
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Estado de las playlists: las de esta persona (propias y compartidas con ella), las de
 * Alfa Music, y —solo para el administrador— todas las de todos.
 */
class SharedLists {
    var mine by mutableStateOf<List<Playlist>>(emptyList())
        private set
    var official by mutableStateOf<List<Playlist>>(emptyList())
        private set
    var users by mutableStateOf<Map<String, AppUser>>(emptyMap())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loadedOnce by mutableStateOf(false)
        private set

    /** Solo el administrador: ver las playlists de todos. */
    var showAll by mutableStateOf(false)

    /** Las playlists que muestra «Mis playlists» (o todas, si el administrador eligió «Ver todas»). */
    val items: List<Playlist> get() = mine

    fun byId(id: String) = mine.firstOrNull { it.id == id } ?: official.firstOrNull { it.id == id }

    fun name(user: String) = when (user) {
        Cloud.userId -> "vos"
        else -> users[user]?.name ?: "alguien"
    }

    suspend fun refresh(admin: Boolean) {
        if (!Cloud.enabled) return
        loading = true
        error = null
        withContext(Dispatchers.IO) {
            runCatching {
                val lists = if (admin && showAll) Cloud.listAll() else Cloud.listMine()
                val off = runCatching { Cloud.listOfficial() }.getOrDefault(official)
                val people = runCatching { Cloud.users().associateBy { it.id } }.getOrDefault(users)
                Triple(lists, off, people)
            }
        }.onSuccess { (lists, off, people) ->
            mine = lists; official = off; users = people; loadedOnce = true
        }.onFailure {
            ErrorLog.report("Cargar playlists", ErrorLog.describe(it))
            error = "No se pudieron cargar las playlists. Revisá la conexión."
        }
        loading = false
    }

    private fun replace(p: Playlist) {
        mine = (listOf(p) + mine.filter { it.id != p.id }).sortedByDescending { it.updated }
    }

    /** Guarda y actualiza la lista local. Devuelve null si falló. */
    suspend fun save(p: Playlist): Playlist? {
        val saved = withContext(Dispatchers.IO) { runCatching { Cloud.save(p) } }
            .onFailure { ErrorLog.report("Guardar playlist", "«${p.name}» · ${ErrorLog.describe(it)}") }
            .getOrNull()
            ?: return null
        replace(saved)
        return saved
    }

    /** Una copia propia y privada (de una de Alfa Music, o de una que solo puedo escuchar). */
    suspend fun copyToMine(p: Playlist): Playlist? = save(
        p.copy(id = "", owner = "", members = emptyList(), editors = emptyList(), official = false, author = Cloud.userName)
    )

    enum class AddResult { ADDED, ALREADY_THERE, FAILED }

    /**
     * Suma una canción al final de una playlist. Antes trae la versión actual del servidor,
     * así no se pisan cambios que otro haya hecho mientras tanto.
     */
    suspend fun addSong(id: String, song: Song): AddResult {
        val fresh = withContext(Dispatchers.IO) { runCatching { Cloud.get(id) } }.getOrNull()
            ?: return AddResult.FAILED
        if (fresh.songs.any { it.id == song.id }) return AddResult.ALREADY_THERE
        return if (save(fresh.copy(songs = fresh.songs + song)) != null) AddResult.ADDED else AddResult.FAILED
    }

    suspend fun share(p: Playlist, user: String, canEdit: Boolean): Boolean =
        withContext(Dispatchers.IO) { runCatching { Cloud.share(p, user, canEdit) } }
            .onSuccess { replace(it) }
            .onFailure { ErrorLog.report("Compartir playlist", ErrorLog.describe(it)) }
            .isSuccess

    suspend fun unshare(p: Playlist, user: String): Boolean =
        withContext(Dispatchers.IO) { runCatching { Cloud.unshare(p, user) } }
            .onSuccess { updated ->
                if (user == Cloud.userId && !showAll) mine = mine.filter { it.id != p.id } else replace(updated)
            }
            .onFailure { ErrorLog.report("Dejar de compartir", ErrorLog.describe(it)) }
            .isSuccess

    suspend fun delete(id: String): Boolean {
        val ok = withContext(Dispatchers.IO) { runCatching { Cloud.delete(id) } }
            .onFailure { ErrorLog.report("Borrar playlist", ErrorLog.describe(it)) }
            .isSuccess
        if (ok) mine = mine.filter { it.id != id }
        return ok
    }

    /** Las playlists que alguien me compartió desde la última vez que miré (para avisar). */
    fun newlyShared(context: Context): List<Playlist> {
        val sp = context.getSharedPreferences("playlists", Context.MODE_PRIVATE)
        val seen = sp.getStringSet("vistas", null)
        val ids = mine.map { it.id }.toSet()
        sp.edit().putStringSet("vistas", ids).apply()
        if (seen == null) return emptyList() // primera vez: no se avisa de todo lo que ya había
        return mine.filter { it.id !in seen && it.owner != Cloud.userId && it.owner.isNotBlank() }
    }
}

/** «con Ana y Beto» / «de Ana» / «solo escuchar»: lo que se muestra debajo del nombre. */
private fun describe(p: Playlist, lists: SharedLists, admin: Boolean): String {
    val me = Cloud.userId
    val parts = mutableListOf("${p.songs.size} canciones")
    if (p.official) return (parts + "de Alfa Music").joinToString(" · ")
    if (p.owner.isNotBlank() && p.owner != me) parts += "de ${lists.name(p.owner)}"
    val others = p.members.filter { it != me && it != p.owner }
    if (p.shared && others.isNotEmpty()) parts += "👥 con " + others.take(3).joinToString(", ") { lists.name(it) } +
        if (others.size > 3) " y ${others.size - 3} más" else ""
    else if (p.shared && p.owner == me) parts += "👥 compartida"
    if (!p.canEdit(me, admin)) parts += "solo escuchar"
    return parts.joinToString(" · ")
}

@Composable
fun PlaylistsList(
    lists: SharedLists,
    current: String,
    access: Access,
    onOpen: (String) -> Unit,
    notify: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(lists.showAll) {
        lists.refresh(access.isAdmin)
        if (!lists.showAll) lists.newlyShared(context).take(3).forEach {
            notify("${lists.name(it.owner).replaceFirstChar { c -> c.uppercase() }} te compartió «${it.name}»")
        }
    }

    if (!Cloud.enabled) {
        CenterMessage("Las playlists todavía no están configuradas.")
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (lists.showAll) "Playlists de todos" else "Mis playlists",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (access.isAdmin) {
                FilterChip(selected = lists.showAll, onClick = { lists.showAll = !lists.showAll }, label = { Text("Ver todas") })
            }
            IconButton(onClick = { scope.launch { lists.refresh(access.isAdmin) } }) {
                Icon(Icons.Default.Refresh, contentDescription = "Actualizar")
            }
        }
        Box(Modifier.fillMaxSize()) {
            when {
                lists.loading && !lists.loadedOnce -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                lists.error != null && !lists.loadedOnce -> CenterMessage(lists.error.orEmpty())
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    if (lists.items.isEmpty()) item {
                        EmptyState(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            "Todavía no tenés playlists.\n\nArmá una cola con las canciones que quieras y guardala con 💾. " +
                                "Solo la ves vos, hasta que la compartas.",
                        )
                    }
                    items(lists.items, key = { "m-" + it.id }) { p ->
                        SongRow(
                            thumb = p.songs.firstOrNull()?.thumb,
                            title = p.name,
                            subtitle = describe(p, lists, access.isAdmin),
                            highlighted = p.id == current,
                            onClick = { onOpen(p.id) },
                            art = { MosaicThumb(p.songs.map { it.thumb }, 52.dp) },
                        ) {}
                    }
                    if (lists.official.isNotEmpty() && !lists.showAll) {
                        item {
                            Text(
                                "De Alfa Music",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
                            )
                        }
                        items(lists.official, key = { "o-" + it.id }) { p ->
                            SongRow(
                                thumb = p.songs.firstOrNull()?.thumb,
                                title = p.name,
                                subtitle = describe(p, lists, access.isAdmin),
                                highlighted = p.id == current,
                                onClick = { onOpen(p.id) },
                                art = { MosaicThumb(p.songs.map { it.thumb }, 52.dp) },
                            ) {}
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistDetail(
    id: String,
    lists: SharedLists,
    ui: PlayerUi,
    access: Access,
    onBack: () -> Unit,
    notify: (String) -> Unit,
) {
    val p = lists.byId(id)
    if (p == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val me = Cloud.userId
    val admin = access.isAdmin
    val canEdit = p.canEdit(me, admin)
    val isOwner = p.isOwner(me, admin)
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }

    fun update(changed: Playlist, okMessage: String? = null) = scope.launch {
        val saved = lists.save(changed)
        if (saved == null) notify("No se pudo guardar. Revisá la conexión.")
        else {
            ui.onPlaylistChanged(saved)
            okMessage?.let(notify)
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(bottom = 8.dp)) {
                // Portada grande: mosaico de carátulas a todo el ancho, que se funde con el fondo.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                ) {
                    Mosaic(p.songs.map { it.art ?: it.thumb }, Modifier.fillMaxSize(), max = 480)
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                androidx.compose.ui.graphics.Brush.verticalGradient(
                                    0f to Color.Black.copy(alpha = 0.35f),
                                    0.35f to Color.Transparent,
                                    1f to MaterialTheme.colorScheme.background,
                                )
                            )
                    )
                    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RoundIcon(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = Color.White)
                        }
                        Spacer(Modifier.weight(1f))
                        if (isOwner) {
                            RoundIcon(onClick = { sharing = true }) {
                                Icon(Icons.Default.PersonAdd, contentDescription = "Compartir", tint = Color.White)
                            }
                            RoundIcon(onClick = { renaming = true }) {
                                Icon(Icons.Default.Edit, contentDescription = "Cambiar nombre", tint = Color.White)
                            }
                            RoundIcon(onClick = { deleting = true }) {
                                Icon(Icons.Default.Delete, contentDescription = "Borrar playlist", tint = Color.White)
                            }
                        } else if (!p.official && me in p.members) {
                            RoundIcon(onClick = { leaving = true }) {
                                Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Quitar de mi lista", tint = Color.White)
                            }
                        }
                    }
                }
                Row(
                    Modifier.padding(start = 16.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            p.name,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            describe(p, lists, admin),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // ▶ grande, redondo.
                    IconButton(
                        onClick = { ui.playPlaylist(p) },
                        enabled = p.songs.isNotEmpty(),
                        modifier = Modifier
                            .size(60.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Reproducir", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(36.dp))
                    }
                }
                Row(
                    Modifier.padding(start = 12.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = { ui.playPlaylist(p, shuffled = true) }, enabled = p.songs.isNotEmpty()) {
                        Icon(Icons.Default.Shuffle, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Aleatorio")
                    }
                }
                if (!canEdit) {
                    TextButton(
                        modifier = Modifier.padding(start = 4.dp),
                        onClick = {
                            scope.launch {
                                val copy = lists.copyToMine(p)
                                notify(if (copy != null) "Copia guardada en tus playlists: la podés modificar" else "No se pudo copiar. Revisá la conexión.")
                            }
                        },
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Guardar una copia para mí")
                    }
                }
            }
        }
        if (p.songs.isEmpty()) {
            item { EmptyState(Icons.Default.MusicNote, "Esta playlist está vacía.") }
        }
        itemsIndexed(p.songs, key = { i, s -> "$i-${s.id}" }) { i, s ->
            SongRow(
                thumb = s.thumb,
                title = s.title,
                subtitle = listOf(s.artist, formatTime(s.durationSec)).filter { it.isNotBlank() }.joinToString(" · "),
                highlighted = ui.loadedId == p.id && ui.current?.mediaId == s.id,
                onClick = { ui.playPlaylist(p, start = i) },
                playing = if (ui.loadedId == p.id && ui.current?.mediaId == s.id) ui.isPlaying else null,
            ) {
                if (canEdit) IconButton(onClick = {
                    update(p.copy(songs = p.songs.filterIndexed { j, _ -> j != i }), "Canción quitada")
                }) {
                    Icon(Icons.Default.Close, contentDescription = "Quitar de la playlist")
                }
            }
        }
    }

    if (sharing) ShareDialog(p, lists, onDismiss = { sharing = false }, notify = notify)

    if (renaming) {
        NameDialog(
            title = "Cambiar nombre",
            initial = p.name,
            confirm = "Guardar",
            onDismiss = { renaming = false },
        ) { name ->
            renaming = false
            update(p.copy(name = name), "Nombre cambiado")
        }
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("¿Borrar «${p.name}»?") },
            text = {
                Text(
                    if (p.shared) "Se borra también para todos con quienes la compartiste, y no se puede recuperar."
                    else "No se puede recuperar."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    scope.launch {
                        if (lists.delete(p.id)) {
                            ui.onPlaylistChanged(null, deletedId = p.id)
                            notify("Playlist borrada")
                            onBack()
                        } else notify("No se pudo borrar. Revisá la conexión.")
                    }
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar") } },
        )
    }

    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("¿Quitar «${p.name}» de tu lista?") },
            text = { Text("La playlist sigue existiendo para ${lists.name(p.owner)}. Si querés volver a verla, te la tiene que compartir de nuevo.") },
            confirmButton = {
                TextButton(onClick = {
                    leaving = false
                    scope.launch {
                        if (lists.unshare(p, me)) {
                            notify("Quitada de tu lista")
                            onBack()
                        } else notify("No se pudo quitar. Revisá la conexión.")
                    }
                }) { Text("Quitar") }
            },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancelar") } },
        )
    }
}

/** Compartir una playlist: elegir con quién y si la puede modificar o solo escuchar. */
@Composable
private fun ShareDialog(p: Playlist, lists: SharedLists, onDismiss: () -> Unit, notify: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var canEdit by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val current = lists.byId(p.id) ?: p
    val people = lists.users.values.filter { it.id != current.owner && it.id != Cloud.userId }
        .filter { it.active || it.id in current.members }
        .sortedBy { it.name.lowercase() }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Compartir «${current.name}»") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Que la pueda modificar")
                        Text(
                            if (canEdit) "Puede agregar y quitar canciones" else "Solo la escucha (y se puede guardar una copia)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = canEdit, onCheckedChange = { canEdit = it })
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                if (people.isEmpty()) {
                    Text("No hay otras personas para compartir.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(people, key = { it.id }) { u ->
                        val member = u.id in current.members
                        val editor = u.id in current.editors
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy && (!member || editor != canEdit)) {
                                    busy = true
                                    scope.launch {
                                        val ok = lists.share(current, u.id, canEdit)
                                        busy = false
                                        notify(
                                            if (!ok) "No se pudo compartir. Revisá la conexión."
                                            else if (member) "Ahora ${u.name} ${if (canEdit) "la puede modificar" else "solo la escucha"}"
                                            else "Compartida con ${u.name}" + if (canEdit) " (la puede modificar)" else ""
                                        )
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(u.name)
                                if (member) Text(
                                    if (editor) "La puede modificar" else "Solo escucha",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (member) IconButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    val ok = lists.unshare(current, u.id)
                                    busy = false
                                    notify(if (ok) "Ya no la comparte ${u.name}" else "No se pudo cambiar. Revisá la conexión.")
                                }
                            }) { Icon(Icons.Default.Close, contentDescription = "Dejar de compartir con ${u.name}") }
                        }
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.padding(8.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Listo") } },
    )
}

/** Elegir a qué playlist sumar una canción (o crear una nueva con ella). */
@Composable
fun AddToPlaylistDialog(
    song: Song,
    ui: PlayerUi,
    lists: SharedLists,
    onDismiss: () -> Unit,
    notify: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val editable = lists.mine.filter { it.canEdit(Cloud.userId) }

    LaunchedEffect(Unit) { if (!lists.loadedOnce) lists.refresh(admin = false) }

    fun addTo(p: Playlist) {
        busy = true
        scope.launch {
            val r = lists.addSong(p.id, song)
            busy = false
            when (r) {
                SharedLists.AddResult.ADDED -> {
                    lists.byId(p.id)?.let { ui.onPlaylistChanged(it) }
                    notify("Agregada a «${p.name}»")
                    onDismiss()
                }
                SharedLists.AddResult.ALREADY_THERE -> notify("Ya estaba en «${p.name}»")
                SharedLists.AddResult.FAILED -> notify("No se pudo agregar. Revisá la conexión.")
            }
        }
    }

    fun createWithSong() {
        busy = true
        scope.launch {
            val saved = lists.save(Playlist("", newName.trim(), Cloud.userName, 0, listOf(song)))
            busy = false
            if (saved == null) notify("No se pudo crear la playlist. Revisá la conexión.")
            else {
                notify("Playlist «${saved.name}» creada")
                onDismiss()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Agregar a playlist") },
        text = {
            Column {
                Text(
                    "${song.title}" + if (song.artist.isNotBlank()) " · ${song.artist}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                if (creating) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(80) },
                        label = { Text("Nombre de la playlist nueva") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        item {
                            TextButton(onClick = { creating = true }, enabled = !busy) {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Nueva playlist…")
                            }
                        }
                        if (lists.loading && !lists.loadedOnce) {
                            item {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                        items(editable, key = { it.id }) { p ->
                            val already = p.songs.any { it.id == song.id }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !busy && !already) { addTo(p) }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        if (already) "Ya la tiene" else "${p.songs.size} canciones" + if (p.shared) " · 👥" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (already) Icon(Icons.Default.Check, contentDescription = null)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) {
                TextButton(enabled = newName.isNotBlank() && !busy, onClick = { createWithSong() }) {
                    Text(if (busy) "Creando…" else "Crear")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { if (creating) creating = false else onDismiss() }, enabled = !busy) {
                Text(if (creating) "Volver" else "Cancelar")
            }
        },
    )
}

/** Diálogo para guardar la cola actual como playlist (nueva y privada, o actualizar la cargada). */
@Composable
fun SaveQueueDialog(
    ui: PlayerUi,
    lists: SharedLists,
    onDismiss: () -> Unit,
    notify: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val loaded = ui.loadedId.takeIf { it.isNotBlank() }?.let { lists.byId(it) }
    val loadedEditable = loaded != null && loaded.canEdit(Cloud.userId)
    val loadedName = if (loadedEditable) ui.loadedName else ""
    var name by remember { mutableStateOf(loadedName) }
    var saving by remember { mutableStateOf(false) }
    val updating = loadedEditable && name.trim().equals(loadedName.trim(), ignoreCase = true)

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (updating) "Actualizar playlist" else "Guardar como playlist") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Nombre de la playlist") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        updating && loaded?.shared == true ->
                            "Se reemplaza «$loadedName» con la cola actual (sin las sugerencias de la radio). La ven todos con quienes está compartida."
                        updating -> "Se reemplaza «$loadedName» con la cola actual (sin las sugerencias de la radio)."
                        loadedName.isNotBlank() -> "Con otro nombre se crea una playlist nueva. Para actualizar «$loadedName», dejá ese nombre."
                        else -> "Solo la ves vos. Después la podés compartir con quien quieras."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !saving,
                onClick = {
                    saving = true
                    val songs = ui.songsToSave()
                    val playlist = if (updating && loaded != null) loaded.copy(name = name.trim(), songs = songs)
                    else Playlist("", name.trim(), Cloud.userName, 0, songs)
                    scope.launch {
                        val saved = lists.save(playlist)
                        saving = false
                        if (saved == null) notify("No se pudo guardar. Revisá la conexión.")
                        else {
                            ui.markLoaded(saved)
                            notify(if (updating) "Playlist actualizada" else "Playlist «${saved.name}» guardada")
                            onDismiss()
                        }
                    }
                },
            ) { Text(if (saving) "Guardando…" else if (updating) "Actualizar" else "Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancelar") } },
    )
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(80) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onConfirm(name.trim()) }) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun CenterMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Botón redondo semitransparente para poner encima de una imagen. */
@Composable
private fun RoundIcon(onClick: () -> Unit, content: @Composable () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .padding(2.dp)
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.35f)),
    ) { content() }
}

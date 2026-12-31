package uy.eco.musica.pc

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.eco.musica.api.Song
import kotlin.concurrent.thread

/** Qué diálogo mostrar (se abren desde cualquier pantalla). */
object Dialogs {
    var addTo by mutableStateOf<Song?>(null)
    var dedicate by mutableStateOf<Song?>(null)
    var share by mutableStateOf<Playlist?>(null)
    var received by mutableStateOf<List<Nube.Dedication>>(emptyList())
    /** «Dedicatorias» (desde Preferencias). */
    var history by mutableStateOf(false)
    /** Para volver a leer las playlists después de cambiarlas. */
    var playlistsVersion by mutableStateOf(0)
}

/** Todos los diálogos de la PC (van una vez, encima de la pantalla principal). */
@Composable
fun PcDialogs() {
    Dialogs.addTo?.let { s -> AddToPlaylistDialog(s) { Dialogs.addTo = null } }
    Dialogs.dedicate?.let { s -> DedicateDialog(s) { Dialogs.dedicate = null } }
    Dialogs.share?.let { p -> ShareDialog(p) { Dialogs.share = null } }
    if (Dialogs.history) HistoryDialog { Dialogs.history = false }
    if (Dialogs.received.isNotEmpty()) ReceivedDialog(Dialogs.received) {
        Background.markSeen(Dialogs.received)
        Dialogs.received = emptyList()
    }
}

/** «Agregar a playlist»: a una mía (o compartida que puedo cambiar) o a una nueva. */
@Composable
private fun AddToPlaylistDialog(song: Song, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<List<Playlist>?>(null) }
    var newName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        lists = withContext(Dispatchers.IO) { runCatching { Nube.listMine() }.getOrDefault(emptyList()) }
            .filter { it.owner == Nube.userId || Nube.userId in it.editors }
    }
    fun add(p: Playlist?) {
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    if (p == null) Nube.save(Playlist("", newName.trim(), Acceso.name, 0, listOf(song)))
                    else {
                        val fresh = Nube.get(p.id) ?: p
                        if (fresh.songs.none { it.id == song.id }) Nube.save(fresh.copy(songs = fresh.songs + song))
                    }
                }.isSuccess
            }
            Toast.show(if (ok) "Agregada a «${p?.name ?: newName.trim()}»" else "No se pudo agregar. Revisá la conexión.")
            Dialogs.playlistsVersion++
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Agregar «${song.title}» a…", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                val l = lists
                if (l == null) Text("Cargando…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else l.forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { add(p) }.padding(vertical = 10.dp, horizontal = 4.dp)) {
                        Text(p.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Text("${p.songs.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Nueva playlist", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newName, { newName = it }, singleLine = true, placeholder = { Text("Nombre") }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { add(null) }, enabled = newName.isNotBlank() && !busy) { Text("Crear") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Compartir una playlist mía: con quién, y si puede cambiarla. */
@Composable
private fun ShareDialog(p: Playlist, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<Nube.Person>?>(null) }
    var members by remember { mutableStateOf(p.members.toSet()) }
    var editors by remember { mutableStateOf(p.editors.toSet()) }
    LaunchedEffect(Unit) {
        people = withContext(Dispatchers.IO) { runCatching { Nube.users() }.getOrDefault(emptyList()) }
            .filter { it.id != Nube.userId && it.active }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compartir «${p.name}»") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text("Marcá con quién. «Puede cambiarla» deja que agregue o saque temas.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                people?.forEach { u ->
                    val on = u.id in members
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { c -> members = if (c) members + u.id else members - u.id; if (!c) editors = editors - u.id })
                        Text(u.name, Modifier.weight(1f))
                        if (on) {
                            Checkbox(u.id in editors, { c -> editors = if (c) editors + u.id else editors - u.id })
                            Text("Puede cambiarla", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } ?: Text("Cargando…")
            }
        },
        confirmButton = {
            Button(onClick = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { Nube.setAccess(p.id, (members + p.owner).toList(), (editors + p.owner).toList()) }.isSuccess
                    }
                    Toast.show(if (ok) "Listo" else "No se pudo guardar. Revisá la conexión.")
                    Dialogs.playlistsVersion++
                    onDismiss()
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** «Dedicar»: a quién y unas palabras. Le llega como notificación. */
@Composable
private fun DedicateDialog(song: Song, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<Nube.Person>?>(null) }
    val chosen = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        people = withContext(Dispatchers.IO) { runCatching { Nube.users() }.getOrDefault(emptyList()) }
            .filter { it.id != Nube.userId && it.active }
    }
    fun toggle(id: String) { if (id in chosen) chosen.remove(id) else chosen.add(id) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("🎁 Dedicar «${song.title}»", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                val p = people
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("¿A quién?", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (!p.isNullOrEmpty()) {
                        val all = p.all { it.id in chosen }
                        TextButton(onClick = { if (all) chosen.clear() else { chosen.clear(); chosen.addAll(p.map { it.id }) } }) {
                            Text(if (all) "Ninguno" else "A todos")
                        }
                    }
                }
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    p?.forEach { u ->
                        Row(Modifier.fillMaxWidth().clickable { toggle(u.id) }, verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(u.id in chosen, { toggle(u.id) }); Text(u.name)
                        }
                    } ?: Text("Cargando…")
                }
                OutlinedTextField(text, { text = it.take(140) }, label = { Text("Dedicatoria (opcional)") },
                    supportingText = { Text("${text.length}/140") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = chosen.isNotEmpty() && !busy, onClick = {
                val targets = people.orEmpty().filter { it.id in chosen }
                if (targets.isEmpty()) return@Button
                busy = true
                scope.launch {
                    val sent = withContext(Dispatchers.IO) {
                        targets.filter { t -> runCatching { Nube.dedicate(t.id, song, text, Acceso.name) }.isSuccess }
                    }
                    busy = false
                    val names = sent.map { it.name }.let { l ->
                        when { l.size <= 1 -> l.joinToString(); l.size <= 4 -> l.dropLast(1).joinToString(", ") + " y " + l.last()
                            else -> l.take(2).joinToString(", ") + " y ${l.size - 2} más" }
                    }
                    when {
                        sent.isEmpty() -> Toast.show("No se pudo enviar. Revisá la conexión.")
                        sent.size < targets.size -> { Toast.show("Se envió a $names, pero no a todos. Probá de nuevo con los que faltan."); chosen.removeAll(sent.map { it.id }) }
                        else -> { Toast.show("Le dedicaste «${song.title}» a $names 🎁"); onDismiss() }
                    }
                }
            }) { Text(if (busy) "Enviando…" else if (chosen.size > 1) "Dedicar a ${chosen.size}" else "Dedicar") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancelar") } },
    )
}

@Composable
private fun ReceivedDialog(list: List<Nube.Dedication>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (list.size == 1) "🎁 ${list[0].fromName} te dedicó un tema" else "🎁 Te dedicaron ${list.size} temas") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                list.forEach { d ->
                    if (list.size > 1) Text(d.fromName, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Thumb(d.song.thumb, 52.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(d.song.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(d.song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { Player.playNow(d.song); onDismiss() }) { Icon(Ico.PlayArrow, null); Text(" Escuchar") }
                    }
                    if (d.text.isNotBlank()) Text("“${d.text}”", fontStyle = FontStyle.Italic)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/**
 * Cada minuto, con la app abierta: avisa que la PC está en uso (lo ve solo el administrador) y se
 * fija si hay dedicatorias nuevas (aviso de Windows + cuadro en la app).
 */
object Background {
    private fun seen() = Store.get("dedicatorias_vistas").split(",").filter { it.isNotBlank() }.toSet()
    fun markSeen(l: List<Nube.Dedication>) = Store.put("dedicatorias_vistas", (seen() + l.map { it.id }).toList().takeLast(300).joinToString(","))

    fun start() {
        thread(isDaemon = true, name = "segundo-plano") {
            while (true) {
                if (Nube.enabled && Nube.userId.isNotBlank()) {
                    runCatching { Nube.publishPresence(Acceso.name) }
                    runCatching {
                        val fresh = Nube.dedicationsForMe().filter { it.id !in seen() }
                        if (fresh.isNotEmpty() && Dialogs.received.isEmpty()) {
                            Dialogs.received = fresh
                            notify(fresh.first())
                        }
                    }
                }
                Thread.sleep(60_000)
            }
        }
    }

    private var tray: java.awt.TrayIcon? = null

    private fun notify(d: Nube.Dedication) = runCatching {
        if (!java.awt.SystemTray.isSupported()) return@runCatching
        val icon = tray ?: java.awt.TrayIcon(
            javax.imageio.ImageIO.read(Background::class.java.getResource("/alfa.png")), "Alfa Music"
        ).apply { isImageAutoSize = true; java.awt.SystemTray.getSystemTray().add(this) }.also { tray = it }
        icon.displayMessage("${d.fromName} te dedicó un tema 🎁", "«${d.song.title}» — ${d.song.artist}" +
            (if (d.text.isNotBlank()) "\n“${d.text}”" else ""), java.awt.TrayIcon.MessageType.INFO)
    }
}

/** Las dedicatorias del último mes: recibidas y enviadas. */
@Composable
private fun HistoryDialog(onDismiss: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    var data by remember { mutableStateOf<Triple<List<Nube.Dedication>, List<Nube.Dedication>, Map<String, String>>?>(null) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { Triple(Nube.dedicationsForMe(), Nube.dedicationsByMe(), Nube.users().associate { it.id to it.name }) }
        }.onSuccess { data = it }.onFailure { error = true }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🎁 Dedicatorias") },
        text = {
            Column(Modifier.width(520.dp)) {
                androidx.compose.material3.TabRow(selectedTabIndex = tab) {
                    listOf("Recibidas", "Enviadas").forEachIndexed { i, t -> androidx.compose.material3.Tab(tab == i, { tab = i }, text = { Text(t) }) }
                }
                val d = data
                when {
                    error -> Text("No se pudieron cargar. Revisá la conexión.", Modifier.padding(16.dp))
                    d == null -> Text("Cargando…", Modifier.padding(16.dp))
                    else -> {
                        val list = if (tab == 0) d.first else d.second.groupBy { Triple(it.song.id, it.text, it.created / 60_000) }.values
                            .map { g -> g.first().copy(to = g.joinToString(", ") { d.third[it.to] ?: "alguien" }) }.sortedByDescending { it.created }
                        if (list.isEmpty()) Text(if (tab == 0) "Todavía no te dedicaron temas (se ven las del último mes)." else "Todavía no dedicaste temas (se ven las del último mes).",
                            Modifier.padding(16.dp))
                        else Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                            if (tab == 0 && list.size > 1) Button(onClick = { Player.playList("Temas que te dedicaron", list.map { it.song }.distinctBy { it.id }); onDismiss() },
                                modifier = Modifier.padding(vertical = 8.dp)) { Icon(Ico.PlayArrow, null); Text(" Escuchar todas") }
                            list.forEach { x ->
                                val fecha = java.time.Instant.ofEpochMilli(x.created).atZone(java.time.ZoneId.systemDefault())
                                Text((if (tab == 0) "De ${x.fromName}" else "Para ${x.to}") + " · %d/%d %d:%02d".format(fecha.dayOfMonth, fecha.monthValue, fecha.hour, fecha.minute),
                                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Thumb(x.song.thumb, 48.dp)
                                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                        Text(x.song.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(x.song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { Player.playNow(x.song); onDismiss() }) { Icon(Ico.PlayArrow, "Escuchar") }
                                }
                                if (x.text.isNotBlank()) Text("“${x.text}”", fontStyle = FontStyle.Italic)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

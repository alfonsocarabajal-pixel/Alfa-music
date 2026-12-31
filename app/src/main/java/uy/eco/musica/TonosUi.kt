package uy.eco.musica

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.eco.musica.api.Song

/** Ruedita → «Tono de llamada»: elegir tema, elegir el pedazo, y para qué usarlo. */
@OptIn(UnstableApi::class)
@Composable
fun TonosScreen(ui: PlayerUi, notify: (String) -> Unit, onClose: () -> Unit) {
    var song by remember { mutableStateOf<Song?>(null) }
    BackHandler { if (song != null) song = null else onClose() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val s = song
            if (s == null) PickSong(ui, onPick = { song = it }, onClose = onClose)
            else ToneEditor(ui, s, notify, onBack = { song = null }, onDone = onClose)
        }
    }
}

@Composable
private fun PickSong(ui: PlayerUi, onPick: (Song) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var mine by remember { mutableStateOf(Tonos.list(context)) }
    var removing by remember { mutableStateOf<Tonos.Tono?>(null) }
    val playing = ui.current?.takeIf { !it.isRadio && it.karaokeQuery == null }?.toSong()
    fun go() {
        val t = q.trim(); if (t.isBlank()) return
        loading = true; message = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Repo.search(t) } }
            loading = false
            r.onSuccess { results = it; if (it.isEmpty()) message = "No encontré nada." }.onFailure { message = "No se pudo buscar. Revisá la conexión." }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                Text("Tono de llamada", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text("Elegí un tema: se usan 30 segundos, el pedazo que vos quieras.",
                Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (playing != null) Surface(
                Modifier.fillMaxWidth().padding(16.dp).clickable { onPick(playing) },
                shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CoverImage(playing.thumb, Modifier.size(48.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("Usar el que está sonando", style = MaterialTheme.typography.labelMedium)
                        Text(playing.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(playing.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            OutlinedTextField(
                q, { q = it }, label = { Text("Buscar un tema") }, singleLine = true,
                trailingIcon = { IconButton(onClick = { go() }) { Icon(Icons.Default.Search, "Buscar") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            when {
                loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                message != null -> Text(message.orEmpty(), Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center)
            }
        }
        items(results, key = { "r-" + it.id }) { r ->
            SongRow(r.thumb, r.title, listOf(r.artist, formatTime(r.durationSec)).filter { it.isNotBlank() }.joinToString(" · "), false,
                onClick = { onPick(r) }) {}
        }
        if (mine.isNotEmpty()) {
            item {
                HorizontalDivider(Modifier.padding(top = 16.dp))
                Text("Tus tonos", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
            }
            items(mine, key = { "t-" + it.uri }) { t ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.NotificationsActive, null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(t.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val uses = t.usos.map { it.label } + t.contactos.map { it.name }
                        Text(if (uses.isEmpty()) "Guardado en los tonos del teléfono" else uses.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { removing = t }) { Icon(Icons.Default.Delete, "Borrar") }
                }
            }
        }
    }
    removing?.let { t ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("¿Borrar «${t.title}»?") },
            text = { Text("Si estaba puesto, vuelve el tono que tenías antes.") },
            confirmButton = { TextButton(onClick = { Tonos.delete(context, t); mine = Tonos.list(context); removing = null }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancelar") } },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ToneEditor(ui: PlayerUi, song: Song, notify: (String) -> Unit, onBack: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dur = song.durationSec.coerceAtLeast(Tonos.SECONDS.toLong())
    var start by remember { mutableStateOf(Tonos.suggestedStart(song.durationSec)) }
    val usos = remember { mutableStateListOf(Tonos.Uso.LLAMADAS) }
    var forContact by remember { mutableStateOf(false) }
    var contact by remember { mutableStateOf<Uri?>(null) }
    var contactName by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var askSettings by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }

    // Vista previa: un reproductor aparte (la música de la app se pausa mientras tanto).
    val preview = remember {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(YtDataSource.Factory(http))).build()
    }
    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) previewing = false }
        }
        preview.addListener(l)
        onDispose { preview.removeListener(l); preview.release() }
    }
    fun play() {
        ui.controller?.pause()
        preview.setMediaItem(
            MediaItem.Builder().setUri("$SCHEME://${song.id}").setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start * 1000).setEndPositionMs((start + Tonos.SECONDS) * 1000).build()
            ).build()
        )
        preview.prepare(); preview.play(); previewing = true
    }
    fun stop() { preview.stop(); previewing = false }

    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        contact = uri
        contactName = uri?.let { u ->
            runCatching {
                context.contentResolver.query(u, arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: "Contacto elegido"
        }
        if (uri == null) forContact = false
    }
    val contactPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.WRITE_CONTACTS] == true) contactPicker.launch(null)
        else { forContact = false; notify("Sin el permiso de contactos no se puede poner un tono a un contacto.") }
    }
    val storagePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) notify("Sin el permiso de almacenamiento no se puede guardar el tono.")
    }

    fun create() {
        if (usos.isNotEmpty() && !Tonos.canSetDefaults(context)) { askSettings = true; return }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) { storagePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return }
        stop()
        busy = "Armando el tono…"
        scope.launch {
            val result = runCatching {
                val file = Tonos.make(context, song, start)
                busy = "Guardándolo en el teléfono…"
                val uri = Tonos.save(context, file, song)
                val failed = withContext(Dispatchers.IO) { Tonos.setDefaults(context, uri, usos.toSet()) }
                val c = contact?.takeIf { forContact }?.let { withContext(Dispatchers.IO) { Tonos.setForContact(context, it, uri) } }
                val tone = Tonos.Tono(uri.toString(), "${song.title} · ${formatTime(start)}", usos.toSet() - failed, listOfNotNull(c), System.currentTimeMillis())
                Tonos.remember(context, tone)
                Triple(tone, failed, forContact && c == null)
            }
            busy = null
            result.onSuccess { (tone, failed, contactFailed) ->
                val done = tone.usos.map { it.label.lowercase() } + tone.contactos.map { "el contacto ${it.name}" }
                val msg = buildString {
                    append(if (done.isEmpty()) "El tono quedó guardado en los tonos del teléfono." else "Listo: «${song.title}» quedó como tono de ${done.joinToString(", ")}.")
                    if (failed.isNotEmpty()) append(" Este teléfono no dejó cambiar ${failed.joinToString { it.label.lowercase() }}: elegilo en Ajustes → Sonido, aparece como «${song.title}».")
                    if (contactFailed) append(" No se pudo poner en el contacto.")
                }
                notify(msg)
                if (failed.isNotEmpty()) runCatching { context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                onDone()
            }.onFailure {
                ErrorLog.report("Tono", "«${song.title}» · ${ErrorLog.describe(it)}")
                notify("No se pudo armar el tono. Probá de nuevo o con otro tema.")
            }
        }
    }

    // Mientras suena la vista previa, el tiempo avanza en la barra.
    var elapsed by remember { mutableStateOf(0L) }
    LaunchedEffect(previewing) { elapsed = 0; while (previewing) { elapsed = preview.currentPosition; delay(200) } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { stop(); onBack() }, enabled = busy == null) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
            Text("Elegí el pedazo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverImage(song.art ?: song.thumb, Modifier.size(64.dp))
                Column(Modifier.padding(start = 12.dp)) {
                    Text(song.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Desde ${formatTime(start)} hasta ${formatTime(start + Tonos.SECONDS)}", style = MaterialTheme.typography.titleMedium)
            Slider(
                value = start.toFloat(),
                onValueChange = { start = it.toLong(); if (previewing) stop() },
                valueRange = 0f..(dur - Tonos.SECONDS).toFloat().coerceAtLeast(0.01f),
                enabled = busy == null && dur > Tonos.SECONDS,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0:00", style = MaterialTheme.typography.labelSmall)
                Text(formatTime(dur), style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(onClick = { if (previewing) stop() else play() }, enabled = busy == null) {
                Icon(if (previewing) Icons.Default.Stop else Icons.Default.PlayArrow, null)
                Spacer(Modifier.width(6.dp))
                Text(if (previewing) "Parar (${formatTime(elapsed / 1000)} de 0:30)" else "Escuchar cómo queda")
            }
            Spacer(Modifier.height(8.dp))
            Text("Usarlo para", style = MaterialTheme.typography.titleSmall)
            Tonos.Uso.entries.forEach { u ->
                Row(Modifier.fillMaxWidth().clickable(enabled = busy == null) { if (u in usos) usos.remove(u) else usos.add(u) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(u in usos, onCheckedChange = null, enabled = busy == null); Text("  ${u.label}")
                }
            }
            Row(Modifier.fillMaxWidth().clickable(enabled = busy == null) {
                if (forContact) { forContact = false; contact = null; contactName = null }
                else { forContact = true; contactPerm.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) }
            }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(forContact, onCheckedChange = null, enabled = busy == null)
                Text("  Un contacto" + (contactName?.let { ": $it" } ?: ""))
            }
            if (forContact && contact != null) TextButton(onClick = { contactPicker.launch(null) }) { Text("Cambiar de contacto") }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                val b = busy
                if (b != null) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp)); Text("  $b") }
                else Button(onClick = { create() }, enabled = usos.isNotEmpty() || (forContact && contact != null), modifier = Modifier.fillMaxWidth()) {
                    Text("Crear tono")
                }
            }
        }
    }

    if (askSettings) AlertDialog(
        onDismissRequest = { askSettings = false },
        title = { Text("Falta un permiso") },
        text = { Text("Para cambiar el tono del teléfono, Android pide activar «Modificar ajustes del sistema» para Alfa Music. Activalo y volvé a tocar «Crear tono».") },
        confirmButton = {
            TextButton(onClick = {
                askSettings = false
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("Activar") }
        },
        dismissButton = { TextButton(onClick = { askSettings = false }) { Text("Cancelar") } },
    )
}

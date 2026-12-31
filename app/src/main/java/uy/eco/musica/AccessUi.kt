package uy.eco.musica

import androidx.compose.material3.Checkbox
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.combinedClickable
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.ui.text.style.TextOverflow
import java.io.IOException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val DOWNLOAD_LINK =
    "https://github.com/alfonsocarabajal-pixel/Alfa-music/releases/latest/download/AlfaMusic.apk"

/** Pantalla que pide el código de invitación antes de usar la app. */
@Composable
fun ActivationScreen(access: Access, notice: String?, onActivated: () -> Unit) {
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(notice) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current

    /** Busca un código de invitación (como LUNA27) en lo copiado (por ejemplo, el mensaje de WhatsApp). */
    fun fromClipboard(): String? = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        Regex("\\b(${Access.WORDS.joinToString("|")})(\\d{2})\\b").find(text.uppercase())?.value
    }.getOrNull()

    // Si copiaron el mensaje de la invitación antes de abrir la app, el código se completa solo.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(600) // Android solo deja leer lo copiado con la app en primer plano
        if (input.isBlank()) fromClipboard()?.let { input = it }
    }

    fun submit() {
        if (input.isBlank() || busy) return
        keyboard?.hide()
        busy = true
        error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { access.activate(input) }
            busy = false
            when (r) {
                Access.Result.Ok -> onActivated()
                Access.Result.Offline -> error = "Sin conexión. Conectate a internet y probá de nuevo."
                is Access.Result.Rejected -> error = r.message
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Text("Alfa Music", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Ingresá el código de invitación que te pasaron.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.uppercase().take(30) },
                placeholder = { Text("Ej.: LUNA27") },
                trailingIcon = {
                    IconButton(onClick = {
                        val c = fromClipboard()
                        if (c != null) input = c else error = "No encontré un código en lo que copiaste. Copiá el mensaje de la invitación y tocá de nuevo."
                    }) { Icon(Icons.Default.ContentPaste, contentDescription = "Pegar el código del mensaje") }
                },
                singleLine = true,
                enabled = !busy,
                textStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = { submit() }, enabled = input.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) {
                if (busy) CircularProgressIndicator(Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                else Text("Activar")
            }
        }
    }
}

/** Pestaña del administrador: crear, compartir y revocar invitaciones. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InvitesScreen(access: Access, notify: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var invites by remember { mutableStateOf<List<Invite>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var created by remember { mutableStateOf<Invite?>(null) }
    var revoking by remember { mutableStateOf<Invite?>(null) }
    var latest by remember { mutableStateOf<Int?>(null) }
    var showErrors by remember { mutableStateOf(false) }
    var specialMenu by remember { mutableStateOf(false) }
    var errorCount by remember { mutableStateOf(0) }
    var live by remember { mutableStateOf<Map<String, Presence>>(emptyMap()) }
    // Tiempo real: qué está escuchando cada uno (se actualiza solo cada minuto).
    LaunchedEffect(Unit) {
        while (true) {
            live = withContext(Dispatchers.IO) { runCatching { Presences.list() }.getOrNull() }
                ?.associateBy { it.user } ?: live
            kotlinx.coroutines.delay(60_000)
        }
    }


    fun refresh() = scope.launch {
        loading = true
        loadError = null
        if (latest == null) latest = withContext(Dispatchers.IO) { Updater.latestVersion() }
        withContext(Dispatchers.IO) { runCatching { access.listInvites() } }
            .onSuccess { invites = it }
            .onFailure { loadError = "No se pudieron cargar las invitaciones. Revisá la conexión." }
        errorCount = withContext(Dispatchers.IO) { runCatching { ErrorLog.list().size }.getOrDefault(0) }
        loading = false
    }

    if (showErrors) {
        // Al volver, la lista de invitaciones se vuelve a cargar sola.
        ErrorsScreen(onBack = { showErrors = false }, notify = notify)
        return
    }

    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Invitaciones", style = MaterialTheme.typography.titleMedium)
                Text(
                    (live.values.count { it.live }.takeIf { it > 0 }?.let { "🟢 $it usando la app · " } ?: "") +
                        "Solo vos ves esta pestaña · motor ${MotorHost.description.ifBlank { "sin cargar" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Tocar: errores. Mantener apretado: pruebas de la fecha especial (solo administrador).
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .combinedClickable(onClick = { showErrors = true }, onLongClick = { specialMenu = true })
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    if (errorCount > 0) "⚠️ $errorCount" else "Errores",
                    color = if (errorCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            if (specialMenu) {
                val ctx = LocalContext.current
                AlertDialog(
                    onDismissRequest = { specialMenu = false },
                    title = { Text(Especial.datos(ctx)?.date?.let { "Aviso programado (${it.dayOfMonth}/${it.monthValue}/${it.year})" } ?: "Aviso programado (sin datos)") },
                    text = { Text("Solo vos ves esto. «Probar avisos» manda los 4 avisos, uno por minuto, aunque cierres la app. Si tocás uno, los siguientes no salen.") },
                    confirmButton = {
                        TextButton(onClick = { specialMenu = false; Especial.showNow.value = true }) { Text("Ver cartel") }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            specialMenu = false
                            Especial.testNotification(ctx)
                            notify("Avisos de prueba programados: el primero en 1 minuto")
                        }) { Text("Probar avisos") }
                    },
                )
            }
            IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, contentDescription = "Actualizar") }
            Button(onClick = { creating = true }, modifier = Modifier.padding(end = 8.dp)) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Nueva")
            }
        }

        Box(Modifier.fillMaxSize()) {
            when {
                loading && invites.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                loadError != null && invites.isEmpty() -> CenterMessage(loadError.orEmpty())
                invites.isEmpty() -> CenterMessage("Todavía no creaste invitaciones.\n\nTocá «Nueva» para crear el código de un amigo.")
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    // Una tarjeta por persona: el código más usado arriba y, debajo, los otros
                    // (por ejemplo el del teléfono viejo), para darlos de baja.
                    val groups = invites.groupBy { it.user.ifBlank { it.code } }.values.toList()
                    items(groups, key = { it.first().code }) { group ->
                        val inv = group.first()
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            InviteRow(inv, latest, main = true, onShare = { share(context, inv) }, onRevoke = { revoking = inv },
                                live = presenceLine(live[inv.user]))
                            group.drop(1).forEach { other ->
                                InviteRow(other, latest, main = false, onShare = { share(context, other) }, onRevoke = { revoking = other })
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        var name by remember { mutableStateOf("") }
        var existing by remember { mutableStateOf<AppUser?>(null) }
        var people by remember { mutableStateOf<List<AppUser>>(emptyList()) }
        var busy by remember { mutableStateOf(false) }
        var dropOld by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            people = withContext(Dispatchers.IO) { runCatching { Cloud.users() }.getOrDefault(emptyList()) }
                .filter { it.id != access.userId }
        }
        val valid = existing != null || name.isNotBlank()
        AlertDialog(
            onDismissRequest = { if (!busy) creating = false },
            title = { Text("Nueva invitación") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().clickable { existing = null },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = existing == null, onClick = { existing = null })
                        Text("Persona nueva")
                    }
                    if (existing == null) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it.take(40) },
                            label = { Text("¿Para quién es?") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (people.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "O alguien que ya usa la app (por ejemplo, si cambió de teléfono): conserva sus playlists.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        people.forEach { u ->
                            Row(
                                Modifier.fillMaxWidth().clickable { existing = u },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = existing?.id == u.id, onClick = { existing = u })
                                Text(u.name + if (!u.active) " (bloqueado)" else "")
                            }
                        }
                    }
                    val oldCodes = existing?.let { e -> invites.filter { it.user == e.id && it.revoked == 0L } }.orEmpty()
                    if (oldCodes.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            Modifier.fillMaxWidth().clickable { dropOld = !dropOld },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = dropOld, onCheckedChange = { dropOld = it })
                            Column {
                                Text("Dar de baja " + if (oldCodes.size == 1) "su código anterior (${oldCodes[0].pretty})" else "sus ${oldCodes.size} códigos anteriores")
                                Text(
                                    "El teléfono viejo deja de funcionar; sus playlists siguen igual.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = valid && !busy, onClick = {
                    busy = true
                    scope.launch {
                        val old = existing?.let { e -> invites.filter { it.user == e.id && it.revoked == 0L } }.orEmpty()
                        val r = withContext(Dispatchers.IO) { runCatching { access.createInvite(name, existing) } }
                        var dropped = emptySet<String>()
                        if (r.isSuccess && dropOld && old.isNotEmpty()) {
                            dropped = withContext(Dispatchers.IO) {
                                old.filter { runCatching { access.revoke(it.code) }.isSuccess }.map { it.code }.toSet()
                            }
                            if (dropped.size < old.size) notify("No se pudo dar de baja algún código viejo. Revisá la conexión.")
                        }
                        busy = false
                        r.onSuccess {
                            creating = false
                            created = it
                            invites = listOf(it) + invites.filter { i -> i.code !in dropped }
                        }.onFailure { notify("No se pudo crear el código. Revisá la conexión.") }
                    }
                }) { Text(if (busy) "Creando…" else "Crear código") }
            },
            dismissButton = { TextButton(onClick = { creating = false }, enabled = !busy) { Text("Cancelar") } },
        )
    }

    created?.let { inv ->
        AlertDialog(
            onDismissRequest = { created = null },
            title = { Text("Código para ${inv.name}") },
            text = {
                Column {
                    Text(
                        inv.pretty,
                        style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Sirve para un solo teléfono. Mandáselo junto con el link de descarga.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { share(context, inv); created = null }) { Text("Compartir") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Código Alfa Music", inv.pretty))
                    notify("Código copiado")
                    created = null
                }) { Text("Copiar") }
            },
        )
    }

    revoking?.let { inv ->
        val hasOther = inv.user.isNotBlank() &&
            invites.any { it.user == inv.user && it.code != inv.code && it.revoked == 0L }
        AlertDialog(
            onDismissRequest = { revoking = null },
            title = {
                Text(if (hasOther) "¿Dar de baja el código ${inv.pretty}?" else "¿Revocar el acceso de ${inv.name}?")
            },
            text = {
                Text(
                    if (hasOther) "Ese teléfono (${inv.model.ifBlank { "sin activar" }}) deja de funcionar. " +
                        "${inv.name} sigue con su otro código y conserva sus playlists."
                    else "La próxima vez que abra la app con internet, le va a pedir un código nuevo."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    revoking = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { access.revoke(inv.code) } }.isSuccess
                        if (ok) {
                            notify(if (hasOther) "Código dado de baja" else "Acceso revocado: ya no aparece en la lista")
                            refresh()
                        } else notify("No se pudo revocar. Revisá la conexión.")
                    }
                }) { Text("Revocar") }
            },
            dismissButton = { TextButton(onClick = { revoking = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun InviteRow(inv: Invite, latest: Int?, main: Boolean, onShare: () -> Unit, onRevoke: () -> Unit, live: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = if (main) 16.dp else 32.dp, end = 4.dp, top = if (main) 4.dp else 0.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (main) Text(inv.name, style = MaterialTheme.typography.bodyLarge)
            if (live != null) Text(
                live,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                color = if (live.startsWith("🟢")) androidx.compose.ui.graphics.Color(0xFF1E9E4A) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Text(
                if (main) inv.pretty else "Otro código: ${inv.pretty}",
                style = MaterialTheme.typography.bodySmall,
                color = if (main) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
            )
            Text(
                status(inv),
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    inv.revoked > 0 -> MaterialTheme.colorScheme.error
                    inv.activated > 0 && main -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (inv.revoked == 0L && inv.tv.isNotBlank()) Text(
                "📺 También en la tele (${inv.tvModel.ifBlank { "tele" }})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (inv.revoked == 0L && inv.activated > 0) {
                val outdated = latest != null && inv.version in 1 until latest
                Text(
                    usage(inv, latest),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (main && (outdated || inv.version == 0)) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (inv.revoked == 0L && inv.activated == 0L) {
            IconButton(onClick = onShare) {
                Icon(Icons.Default.Share, contentDescription = "Compartir código")
            }
        }
        if (inv.revoked == 0L) {
            if (main) IconButton(onClick = onRevoke) {
                Icon(Icons.Default.Block, contentDescription = "Revocar")
            } else TextButton(onClick = onRevoke) { Text("Dar de baja") }
        }
    }
}

private fun usage(inv: Invite, latest: Int?): String {
    val version = when {
        inv.version == 0 -> "Versión desconocida (todavía no actualizó)"
        latest != null && inv.version < latest -> "Versión ${inv.version} · desactualizada (la última es la $latest)"
        else -> "Versión ${inv.version} · al día"
    }
    if (inv.seen == 0L) return version
    val days = ((System.currentTimeMillis() - inv.seen) / 86_400_000L).toInt()
    val seen = when {
        days <= 0 -> "usó la app hoy"
        days == 1 -> "usó la app ayer"
        days < 30 -> "usó la app hace $days días"
        else -> "usó la app el " + SimpleDateFormat("d/M/yyyy", Locale("es", "UY")).format(Date(inv.seen))
    }
    return "$version · $seen"
}

private fun status(inv: Invite): String {
    val fmt = SimpleDateFormat("d/M/yyyy", Locale("es", "UY"))
    return when {
        inv.revoked > 0 -> "Revocado el ${fmt.format(Date(inv.revoked))}"
        inv.activated > 0 -> "Activado en ${inv.model.ifBlank { "un teléfono" }} el ${fmt.format(Date(inv.activated))}"
        else -> "Pendiente · creado el ${fmt.format(Date(inv.created))}"
    }
}

private fun share(context: Context, inv: Invite) {
    val text = "Te invito a Alfa Music 🎵\n\n1. Descargá la app: $DOWNLOAD_LINK\n" +
        "2. Copiá este mensaje y abrí la app: el código ${inv.pretty} se completa solo.\n\n(Sirve para un solo teléfono)"
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Compartir invitación").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

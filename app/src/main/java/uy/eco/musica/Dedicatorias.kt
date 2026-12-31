package uy.eco.musica

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.material3.Checkbox
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Un tema que alguien le dedicó a otra persona del grupo. */
data class Dedication(
    val id: String,
    val from: String,
    val fromName: String,
    val to: String,
    val song: Song,
    val text: String,
    val created: Long,
)

/**
 * Dedicatorias: se guardan en Firebase (`dedicatorias`). El teléfono de quien la recibe se
 * fija cada 15 minutos (y al abrir la app) si tiene nuevas, y avisa con una notificación.
 */
object Dedications {
    private const val CHANNEL = "dedicatorias"
    const val EXTRA_OPEN = "abrir_dedicatorias"
    private const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000 // las de más de un mes ya no se muestran

    /** Pedido de mostrar las recibidas (desde la notificación). */
    val openRequest = mutableStateOf(false)

    private val path get() = "${Cloud.groupPath}/dedicatorias"

    fun send(to: AppUser, song: Song, text: String) {
        val now = System.currentTimeMillis()
        val id = Cloud.newId(20)
        val cancion = JSONObject().put("mapValue", JSONObject().put("fields", JSONObject()
            .put("id", Cloud.str(song.id))
            .put("t", Cloud.str(song.title.take(150)))
            .put("a", Cloud.str(song.artist.take(100)))
            .put("d", JSONObject().put("integerValue", song.durationSec.toString()))
            .put("th", Cloud.str(song.thumb.orEmpty()))
            .put("art", Cloud.str(song.art.orEmpty()))))
        Cloud.commit(
            JSONObject().put(
                "update", JSONObject().put("name", "$path/$id").put(
                    "fields", JSONObject()
                        .put("de", Cloud.str(Cloud.userId))
                        .put("deNombre", Cloud.str(Cloud.userName.ifBlank { "Alguien" }.take(40)))
                        .put("para", Cloud.str(to.id))
                        .put("cancion", cancion)
                        .put("texto", Cloud.str(text.trim().take(140)))
                        .put("creada", JSONObject().put("integerValue", now.toString()))
                )
            ).put("currentDocument", JSONObject().put("exists", false))
        )
    }

    /** Las que me dedicaron (el último mes), la más nueva primero. */
    fun forMe(): List<Dedication> = query("para")

    /** Las que dedicué yo (el último mes), la más nueva primero. */
    fun byMe(): List<Dedication> = query("de")

    private fun query(field: String): List<Dedication> {
        if (Cloud.userId.isBlank()) return emptyList()
        val q = JSONObject().put(
            "structuredQuery", JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "dedicatorias")))
                .put("where", JSONObject().put("fieldFilter", JSONObject()
                    .put("field", JSONObject().put("fieldPath", field))
                    .put("op", "EQUAL")
                    .put("value", Cloud.str(Cloud.userId))))
        )
        val res = JSONArray(Cloud.http("POST", "${Cloud.API}${Cloud.groupPath}:runQuery", q.toString()))
        val out = mutableListOf<Dedication>()
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        for (i in 0 until res.length()) {
            val d = res.optJSONObject(i)?.optJSONObject("document") ?: continue
            val f = d.optJSONObject("fields") ?: continue
            fun s(o: JSONObject?, k: String) = o?.optJSONObject(k)?.optString("stringValue").orEmpty()
            val c = f.optJSONObject("cancion")?.optJSONObject("mapValue")?.optJSONObject("fields")
            val songId = s(c, "id").takeIf { it.length == 11 } ?: continue
            val created = f.optJSONObject("creada")?.optString("integerValue")?.toLongOrNull() ?: 0
            if (created < cutoff) continue
            out += Dedication(
                id = d.optString("name").substringAfterLast('/'),
                from = s(f, "de"),
                fromName = s(f, "deNombre").ifBlank { "Alguien" },
                to = s(f, "para"),
                song = Song(
                    songId, s(c, "t"), s(c, "a"),
                    c?.optJSONObject("d")?.optString("integerValue")?.toLongOrNull() ?: 0,
                    s(c, "th").ifBlank { null }, s(c, "art").ifBlank { null },
                ),
                text = s(f, "texto"),
                created = created,
            )
        }
        return out.sortedByDescending { it.created }
    }

    // ── Cuáles ya se avisaron / ya se vieron en la app (en este teléfono) ──

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("dedicatorias", Context.MODE_PRIVATE)
    private fun set(c: Context, key: String) = sp(c).getStringSet(key, emptySet()).orEmpty()
    private fun add(c: Context, key: String, ids: Collection<String>) =
        sp(c).edit().putStringSet(key, (set(c, key) + ids).toList().takeLast(300).toSet()).apply()

    fun unseen(c: Context, list: List<Dedication>) = list.filter { it.id !in set(c, "vistas") }
    fun markSeen(c: Context, list: List<Dedication>) {
        add(c, "vistas", list.map { it.id }); add(c, "avisadas", list.map { it.id })
    }

    /**
     * Con la app a la vista: si hay nuevas, se muestran ahí mismo (sin notificación).
     * Se llama cada minuto mientras la app está abierta.
     */
    fun checkForeground(c: Context) {
        val fresh = unseen(c, forMe()).filter { it.id !in set(c, "avisadas") }
        if (fresh.isEmpty()) return
        add(c, "avisadas", fresh.map { it.id })
        openRequest.value = true
    }

    @Volatile private var lastCheck = 0L

    /** Revisa como mucho una vez por minuto (lo llaman el servicio mientras suena y la revisión de fondo). */
    fun checkThrottled(c: Context) {
        val now = System.currentTimeMillis()
        if (now - lastCheck < 55_000) return
        lastCheck = now
        runCatching { checkAndNotify(c) }
    }

    /** Revisa si hay dedicatorias nuevas y avisa con una notificación por cada una. */
    fun checkAndNotify(c: Context) {
        val fresh = forMe().filter { it.id !in set(c, "avisadas") && it.id !in set(c, "vistas") }
        if (fresh.isEmpty()) return
        fresh.take(5).forEach { notify(c, it) }
        add(c, "avisadas", fresh.map { it.id })
    }

    private fun notify(ctx: Context, d: Dedication) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Dedicatorias", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            ctx, 40,
            Intent(ctx, MainActivity::class.java).putExtra(EXTRA_OPEN, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = "«${d.song.title}» — ${d.song.artist}" + if (d.text.isNotBlank()) "\n“${d.text}”" else ""
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("${d.fromName} te dedicó un tema 🎁")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { nm.notify(1000 + (d.id.hashCode() and 0xFFFF), n) }
    }

    /** Deja programada la revisión cada 15 minutos (con internet). */
    fun schedule(c: Context) {
        val req = PeriodicWorkRequestBuilder<DedicationWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        runCatching {
            WorkManager.getInstance(c.applicationContext)
                .enqueueUniquePeriodicWork("dedicatorias", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/** La revisión en segundo plano. */
class DedicationWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val access = Access(applicationContext) // fija el usuario de este teléfono
        if (!Cloud.enabled || !access.activated || Cloud.userId.isBlank()) return@withContext Result.success()
        runCatching { Dedications.checkAndNotify(applicationContext) }
        Result.success()
    }
}

/** «Dedicar»: elegís a quién (una, varias o todas las personas) y escribís unas palabras. */
@Composable
fun DedicateDialog(song: Song, onDismiss: () -> Unit, notify: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<AppUser>?>(null) }
    val chosen = remember { mutableStateListOf<String>() }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        people = withContext(Dispatchers.IO) { runCatching { Cloud.users() }.getOrDefault(emptyList()) }
            .filter { it.id != Cloud.userId && it.active }
    }
    fun toggle(id: String) { if (id in chosen) chosen.remove(id) else chosen.add(id) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(Icons.Default.CardGiftcard, contentDescription = null) },
        title = { Text("Dedicar «${song.title}»", maxLines = 2, overflow = TextOverflow.Ellipsis) },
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
                    when {
                        p == null -> Text("Cargando…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        p.isEmpty() -> Text("No hay a quién dedicarle todavía.")
                        else -> p.forEach { u ->
                            Row(Modifier.fillMaxWidth().tvFocus().clickable { toggle(u.id) }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = u.id in chosen, onCheckedChange = { toggle(u.id) })
                                Text(u.name)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(140) },
                    label = { Text("Dedicatoria (opcional)") },
                    supportingText = { Text("${text.length}/140") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(enabled = chosen.isNotEmpty() && !busy, onClick = {
                val targets = people.orEmpty().filter { it.id in chosen }
                if (targets.isEmpty()) return@Button
                busy = true
                scope.launch {
                    // Una dedicatoria para cada persona (así cada una la ve en su teléfono).
                    val sent = withContext(Dispatchers.IO) {
                        targets.filter { t -> runCatching { Dedications.send(t, song, text) }.isSuccess }
                    }
                    busy = false
                    when {
                        sent.isEmpty() -> notify("No se pudo enviar. Revisá la conexión.")
                        sent.size < targets.size -> {
                            notify("Se envió a ${sent.joinToString { it.name }}, pero no a todos. Probá de nuevo con los que faltan.")
                            chosen.removeAll(sent.map { it.id })
                        }
                        else -> {
                            notify("Le dedicaste «${song.title}» a ${names(sent.map { it.name })} 🎁")
                            onDismiss()
                        }
                    }
                }
            }) { Text(if (busy) "Enviando…" else if (chosen.size > 1) "Dedicar a ${chosen.size}" else "Dedicar") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancelar") } },
    )
}

/** «Ana», «Ana y Beto», «Ana, Beto y 3 más». */
internal fun names(list: List<String>): String = when {
    list.size == 1 -> list[0]
    list.size == 2 -> "${list[0]} y ${list[1]}"
    list.size <= 4 -> list.dropLast(1).joinToString(", ") + " y " + list.last()
    else -> list.take(2).joinToString(", ") + " y ${list.size - 2} más"
}

/** «Te dedicaron»: las dedicatorias nuevas, con el botón para escuchar el tema. */
@Composable
fun ReceivedDialog(list: List<Dedication>, ui: PlayerUi, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.CardGiftcard, contentDescription = null) },
        title = { Text(if (list.size == 1) "${list[0].fromName} te dedicó un tema" else "Te dedicaron ${list.size} temas") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                list.forEach { d ->
                    if (list.size > 1) Text(d.fromName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Thumb(d.song.thumb, 52.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(d.song.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(d.song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        Button(onClick = { ui.playNow(d.song); onDismiss() }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(2.dp))
                            Text("Escuchar")
                        }
                    }
                    if (d.text.isNotBlank()) Text("“${d.text}”", fontStyle = FontStyle.Italic, style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/** Ruedita → «Dedicatorias»: las que te dedicaron y las que mandaste (el último mes). */
@Composable
fun DedicationsScreen(ui: PlayerUi, onClose: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    var received by remember { mutableStateOf<List<Dedication>?>(null) }
    var sent by remember { mutableStateOf<List<Dedication>?>(null) }
    var people by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val r = withContext(Dispatchers.IO) {
            runCatching { Triple(Dedications.forMe(), Dedications.byMe(), Cloud.users().associate { it.id to it.name }) }
        }
        r.onSuccess { (a, b, n) -> received = a; sent = b; people = n }.onFailure { error = true }
    }
    androidx.activity.compose.BackHandler(onBack = onClose)
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.IconButton(onClick = onClose, modifier = Modifier.tvFocus(CircleShape)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                    Text("Dedicatorias", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                androidx.compose.material3.TabRow(selectedTabIndex = tab) {
                    listOf("Recibidas", "Enviadas").forEachIndexed { i, t ->
                        androidx.compose.material3.Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }, modifier = Modifier.tvFocus())
                    }
                }
                val list = if (tab == 0) received else sent?.let { groupSent(it) }
                when {
                    error -> Text("No se pudieron cargar. Revisá la conexión.", Modifier.padding(24.dp))
                    list == null -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.CircularProgressIndicator()
                    }
                    list.isEmpty() -> EmptyState(Icons.Default.CardGiftcard,
                        if (tab == 0) "Todavía no te dedicaron temas (se ven las del último mes)." else "Todavía no dedicaste temas (se ven las del último mes).")
                    else -> androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
                        if (tab == 0 && list.size > 1) item {
                            Button(
                                onClick = {
                                    ui.playPlaylist(Playlist("dedicatorias", "Temas que te dedicaron", "", 0, list.map { it.song }.distinctBy { it.id }, official = true))
                                    onClose()
                                },
                                modifier = Modifier.fillMaxWidth().padding(16.dp).tvFocus(RoundedCornerShape(50)),
                            ) { Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Escuchar todas") }
                        }
                        items(list.size) { i ->
                            val d = list[i]
                            val who = if (tab == 0) "De ${d.fromName}" else "Para " + names(d.to.split(",").map { people[it] ?: "alguien" })
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text("$who · ${whenText(d.created)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Thumb(d.song.thumb, 52.dp)
                                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                        Text(d.song.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(d.song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    androidx.compose.material3.FilledTonalIconButton(onClick = { ui.playNow(d.song); onClose() }, modifier = Modifier.tvFocus(CircleShape)) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Escuchar")
                                    }
                                }
                                if (d.text.isNotBlank()) Text("“${d.text}”", fontStyle = FontStyle.Italic, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Las mandadas a varios a la vez (mismo tema y texto, en el mismo minuto) se muestran juntas. */
private fun groupSent(list: List<Dedication>): List<Dedication> =
    list.groupBy { Triple(it.song.id, it.text, it.created / 60_000) }.values
        .map { g -> g.first().copy(to = g.joinToString(",") { it.to }) }
        .sortedByDescending { it.created }

/** «hoy 9:57», «ayer 15:24», «28/12 10:30». */
private fun whenText(ms: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val t = java.time.Instant.ofEpochMilli(ms).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    val hm = "%d:%02d".format(t.hour, t.minute)
    return when (t.toLocalDate()) {
        today -> "hoy $hm"
        today.minusDays(1) -> "ayer $hm"
        else -> "%d/%d %s".format(t.dayOfMonth, t.monthValue, hm)
    }
}

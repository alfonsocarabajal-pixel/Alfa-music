package uy.eco.musica.pc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.eco.musica.api.Song
import uy.eco.musica.karaoke.Alignment as LyricSync
import kotlin.math.abs

@Composable
fun KaraokeTab() {
    val cur = Player.current
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(cur?.key) { if (cur?.karaokeQuery != null) searching = false }
    if (cur?.karaokeQuery != null && !searching) LyricsView(cur.song, cur.karaokeQuery, onSearch = { searching = true })
    else KaraokeSearch()
}

@Composable
private fun KaraokeSearch() {
    var query by remember { mutableStateOf(Store.get("karaoke_busqueda")) }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var last by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2 || q.equals(last, true)) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250)
        suggestions = withContext(Dispatchers.IO) { runCatching { Motor.impl.suggestions(q) }.getOrDefault(emptyList()) }.take(8)
    }

    fun search(text: String = query) {
        val q = text.trim()
        if (q.isEmpty()) return
        query = q; last = q; suggestions = emptyList(); loading = true
        Store.put("karaoke_busqueda", q)
        scope.launch {
            results = withContext(Dispatchers.IO) {
                // Primero las instrumentales oficiales (las que mejor coinciden con la letra).
                val official = runCatching { Motor.impl.search("$q instrumental") }.getOrDefault(emptyList())
                    .filter { it.title.contains("instrumental", true) || it.title.contains("karaoke", true) }.take(3)
                val karaoke = runCatching { Motor.impl.searchKaraoke(q) }.getOrDefault(emptyList())
                (official + karaoke).distinctBy { it.id }
            }
            loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().padding(16.dp)) {
            OutlinedTextField(
                query, { query = it }, singleLine = true, shape = RoundedCornerShape(28.dp),
                placeholder = { Text("¿Qué querés cantar?") }, leadingIcon = { Icon(Icons.Default.Mic, null) },
                trailingIcon = { Icon(Icons.Default.Search, "Buscar") },
                modifier = Modifier.fillMaxWidth().onKeyEvent { if (it.key == Key.Enter) { search(); true } else false },
            )
            DropdownMenu(suggestions.isNotEmpty(), { suggestions = emptyList() }) {
                suggestions.forEach { s -> DropdownMenuItem(text = { Text(s) }, onClick = { search(s) }) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                results.isEmpty() -> Text("Buscá una canción para cantar: te muestro sus versiones karaoke.", Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(results, key = { it.id }) { s ->
                        SongRow(s.thumb, s.title, listOf(s.artist, formatTime(s.durationSec)).filter { it.isNotBlank() }.joinToString(" · "),
                            Player.current?.song?.id == s.id, onClick = { Player.playKaraoke(s, query) })
                    }
                }
            }
        }
    }
}

/** La letra grande, sincronizada sola con la versión que suena (misma lógica que el celular). */
@Composable
private fun LyricsView(song: Song, typed: String, onSearch: () -> Unit) {
    var match by remember(song.id) { mutableStateOf<LyricsMatch?>(null) }
    var loading by remember(song.id) { mutableStateOf(true) }
    var alignment by remember(song.id) { mutableStateOf<LyricSync?>(null) }
    var synced by remember(song.id) { mutableStateOf<Boolean?>(null) }
    var adjust by remember(song.id) { mutableLongStateOf(0L) }
    var adjusted by remember(song.id) { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    val list = rememberLazyListState()

    LaunchedEffect(song.id) {
        val dur = song.durationSec
        coroutineScope {
            val memory = async(Dispatchers.IO) { runCatching { KaraokePc.remembered(song.id) }.getOrNull() }
            val karaoke = async(Dispatchers.IO, start = CoroutineStart.LAZY) { runCatching { KaraokePc.load(song.id, 80, 1_750_000) }.getOrNull() }
            launch { if (memory.await()?.current != true) karaoke.start() }
            val options = withContext(Dispatchers.IO) { runCatching { Lyrics.candidates(song.title, song.artist, typed) }.getOrDefault(emptyList()) }
            match = options.minByOrNull { abs(it.durationSec - dur) }
            loading = false
            if (options.isEmpty()) { karaoke.cancel(); return@coroutineScope }
            val saved = memory.await()
            val savedLyrics = saved?.takeIf { it.current }?.let { s -> options.firstOrNull { abs(it.durationSec - s.lyricsDurSec) <= 1 } }
            if (saved != null && savedLyrics != null) {
                karaoke.cancel()
                match = savedLyrics
                if (saved.ok) alignment = saved.alignment
                synced = saved.ok
                return@coroutineScope
            }
            KaraokePc.guess(song, dur, options)?.let { (m, a) -> match = m; alignment = a; synced = true }
            val out = withContext(Dispatchers.IO) { KaraokePc.analyze(song, options) { runCatching { kotlinx.coroutines.runBlocking { karaoke.await() } }.getOrNull() } }
            val a = out.alignment
            if (a != null && out.lyrics != null) { match = out.lyrics; alignment = a; synced = true }
            else if (alignment == null) synced = false
            val fin = alignment
            KaraokePc.remember(song, KaraokePc.Saved(fin?.lagMs ?: 0, fin?.ratio ?: 1.0, (match ?: options.first()).durationSec, fin != null, false, KaraokePc.VERSION), out.detail)
        }
    }

    LaunchedEffect(adjust, adjusted) {
        val a = alignment ?: return@LaunchedEffect
        val m = match ?: return@LaunchedEffect
        if (!adjusted) return@LaunchedEffect
        delay(3000)
        KaraokePc.remember(song, KaraokePc.Saved(a.lagMs + adjust, a.ratio, m.durationSec, true, true, KaraokePc.VERSION), "ajustada a mano")
    }

    LaunchedEffect(song.id) { while (true) { pos = Player.engine.positionMs; delay(200) } }

    val lines = match?.lines
    val current = alignment?.takeIf { synced == true }?.let { a -> lines?.indexOfLast { a.karaokeTimeMs(it.timeMs) + adjust <= pos } } ?: -1
    LaunchedEffect(current) { if (current >= 0) list.animateScrollToItem((current - 3).coerceAtLeast(0)) }

    Box(Modifier.fillMaxSize()) {
        BlurredArt(song.thumb, Modifier.fillMaxSize(), 0.6f)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(song.title, color = Color.White, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1)
                TextButton(onClick = onSearch) { Text("Buscar otra") }
            }
            if (lines != null) when (synced) {
                null -> Text("Sincronizando la letra con esta versión…", color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                true -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { adjust -= 500; adjusted = true }) { Text("−½ s") }
                    Text("✓ sincronizada", color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = { adjust += 500; adjusted = true }) { Text("+½ s") }
                }
                false -> Text("Esta versión no coincide con la letra: se muestra sin seguimiento.", color = Color.White.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    lines == null -> Text("No encontré la letra sincronizada de esta canción.", Modifier.align(Alignment.Center), color = Color.White.copy(alpha = 0.7f))
                    else -> LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 160.dp)) {
                        itemsIndexed(lines) { i, l ->
                            val active = i == current
                            Text(
                                l.text.ifBlank { "♪" },
                                fontSize = if (active) 40.sp else 28.sp,
                                lineHeight = if (active) 48.sp else 36.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = when {
                                    active -> MaterialTheme.colorScheme.primary
                                    synced == true && i < current -> Color.White.copy(alpha = 0.4f)
                                    else -> Color.White
                                },
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

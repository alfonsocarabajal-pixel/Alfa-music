package uy.eco.musica

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun EcoScreen(ui: PlayerUi, access: Access) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>("Buscá una canción o un artista") }
    // Pestaña Música: muestra la cola; al buscar, los resultados toman su lugar hasta volver.
    var showResults by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var recent by remember { mutableStateOf(RecentSearches.load(context)) }
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = Buscar, 1 = Playlists, 2 = Invitaciones
    var openPlaylist by rememberSaveable { mutableStateOf<String?>(null) }
    var showSave by remember { mutableStateOf(false) }
    var addTarget by remember { mutableStateOf<Song?>(null) }
    val onAdd: ((Song) -> Unit)? = if (Cloud.enabled) ({ addTarget = it }) else null
    var autoOpened by rememberSaveable { mutableStateOf(false) }
    val lists = remember { SharedLists() }
    val artistas = remember { ArtistasState() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var lastSearched by rememberSaveable { mutableStateOf("") }
    val notify: (String) -> Unit = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
    // Abrir algo de «Seguir escuchando»: una playlist o un disco de la pestaña Artistas.
    val openFromRecent: (String) -> Unit = { id ->
        if (id.startsWith(ArtistasState.PREFIX)) { artistas.openAlbum = id.removePrefix(ArtistasState.PREFIX); tab = 5 }
        else { tab = 1; openPlaylist = id }
    }
    var nowPlaying by rememberSaveable { mutableStateOf(false) }
    var tonos by remember { mutableStateOf(false) }
    var dedicatorias by remember { mutableStateOf(false) }
    var showPrefs by remember { mutableStateOf(false) }
    var identify by remember { mutableStateOf(false) }
    var tvScreen by remember { mutableStateOf(false) }
    // En la tele: «Atrás» lleva el foco a los controles de arriba (en vez de bajar toda la lista).
    val isTv = remember { Presences.isTv(context) }
    val playFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var topFocused by remember { mutableStateOf(false) }
    // Modo paisaje (tele): arranca solo después de 1 minuto sin tocar el control mientras suena música.
    var landscape by remember { mutableStateOf(false) }
    var effects by remember { mutableStateOf(false) }
    if (isTv) LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            if (landscape || effects || !ui.isPlaying || Landscapes.idleMs() < 60_000) continue
            when (Landscapes.idleMode(context)) {
                "paisajes" -> if (Landscapes.list(context).isNotEmpty()) landscape = true
                "efectos" -> effects = true
            }
        }
    }
    // Busca teles con Alfa Music en el wifi mientras la app está abierta.
    androidx.compose.runtime.DisposableEffect(Unit) {
        TvRemote.startDiscovery(context)
        onDispose { TvRemote.stopDiscovery(context) }
    }
    val tvMessage = TvRemote.message.value
    LaunchedEffect(tvMessage) {
        tvMessage?.let { snackbar.showSnackbar(it); TvRemote.message.value = null }
    }
    var dedicate by remember { mutableStateOf<Song?>(null) }
    var received by remember { mutableStateOf<List<Dedication>>(emptyList()) }
    // Dedicatorias nuevas: al abrir la app (o desde su notificación) se muestran.
    val openDedications = Dedications.openRequest.value
    LaunchedEffect(openDedications) {
        if (!Cloud.enabled) return@LaunchedEffect
        val all = withContext(Dispatchers.IO) { runCatching { Dedications.forMe() }.getOrDefault(emptyList()) }
        val fresh = Dedications.unseen(context, all)
        received = if (fresh.isNotEmpty()) fresh else if (openDedications) all.take(3) else emptyList()
        Dedications.openRequest.value = false
    }

    // Al abrir la app con una cola guardada, se muestra directamente.
    LaunchedEffect(ui.queue.isNotEmpty()) {
        if (!autoOpened && ui.queue.isNotEmpty()) {
            autoOpened = true
            tab = 0
            showResults = false
        }
    }

    // Pedido de abrir una pestaña (widget o accesos del ícono).
    val navRequest = Nav.request.value
    LaunchedEffect(navRequest) {
        val r = navRequest ?: return@LaunchedEffect
        Nav.request.value = null
        autoOpened = true // no tapar la pestaña pedida con la cola
        if (r == Nav.QUEUE) { tab = 0; showResults = false }
        else {
            tab = r
            openPlaylist = null
        }
    }

    // Sugerencias mientras se escribe (con una pausa corta para no consultar en cada tecla).
    LaunchedEffect(query, focused) {
        val q = query.trim()
        if (!focused || q.length < 2 || q.equals(lastSearched, ignoreCase = true)) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        suggestions = withContext(Dispatchers.IO) {
            runCatching { Repo.suggestions(q) }.getOrDefault(suggestions)
        }
    }

    fun search(text: String = query) {
        val q = text.trim()
        if (q.isEmpty()) return
        query = q
        lastSearched = q
        showResults = true
        recent = RecentSearches.add(context, q)
        suggestions = emptyList()
        focusManager.clearFocus()
        keyboard?.hide()
        tab = 0
        loading = true
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Repo.search(q) } }
            loading = false
            result
                .onSuccess {
                    results = it
                    if (it.isEmpty()) message = "Sin resultados"
                }
                .onFailure {
                    ErrorLog.report("Buscar", "«$q» · ${ErrorLog.describe(it)}")
                    results = emptyList()
                    message = "No se pudo buscar. Revisá la conexión o probá de nuevo."
                }
        }
    }

    BackHandler(enabled = focused && suggestions.isNotEmpty()) { focusManager.clearFocus() }
    BackHandler(enabled = isTv && ui.current != null && !topFocused && !nowPlaying) {
        runCatching { playFocus.requestFocus() }
    }
    BackHandler(enabled = tab == 0 && showResults) { showResults = false }
    BackHandler(enabled = tab == 1 && openPlaylist != null) { openPlaylist = null }

    // Las pestañas, en el orden en que se ven (también para deslizar el dedo entre ellas).
    // 0 = Buscar, 1 = Playlists, 5 = Artistas, 4 = Radios, 3 = Karaoke, 2 = Invitaciones (solo admin)
    val tabs = buildList {
        add(0 to "Música")
        add(1 to "Playlists")
        if (Cloud.enabled) add(5 to "Artistas")
        add(4 to "Radios")
        add(3 to "Karaoke")
        if (access.isAdmin && !Presences.isTv(context)) add(2 to "Invitaciones") // en la tele no se muestra
    }
    val pager = rememberPagerState(initialPage = tabs.indexOfFirst { it.first == tab }.coerceAtLeast(0)) { tabs.size }
    // Tocar una pestaña (o abrirla desde el widget) mueve las páginas; deslizar cambia la pestaña.
    LaunchedEffect(tab) {
        val i = tabs.indexOfFirst { it.first == tab }.coerceAtLeast(0)
        if (pager.currentPage != i) pager.animateScrollToPage(i)
    }
    LaunchedEffect(pager.settledPage) {
        tabs.getOrNull(pager.settledPage)?.first?.let { if (it != tab) tab = it }
    }

    // La pestaña Buscar.
    @Composable
    fun SearchResults() {
        Box(Modifier.fillMaxSize()) {
            when {
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                results.isEmpty() -> Text(
                    message.orEmpty(),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(32.dp),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> LazyColumn(Modifier.fillMaxSize()) {
                    if (ui.queue.isNotEmpty()) item {
                        AssistChip(
                            onClick = { showResults = false },
                            label = { Text("Volver a la cola (${ui.queue.size})") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                            modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                        )
                    }
                    items(results, key = { it.id }) { song ->
                        SongRow(
                            thumb = song.thumb,
                            title = song.title,
                            subtitle = listOf(song.artist, formatTime(song.durationSec))
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            highlighted = ui.current?.mediaId == song.id,
                            onClick = { ui.playNow(song) },
                            playing = if (ui.current?.mediaId == song.id) ui.isPlaying else null,
                        ) {
                            if (onAdd != null) {
                                IconButton(onClick = { onAdd(song) }) {
                                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Agregar a playlist")
                                }
                            }
                            IconButton(onClick = { ui.enqueue(song) }) {
                                Icon(Icons.Default.Add, contentDescription = "Agregar a la cola")
                            }
                        }
                    }
                }
            }
        }
    }

    AppBackground {
    Scaffold(
        containerColor = Color.Transparent,
        // Con el fondo transparente hay que decirle el color del texto (si no, queda negro).
        contentColor = MaterialTheme.colorScheme.onBackground,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Surface(color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
              Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .statusBarsPadding()
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .onFocusChanged { focused = it.isFocused },
                    placeholder = { Text("Canciones o artistas") },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        // Del 24/12 al 1/1: arbolito de Navidad (tocalo).
                        if (query.isEmpty() && isChristmas()) {
                            ChristmasTree(onClick = { notify(if (java.time.LocalDate.now().dayOfMonth in 24..25) "¡Feliz Navidad! 🎄 Que la pases lindo con buena música." else "¡Felices fiestas! 🎄 Que arranques el año con buena música.") })
                        }
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = ""; lastSearched = ""; showResults = false }) {
                                Icon(Icons.Default.Close, contentDescription = "Borrar")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                )
                val selected = tabs.indexOfFirst { it.first == tab }.coerceAtLeast(0)
                val tabContent: @Composable () -> Unit = {
                    tabs.forEach { (id, label) ->
                        Tab(
                            selected = tab == id,
                            onClick = {
                                if (id == 1 && tab == 1) openPlaylist = null
                                if (id == 0 && tab == 0) showResults = false // tocarla de nuevo vuelve a la cola
                                tab = id
                            },
                        ) {
                            // Poco margen a los costados: así las cuatro pestañas entran en la pantalla.
                            Text(
                                label,
                                maxLines = 1,
                                softWrap = false,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (tab == id) FontWeight.ExtraBold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = if (tabs.size > 4) 12.dp else 2.dp, vertical = 14.dp),
                            )
                        }
                    }
                }
                // A la derecha de las pestañas, la ruedita de Preferencias.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        // Con muchas pestañas, se deslizan para que no se corten.
                        if (tabs.size > 4) ScrollableTabRow(
                            selectedTabIndex = selected, edgePadding = 8.dp,
                            containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground, divider = {},
                        ) { tabContent() }
                        else TabRow(selectedTabIndex = selected, containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground, divider = {}) { tabContent() }
                    }
                    TvButton(pause = { ui.controller?.pause() })
                    if (!isTv) CastButton()
                    IconButton(onClick = { showPrefs = true }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Settings, contentDescription = "Preferencias")
                    }
                }
                // En la tele: tarjeta flotante con lo que suena, debajo de las pestañas.
                if (isTv) TvNowBar(ui, playFocus, onFocusInside = { topFocused = it }, onOpen = { nowPlaying = true },
                    onLandscape = if (Landscapes.list(context).isNotEmpty()) ({ landscape = true }) else null,
                    onEffects = { effects = true })
                UpdateBanner()
                GreetingBanner(access.displayName)
              }
            }
        },
        bottomBar = {
            if (TvRemote.connected.value != null) TvMiniPlayer(onOpen = { tvScreen = true })
            else if (ui.current != null && !isTv) {
                MiniPlayer(ui, onOpen = { nowPlaying = true })
            }
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            when {
                focused && suggestions.isNotEmpty() -> SuggestionList(
                    options = suggestions,
                    onPick = { search(it) },
                )
                else -> HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { tabs[it].first }) { page ->
                    Box(Modifier.fillMaxSize()) {
                        when (tabs[page].first) {
                            2 -> InvitesScreen(access, notify)
                            5 -> ArtistsScreen(artistas, ui, lists, onAdd, notify)
                            3 -> KaraokeScreen(ui)
                            4 -> RadiosScreen(ui, onIdentify = { identify = true })
                            1 -> {
                                val id = openPlaylist
                                if (id == null) PlaylistsList(
                                    lists,
                                    current = ui.loadedId,
                                    access = access,
                                    onOpen = { openPlaylist = it },
                                    notify = notify,
                                )
                                else PlaylistDetail(id, lists, ui, access, onBack = { openPlaylist = null }, notify = notify)
                            }
                            else -> when {
                                showResults || loading -> SearchResults()
                                // Con una radio sonando, Música sigue mostrando lo de streaming (en pausa).
                                ui.stationsMode && ui.pausedMusic != null -> PausedMusicList(ui, onOpenPlaylist = openFromRecent)
                                ui.stationsMode -> RecentList(ui, recent, onPick = { search(it) }, onClear = { RecentSearches.clear(context); recent = emptyList() },
                                    onOpenPlaylist = openFromRecent)
                                ui.queue.isNotEmpty() -> QueueList(ui, onSave = if (Cloud.enabled) ({ showSave = true }) else null, onAdd = onAdd,
                                    onOpenPlaylist = openFromRecent)
                                else -> RecentList(ui, recent, onPick = { search(it) }, onClear = { RecentSearches.clear(context); recent = emptyList() },
                                    onOpenPlaylist = openFromRecent)
                            }
                        }
                    }
                }
            }
        }
    }

    // Pantallas grandes, encima de todo.
    if (nowPlaying) NowPlayingScreen(ui, onClose = { nowPlaying = false }, onQueue = { nowPlaying = false; tab = 0; showResults = false },
        onIdentify = { identify = true }, onDedicate = if (Cloud.enabled) ({ dedicate = it }) else null)
    if (Look.karaokeFull && ui.current?.karaokeQuery != null) KaraokeFullScreen(ui)
    if (tvScreen) TvRemoteScreen(onClose = { tvScreen = false })
    if (landscape) LandscapeScreen(ui, onExit = { landscape = false; Landscapes.touch() })
    if (effects) EffectsScreen(ui, onExit = { effects = false; Landscapes.touch() })
    } // AppBackground

    if (showPrefs) PreferencesDialog(
        onDismiss = { showPrefs = false },
        onRingtone = if (Presences.isTv(context)) null else ({ showPrefs = false; tonos = true }),
        onDedications = if (Cloud.enabled) ({ showPrefs = false; dedicatorias = true }) else null,
    )
    if (dedicatorias) DedicationsScreen(ui, onClose = { dedicatorias = false })
    if (tonos) TonosScreen(ui, notify, onClose = { tonos = false })
    if (identify) IdentifyDialog(ui, onAdd = onAdd, onDismiss = { identify = false })
    dedicate?.let { s -> DedicateDialog(s, onDismiss = { dedicate = null }, notify = notify) }
    if (received.isNotEmpty()) ReceivedDialog(received, ui, onDismiss = {
        Dedications.markSeen(context, received)
        received = emptyList()
    })
    if (showSave) {
        SaveQueueDialog(ui, lists, onDismiss = { showSave = false }, notify = notify)
    }
    addTarget?.let { song ->
        AddToPlaylistDialog(song, ui, lists, onDismiss = { addTarget = null }, notify = notify)
    }
}

/** Aviso de versión nueva, con descarga e instalación dentro de la app. */
@Composable
private fun UpdateBanner() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<Updater.Release?>(null) }
    var dismissed by rememberSaveable { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { release = withContext(Dispatchers.IO) { Updater.check() } }

    val r = release ?: return
    if (dismissed) return

    fun start() {
        if (!Updater.canInstall(context)) {
            note = "Activá «Permitir de esta fuente» y volvé a tocar Actualizar."
            Updater.openInstallPermission(context)
            return
        }
        note = null
        progress = 0f
        scope.launch {
            // Si ya se descargó sola en segundo plano (y es esta misma versión), se instala enseguida.
            val file = Updater.ready(context, r.version)?.second ?: withContext(Dispatchers.IO) {
                runCatching { Updater.download(context, r) { p -> progress = p } }
                    .onFailure { ErrorLog.report("Actualizar", "Descarga v${r.version} · ${ErrorLog.describe(it)}") }
                    .getOrNull()
            }
            progress = null
            if (file == null) {
                note = "No se pudo descargar. Revisá la conexión y probá de nuevo."
            } else {
                val opened = runCatching { withContext(Dispatchers.IO) { Updater.install(context.applicationContext, file) } }
                    .onFailure { ErrorLog.report("Actualizar", "Instalar v${r.version} · ${ErrorLog.describe(it)}") }
                    .isSuccess
                note = if (opened) "Instalando… Si Android te pide confirmar, tocá «Actualizar» o «Instalar»."
                else "No se pudo abrir el instalador. Instalala desde el link de descarga."
            }
        }
    }

    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (progress == null) "Hay una versión nueva de Alfa Music" else "Descargando la actualización…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                )
                if (progress == null) {
                    TextButton(onClick = { dismissed = true }) { Text("Más tarde") }
                    TextButton(onClick = { start() }) { Text("Actualizar") }
                }
            }
            progress?.let { p ->
                LinearProgressIndicator(
                    progress = { p },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, end = 8.dp),
                )
            }
            note?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

/** Lista de sugerencias debajo del buscador. */
@Composable
internal fun SuggestionList(options: List<String>, onPick: (String) -> Unit) {
    Surface(Modifier.fillMaxSize(), tonalElevation = 1.dp) {
        LazyColumn(Modifier.fillMaxSize()) {
            items(options) { text ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(text) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SongRow(
    thumb: String?,
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    art: (@Composable () -> Unit)? = null,
    playing: Boolean? = null, // no null: es el tema que suena (se ven las barritas)
    action: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (highlighted) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surface
            )
            .tvFocus(RoundedCornerShape(0.dp))
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (art != null) art() else Thumb(thumb, 52.dp)
            if (playing != null) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.45f))
                )
                EqBars(playing, Color.White, Modifier.size(width = 15.dp, height = 18.dp))
            }
        }
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (highlighted) FontWeight.SemiBold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        action()
    }
}

@Composable
private fun MiniPlayer(ui: PlayerUi, onOpen: () -> Unit) {
    val item = ui.current ?: return
    var progress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(ui.controller, item.mediaId) {
        while (true) {
            ui.controller?.let { c ->
                val d = c.duration
                progress = if (d > 0) (c.currentPosition.toFloat() / d).coerceIn(0f, 1f) else 0f
            }
            delay(500)
        }
    }

    // Barra flotante, con esquinas redondeadas y fondo apenas translúcido («de vidrio»).
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 10.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        modifier = Modifier
            .navigationBarsPadding()
            .padding(start = 10.dp, end = 10.dp, bottom = 8.dp, top = 4.dp),
    ) {
        Column {
            Row(
                Modifier
                    .clickable(onClick = onOpen) // tocar el reproductor abre «sonando ahora»
                    .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // La miniatura chica (la misma de la lista, ya cargada), no la carátula grande.
                Thumb(remember(item.mediaId) { item.toSong().thumb }, 44.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = 12.dp)
                ) {
                    Text(
                        item.mediaMetadata.title?.toString().orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.mediaMetadata.artist?.toString().orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (ui.buffering) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(onClick = { ui.previous() }) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Anterior")
                }
                IconButton(
                    onClick = { ui.toggle() },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                ) {
                    PlayPauseIcon(ui.isPlaying, MaterialTheme.colorScheme.onPrimary)
                }
                IconButton(onClick = { ui.next() }) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Siguiente")
                }
            }
            // Línea fina de progreso, dentro de la barra.
            Box(
                Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 6.dp)
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
    }
}

@Composable
private fun QueueList(ui: PlayerUi, onSave: (() -> Unit)?, onAdd: ((Song) -> Unit)?, onOpenPlaylist: (String) -> Unit) {
    val listState = rememberLazyListState()
    // Copia local mientras se arrastra, para que la lista se acomode al instante.
    var items by remember { mutableStateOf(ui.queue) }
    var dragKey by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val shown = if (dragKey != null) items else ui.queue
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val canDrag = !ui.stationsMode && shown.size > 1

    fun onDrag(dy: Float) {
        val key = dragKey ?: return
        dragOffset += dy
        val info = listState.layoutInfo.visibleItemsInfo
        val cur = info.firstOrNull { it.key == key } ?: return
        val center = cur.offset + dragOffset + cur.size / 2f
        val target = info.firstOrNull {
            it.key != key && it.key is Int && center.toInt() in it.offset until it.offset + it.size
        } ?: return
        val from = items.indexOfFirst { it.index == key }
        val to = items.indexOfFirst { it.index == target.key }
        if (from < 0 || to < 0) return
        items = items.toMutableList().apply { add(to, removeAt(from)) }
        dragOffset += cur.offset - target.offset
    }

    // Si se arrastra cerca del borde, la lista se desplaza sola.
    LaunchedEffect(dragKey) {
        while (dragKey != null) {
            val info = listState.layoutInfo
            val cur = info.visibleItemsInfo.firstOrNull { it.key == dragKey }
            if (cur != null) {
                val top = cur.offset + dragOffset
                val bottom = top + cur.size
                val edge = 80f
                val step = when {
                    top < info.viewportStartOffset + edge -> -18f
                    bottom > info.viewportEndOffset - edge -> 18f
                    else -> 0f
                }
                if (step != 0f) {
                    val used = listState.scrollBy(step)
                    if (used != 0f) onDrag(used)
                }
            }
            delay(16)
        }
    }

    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item(key = "seguir") { ContinueRow(ui, onOpenPlaylist) }
        item(key = "cabecera") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (ui.loadedName.isNotBlank()) ui.loadedName else "Tu cola",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${shown.size} canciones" + if (ui.shuffle) " · Aleatorio" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onSave != null && shown.isNotEmpty() && !ui.stationsMode) {
                    IconButton(onClick = onSave) {
                        Icon(Icons.Default.Save, contentDescription = "Guardar como playlist")
                    }
                }
                if (!ui.stationsMode) IconButton(onClick = { ui.toggleShuffle() }) {
                    Icon(
                        Icons.Default.Shuffle,
                        contentDescription = if (ui.shuffle) "Desactivar aleatorio" else "Activar aleatorio",
                        tint = if (ui.shuffle) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // Separador antes de la primera sugerencia de la radio, para que se vea
        // claramente qué es de la playlist y qué no.
        val firstRadio = shown.indexOfFirst { it.item.isRadio }
        itemsIndexed(shown, key = { _, e -> e.index }) { pos, entry ->
            val dragging = dragKey == entry.index
            Column(
                (if (dragging) Modifier
                    .zIndex(1f)
                    .graphicsLayer { translationY = dragOffset; shadowElevation = 12f; scaleX = 1.02f; scaleY = 1.02f }
                else Modifier.animateItem())
                    // Dejar el tema apretado lo agarra; después se arrastra hacia arriba o abajo.
                    .then(if (canDrag) Modifier.pointerInput(entry.index) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                items = ui.queue
                                dragOffset = 0f
                                dragKey = entry.index
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                onDrag(amount.y)
                            },
                            onDragEnd = {
                                val to = items.indexOfFirst { it.index == entry.index }
                                // Por si la cola cambió mientras se arrastraba (pasó de tema, etc.).
                                val from = ui.queue.indexOfFirst { it.index == entry.index }
                                dragKey = null
                                dragOffset = 0f
                                if (from >= 0 && to >= 0 && from != to) ui.move(from, to.coerceAtMost(ui.queue.size - 1))
                            },
                            onDragCancel = {
                                dragKey = null
                                dragOffset = 0f
                            },
                        )
                    } else Modifier)
            ) {
                if (pos == firstRadio && dragKey == null) {
                    Text(
                        if (ui.loadedName.isNotBlank()) "Sugerencias de la radio · no se guardan en «${ui.loadedName}»"
                        else "Sugerencias de la radio",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                val i = entry.index
                val item = entry.item
                val radio = item.isRadio
                SongRow(
                    thumb = item.mediaMetadata.artworkUri?.toString(),
                    title = item.mediaMetadata.title?.toString().orEmpty(),
                    subtitle = listOfNotNull(
                        item.mediaMetadata.artist?.toString(),
                        if (radio) "Sugerencia" else null,
                    ).joinToString(" · "),
                    highlighted = i == ui.index || dragging,
                    onClick = { ui.playAt(i) },
                    playing = if (i == ui.index) ui.isPlaying else null,
                ) {
                    if (onAdd != null && !item.isStation) {
                        IconButton(onClick = { onAdd(item.toSong()) }) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Agregar a playlist")
                        }
                    }
                    if (i != ui.index) {
                        IconButton(onClick = { ui.remove(i) }) {
                            Icon(Icons.Default.Close, contentDescription = "Quitar")
                        }
                    }
                }
            }
        }
    }
}

/** Cargador de imágenes mínimo, sin librerías: descarga, achica y guarda en memoria. */
internal object Images {
    private val cache = LruCache<String, ImageBitmap>(200)

    fun cached(url: String, max: Int = 256): ImageBitmap? = cache.get(key(url, max))

    private fun key(url: String, max: Int) = if (max == 256) url else "$max|$url"

    /** Baja una imagen achicada a [max] px como mucho (y la guarda en memoria). */
    fun load(url: String, max: Int = 256): ImageBitmap? {
        cache.get(key(url, max))?.let { return it }
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            val raw = conn.inputStream.use { BitmapFactory.decodeStream(it) } ?: return null
            val scaled = if (raw.width > max || raw.height > max) {
                val ratio = max.toFloat() / maxOf(raw.width, raw.height)
                Bitmap.createScaledBitmap(
                    raw, (raw.width * ratio).toInt().coerceAtLeast(1),
                    (raw.height * ratio).toInt().coerceAtLeast(1), true
                )
            } else raw
            scaled.asImageBitmap().also { cache.put(key(url, max), it) }
        } finally {
            conn.disconnect()
        }
    }
}

@Composable
internal fun Thumb(url: String?, size: Dp, placeholder: Boolean = true) {
    val image by produceState(initialValue = url?.let { Images.cached(it) }, url) {
        // Cambió la imagen (otro tema): se muestra la nueva ya si está guardada; si no, se baja.
        // (Antes quedaba la del tema anterior hasta que la pantalla se redibujara por otra razón.)
        value = url?.let { Images.cached(it) }
        if (url != null && value == null) {
            value = withContext(Dispatchers.IO) { runCatching { Images.load(url) }.getOrNull() }
        }
    }
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .then(if (placeholder) Modifier.background(MaterialTheme.colorScheme.surfaceVariant) else Modifier)
    ) {
        image?.let {
            Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

internal fun formatTime(seconds: Long): String =
    if (seconds <= 0) "" else "%d:%02d".format(seconds / 60, seconds % 60)

/** Las últimas búsquedas (para cuando la cola está vacía). */
internal object RecentSearches {
    private const val MAX = 8
    private fun sp(c: android.content.Context) = c.applicationContext.getSharedPreferences("alfa", android.content.Context.MODE_PRIVATE)

    fun load(c: android.content.Context): List<String> =
        sp(c).getString("busquedas", "").orEmpty().split("\n").filter { it.isNotBlank() }

    fun add(c: android.content.Context, q: String): List<String> {
        val list = (listOf(q) + load(c).filterNot { it.equals(q, ignoreCase = true) }).take(MAX)
        sp(c).edit().putString("busquedas", list.joinToString("\n")).apply()
        return list
    }

    fun clear(c: android.content.Context) = sp(c).edit().remove("busquedas").apply()
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun RecentList(
    ui: PlayerUi,
    recent: List<String>,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { ContinueRow(ui, onOpenPlaylist) }
        if (recent.isEmpty()) {
            item { EmptyState(Icons.Default.Search, "Buscá una canción o un artista", Modifier.padding(top = 48.dp)) }
            return@LazyColumn
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Últimas búsquedas", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("Borrar") }
            }
        }
        item {
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                recent.forEach { q ->
                    AssistChip(
                        onClick = { onPick(q) },
                        label = { Text(q, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        shape = RoundedCornerShape(50),
                    )
                }
            }
        }
    }
}

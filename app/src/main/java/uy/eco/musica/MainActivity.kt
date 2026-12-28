package uy.eco.musica

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : androidx.fragment.app.FragmentActivity() { // FragmentActivity: la ventanita de elegir Chromecast lo necesita

    private val ui by lazy { PlayerUi(Prefs(applicationContext)) }
    private var controllerFuture: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Look.load(this)
        enableEdgeToEdge()

        // Android 13+: permiso para mostrar los controles en la notificación.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        // Fecha especial: deja programado el aviso y, si corresponde, muestra el cartel.
        // Abierta desde el widget o un acceso del ícono: va directo a esa pestaña.
        if (savedInstanceState == null) Nav.from(intent)

        Especial.schedule(this)
        Dedications.schedule(this)
        // Chromecast: al conectarse, lo que sonaba en el celular se pausa.
        if (!Presences.isTv(this)) CastLink.init(this) { ui.controller?.pause() }
        // Tiempo real: mientras la app está a la vista, avisa cada minuto que está en uso (solo lo ve el administrador).
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                PlaybackService.appVisible = true
                try {
                    while (true) {
                        withContext(Dispatchers.IO) {
                            Presences.publish(this@MainActivity)
                            // Dedicatorias nuevas: se muestran en menos de un minuto.
                            runCatching { Dedications.checkForeground(this@MainActivity) }
                        }
                        delay(60_000)
                    }
                } finally {
                    PlaybackService.appVisible = false
                }
            }
        }
        if (intent?.getBooleanExtra(Dedications.EXTRA_OPEN, false) == true) Dedications.openRequest.value = true
        if (intent?.getBooleanExtra(Especial.EXTRA_SHOW, false) == true || Especial.shouldShowOnOpen(this)) {
            Especial.showNow.value = true
        }

        setContent {
            // La barra de arriba del teléfono, con íconos claros u oscuros según el modo elegido.
            LaunchedEffect(Look.mode) {
                val t = android.graphics.Color.TRANSPARENT
                val style = if (Look.isDark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            EcoTheme {
                var unlocked by remember { mutableStateOf(access.activated) }
                var notice by remember { mutableStateOf<String?>(null) }

                // Cada vez que se abre: si el acceso fue revocado, se bloquea.
                LaunchedEffect(unlocked) {
                    if (unlocked && Cloud.enabled) {
                        val ok = withContext(Dispatchers.IO) { access.stillValid() }
                        if (!ok) {
                            access.clear()
                            Widget.updateShortcuts(this@MainActivity, access)
                            Widget.refresh(this@MainActivity)
                            ui.controller?.run { stop(); clearMediaItems() }
                            notice = "Tu acceso fue revocado o el código ya no es válido. Pedí un código nuevo."
                            unlocked = false
                        }
                    }
                }

                Box {
                    if (unlocked) EcoScreen(ui, access)
                    else ActivationScreen(access, notice) {
                        notice = null
                        unlocked = true
                        Widget.updateShortcuts(this@MainActivity, access)
                        Widget.refresh(this@MainActivity)
                    }

                    if (unlocked && Especial.showNow.value) {
                        // Pausa la música mientras se ve el cartel y la retoma al cerrarlo.
                        val wasPlaying = remember { ui.isPlaying.also { if (it) ui.controller?.pause() } }
                        LaunchedEffect(Unit) { Especial.markSeen(this@MainActivity) }
                        EspecialOverlay(onClose = {
                            Especial.showNow.value = false
                            if (wasPlaying) ui.controller?.play()
                        })
                    }
                }
            }
        }
    }

    private val access by lazy { Access(applicationContext) }

    /**
     * Teclas del control remoto (tele) o del teclado: reproducir/pausa, siguiente y anterior.
     * Canal + y canal − también pasan de tema (muchos controles de tele no tienen teclas de música).
     */
    // Cualquier tecla del control o toque cuenta como «está usando la tele» (para el modo paisaje).
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        Landscapes.touch()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        Landscapes.touch()
        return super.dispatchTouchEvent(ev)
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (ui.current == null && !TvRemote.active) return super.onKeyDown(keyCode, event)
        val tv = TvRemote.active
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_HEADSETHOOK ->
                if (tv) TvRemote.action(if (TvRemote.state.value?.playing == true) "pausa" else "play") else ui.toggle()
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> if (tv) TvRemote.action("play") else ui.controller?.play()
            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> if (tv) TvRemote.action("pausa") else ui.controller?.pause()
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT, android.view.KeyEvent.KEYCODE_CHANNEL_UP ->
                if (tv) TvRemote.action("siguiente") else ui.next()
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, android.view.KeyEvent.KEYCODE_CHANNEL_DOWN ->
                if (tv) TvRemote.action("anterior") else ui.previous()
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(Especial.EXTRA_SHOW, false)) Especial.showNow.value = true
        if (intent.getBooleanExtra(Dedications.EXTRA_OPEN, false)) Dedications.openRequest.value = true
        Nav.from(intent)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener(
            { runCatching { ui.attach(future.get()) } },
            ContextCompat.getMainExecutor(this)
        )
        // Accesos al mantener apretado el ícono y widget al día (por si cambió el permiso de karaoke o el acceso).
        Widget.updateShortcuts(this, access)
        Widget.refresh(this)
        // Si hay versión nueva, se descarga sola en segundo plano.
        Updater.loadTestChannel(this)
        Thread({ runCatching { Updater.prepare(applicationContext) } }, "actualizacion").apply { isDaemon = true }.start()
    }

    override fun onStop() {
        // Al salir de la app y sin música sonando: si Android lo permite, se actualiza sola, sin preguntar.
        if (!ui.isPlaying && !isChangingConfigurations && Updater.canInstallSilently(this)) {
            Updater.ready(this)?.let { (_, file) -> runCatching { Updater.install(applicationContext, file, auto = true) } }
        }
        ui.detach()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }
}

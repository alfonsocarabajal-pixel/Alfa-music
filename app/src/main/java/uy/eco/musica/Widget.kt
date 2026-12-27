package uy.eco.musica

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/** Pedidos para abrir la app en una pestaña (desde el widget o los accesos del ícono). */
object Nav {
    const val EXTRA_TAB = "abrir_pestania"
    const val QUEUE = -1
    const val SEARCH = 0
    const val PLAYLISTS = 1
    const val KARAOKE = 3
    const val RADIOS = 4

    val request = mutableStateOf<Int?>(null)

    fun from(intent: Intent?) {
        if (intent?.hasExtra(EXTRA_TAB) == true) request.value = intent.getIntExtra(EXTRA_TAB, SEARCH)
    }
}

/** El widget de la pantalla de inicio. Todo lo arma [Widget]. */
class AlfaWidget : AppWidgetProvider() {
    // También se llama cada hora: así el fondo del día acompaña la hora (mañana, tarde, noche).
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = Widget.refresh(context)

    // Lo estiraron o achicaron (en Android 11 o anterior hay que elegir el diseño a mano).
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        Widget.refresh(context)
}

object Widget {
    private const val PREFIX = "uy.eco.musica.widget."
    const val TOGGLE = PREFIX + "PLAY_PAUSA"
    const val NEXT = PREFIX + "SIGUIENTE"
    const val PREV = PREFIX + "ANTERIOR"
    const val PLAYLIST = PREFIX + "PLAYLIST"
    const val SONG = PREFIX + "TEMA"
    const val RADIO = PREFIX + "RADIO"

    fun isWidgetAction(action: String?) = action?.startsWith(PREFIX) == true

    /** FM para sugerir a quien nunca escuchó radio (cambia cada día). */
    private val SUGGESTED_FM = listOf("delsol", "azul", "oceano", "hit", "futura", "aire", "alfa", "metropolis", "inolvidable")

    /** La emisora del widget: la última que sonó o, si nunca se usó ninguna, una FM sugerida. */
    fun station(context: Context): Pair<Station, Boolean>? {
        val all = Stations.all(context)
        Prefs(context).lastStation.takeIf { it.isNotBlank() }
            ?.let { id -> all.firstOrNull { it.id == id } }
            ?.let { return it to false }
        val fm = SUGGESTED_FM.mapNotNull { id -> all.firstOrNull { it.id == id } }
            .ifEmpty { all.filter { it.band == "FM" && it.country == "UY" } }
            .ifEmpty { all }
        if (fm.isEmpty()) return null
        return fm[(LocalDate.now().toEpochDay() % fm.size).toInt()] to true
    }

    private fun sp(context: Context) = context.getSharedPreferences("widget", Context.MODE_PRIVATE)

    /** Lo escribe el servicio de reproducción cada vez que cambia lo que suena. */
    fun nowPlaying(context: Context, title: String, subtitle: String, art: String?, playing: Boolean, hasQueue: Boolean, station: Boolean) {
        val s = sp(context)
        val key = listOf(title, subtitle, art.orEmpty(), playing, hasQueue, station).joinToString("\u0001")
        if (s.getString("clave", null) == key) return
        s.edit()
            .putString("clave", key)
            .putString("titulo", title)
            .putString("sub", subtitle)
            .putString("arte", art)
            .putBoolean("sonando", playing)
            .putBoolean("cola", hasQueue)
            .putBoolean("radio", station)
            .apply()
        refresh(context)
    }

    /**
     * Los tamaños: diseño, tamaño mínimo (dp) desde el que se usa, y tamaño del fondo (px).
     * El fondo va chico (es suave o difuminado): Android limita cuánta imagen se le pasa a un widget.
     */
    private class Size(val layout: Int, val minW: Float, val minH: Float, val bgW: Int, val bgH: Int)

    private val SIZES = listOf(
        Size(R.layout.widget_small, 110f, 40f, 160, 56),   // chico 2×1: carátula y play
        Size(R.layout.widget_wide, 250f, 40f, 320, 56),    // ancho 4×1: tema y controles
        Size(R.layout.widget, 250f, 100f, 320, 144),        // mediano 4×2: con los accesos
        Size(R.layout.widget_large, 250f, 170f, 320, 216),  // grande 4×3: carátula grande
    )

    /** El diseño que entra en ese tamaño (el más grande posible). */
    private fun sizeFor(wDp: Float, hDp: Float): Size =
        SIZES.lastOrNull { wDp >= it.minW && hDp >= it.minH } ?: SIZES.first()

    /** Vuelve a dibujar todos los widgets puestos en la pantalla de inicio. */
    fun refresh(context: Context) {
        runCatching {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(app, AlfaWidget::class.java))
            if (ids.isEmpty()) return
            if (Build.VERSION.SDK_INT >= 31) {
                // Android 12 o más: se le dan todos los diseños y el sistema usa el que entra.
                val views = RemoteViews(SIZES.associate { SizeF(it.minW, it.minH) to build(app, it) })
                manager.updateAppWidget(ids, views)
            } else {
                for (id in ids) {
                    val o = manager.getAppWidgetOptions(id)
                    val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250).toFloat()
                    val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110).toFloat()
                    manager.updateAppWidget(id, build(app, sizeFor(w, h)))
                }
            }
        }.onFailure { ErrorLog.report("Widget", ErrorLog.describe(it)) }
    }

    private fun build(context: Context, size: Size): RemoteViews {
        val v = RemoteViews(context.packageName, size.layout)
        val s = sp(context)
        val prefs = Prefs(context)
        val active = Access(context).activated

        // Lo que suena (o lo último que quedó en la cola, si el servicio todavía no corrió).
        var title = s.getString("titulo", null)
        var subtitle = s.getString("sub", "").orEmpty()
        var art = s.getString("arte", null)
        var hasQueue = s.getBoolean("cola", false)
        val playing = s.getBoolean("sonando", false)
        var isStation = s.getBoolean("radio", false)
        if (title == null) {
            QueueState(context).load()?.let { saved ->
                val (song, _) = saved.songs[saved.index]
                title = song.title
                subtitle = song.artist
                art = song.thumb
                hasQueue = true
                isStation = song.id.startsWith("emisora:")
            }
        }

        val theme = WidgetLook.current(context)
        if (!active) {
            v.setTextViewText(R.id.w_title, "Alfa Music")
            v.setTextViewText(R.id.w_subtitle, "Abrí la app para empezar")
        } else if (hasQueue && !title.isNullOrBlank()) {
            v.setTextViewText(R.id.w_title, title)
            v.setTextViewText(R.id.w_subtitle, subtitle)
        } else {
            v.setTextViewText(R.id.w_title, "Alfa Music")
            v.setTextViewText(R.id.w_subtitle, theme.label?.let { "$it · elegí qué escuchar" } ?: "Elegí qué escuchar")
        }
        val bitmap = if (active && hasQueue) art?.let { artwork(context, it) } else null
        if (bitmap != null && isStation) {
            // Logo de radio: cuadrado con esquinas redondeadas (fondo blanco por si es transparente).
            v.setImageViewBitmap(R.id.w_art, rounded(bitmap, whiteBehind = true))
            v.setInt(R.id.w_art, "setBackgroundResource", android.R.color.transparent)
            v.setViewPadding(R.id.w_art, 0, 0, 0, 0)
        } else if (bitmap != null) {
            v.setImageViewBitmap(R.id.w_art, rounded(bitmap))
            // Sin fondo: la imagen ya trae sus esquinas redondeadas (si el lugar queda más ancho que alto, no se recorta).
            v.setInt(R.id.w_art, "setBackgroundResource", android.R.color.transparent)
            v.setViewPadding(R.id.w_art, 0, 0, 0, 0)
        } else {
            // Sin carátula: el logo, con un brillo que se funde con el fondo y la nota al medio.
            v.setImageViewResource(R.id.w_art, R.drawable.ic_w_logo)
            v.setInt(R.id.w_art, "setBackgroundResource", R.drawable.widget_logo_bg)
            val pad = (context.resources.displayMetrics.density * if (size.layout == R.layout.widget_large) 20 else 10).toInt()
            v.setViewPadding(R.id.w_art, pad, pad, pad, pad)
        }

        // Fondo: la carátula del tema (difuminada); en radios o sin nada sonando, el del día.
        val background = runCatching {
            if (bitmap != null && !isStation) WidgetLook.artBitmap(bitmap, size.bgW, size.bgH)
            else WidgetLook.themeBitmap(context, theme, size.bgW, size.bgH)
        }.getOrNull()
        if (background != null) v.setImageViewBitmap(R.id.w_bg, background)
        v.setImageViewResource(R.id.w_play, if (playing) R.drawable.ic_w_pause else R.drawable.ic_w_play)
        v.setContentDescription(R.id.w_play, if (playing) "Pausa" else "Reproducir")

        val openApp = open(context, null, 10)
        val openQueue = open(context, Nav.QUEUE, 11)
        v.setOnClickPendingIntent(R.id.w_info, if (active && hasQueue) openQueue else openApp)
        v.setOnClickPendingIntent(R.id.w_art, if (active && hasQueue) openQueue else openApp)
        if (active && hasQueue) {
            v.setOnClickPendingIntent(R.id.w_play, service(context, TOGGLE, 20))
            v.setOnClickPendingIntent(R.id.w_next, service(context, NEXT, 21))
            v.setOnClickPendingIntent(R.id.w_prev, service(context, PREV, 22))
        } else {
            val search = if (active) open(context, Nav.SEARCH, 12) else openApp
            listOf(R.id.w_play, R.id.w_next, R.id.w_prev).forEach { v.setOnClickPendingIntent(it, search) }
        }

        // Accesos: última playlist, último tema y una radio.
        val playlist = prefs.lastPlaylistName.takeIf { prefs.lastPlaylistId.isNotBlank() }
        v.setTextViewText(R.id.w_pl_label, "Última playlist")
        v.setTextViewText(R.id.w_pl_value, playlist ?: "Elegir una")
        v.setOnClickPendingIntent(
            R.id.w_pl,
            if (!active) openApp else if (playlist != null) service(context, PLAYLIST, 30) else open(context, Nav.PLAYLISTS, 13),
        )

        val song = prefs.lastSong
        v.setTextViewText(R.id.w_song_label, "Último tema")
        v.setTextViewText(R.id.w_song_value, song?.title ?: "Buscar")
        v.setOnClickPendingIntent(
            R.id.w_song,
            if (!active) openApp else if (song != null) service(context, SONG, 31) else open(context, Nav.SEARCH, 14),
        )

        val station = runCatching { station(context) }.getOrNull()
        v.setTextViewText(R.id.w_radio_label, if (station?.second == true) "Radio sugerida" else "Última radio")
        v.setTextViewText(R.id.w_radio_value, station?.first?.name ?: "Elegir una")
        v.setOnClickPendingIntent(
            R.id.w_radio,
            if (!active) openApp else if (station != null) service(context, RADIO, 32) else open(context, Nav.RADIOS, 15),
        )
        return v
    }

    /** Cuadrado con esquinas redondeadas (todos los íconos del widget, sin vértices rectos). */
    private fun rounded(src: Bitmap, whiteBehind: Boolean = false): Bitmap {
        val side = minOf(src.width, src.height)
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(out)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val r = side * 0.18f // la misma proporción que las miniaturas de la app
        p.color = if (whiteBehind) android.graphics.Color.WHITE else android.graphics.Color.BLACK
        cv.drawRoundRect(android.graphics.RectF(0f, 0f, side.toFloat(), side.toFloat()), r, r, p)
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
        cv.drawBitmap(src, ((side - src.width) / 2).toFloat(), ((side - src.height) / 2).toFloat(), p)
        return out
    }

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    /** Le pide al servicio que haga algo, sin abrir la app. */
    private fun service(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getForegroundService(
            context, code, Intent(context, PlaybackService::class.java).setAction(action), FLAGS,
        )

    private fun open(context: Context, tab: Int?, code: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (tab != null) intent.putExtra(Nav.EXTRA_TAB, tab)
        return PendingIntent.getActivity(context, code, intent, FLAGS)
    }

    // ── Carátula: se descarga una vez, chica, y se guarda en el teléfono ──

    @Volatile private var downloading: String? = null

    private fun artwork(context: Context, url: String): Bitmap? {
        val file = File(context.noBackupFilesDir, "widget_arte")
        if (sp(context).getString("arte_guardado", null) == url && file.exists()) {
            return runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
        }
        if (downloading != url) {
            downloading = url
            Thread({
                val ok = runCatching { download(url, file) }.getOrDefault(false)
                if (ok) sp(context).edit().putString("arte_guardado", url).apply()
                downloading = null
                if (ok) refresh(context)
            }, "widget-arte").apply { isDaemon = true }.start()
        }
        // Mientras tanto, la anterior no sirve (es de otro tema): se muestra la nota.
        return null
    }

    private fun download(url: String, file: File): Boolean {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.instanceFollowRedirects = true
        val bytes = try {
            if (c.responseCode !in 200..299) return false
            c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return false
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 160 && bounds.outHeight / (sample * 2) >= 160) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return false
        // Recorte cuadrado al centro (las miniaturas de YouTube vienen en 16:9).
        val side = minOf(raw.width, raw.height)
        val square = Bitmap.createBitmap(raw, (raw.width - side) / 2, (raw.height - side) / 2, side, side)
        val small = Bitmap.createScaledBitmap(square, 160, 160, true)
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return tmp.renameTo(file)
    }

    // ── Accesos rápidos al mantener apretado el ícono ──

    fun updateShortcuts(context: Context, access: Access) {
        runCatching {
            val signature = if (!access.activated) "" else "pl,radios" + if (access.showKaraoke) ",karaoke" else ""
            val s = sp(context)
            if (s.getString("accesos", null) == signature) return
            if (signature.isEmpty()) ShortcutManagerCompat.removeAllDynamicShortcuts(context)
            else {
                val list = buildList {
                    add(shortcut(context, "playlists", "Mis playlists", "Mis playlists", R.drawable.ic_sc_playlists, Nav.PLAYLISTS))
                    add(shortcut(context, "radios", "Radios", "Radios de Uruguay", R.drawable.ic_sc_radios, Nav.RADIOS))
                    if (access.showKaraoke) {
                        add(shortcut(context, "karaoke", "Karaoke", "Karaoke", R.drawable.ic_sc_karaoke, Nav.KARAOKE))
                    }
                }
                ShortcutManagerCompat.setDynamicShortcuts(context, list)
            }
            s.edit().putString("accesos", signature).apply()
        }
    }

    private fun shortcut(context: Context, id: String, short: String, long: String, icon: Int, tab: Int) =
        ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(short)
            .setLongLabel(long)
            .setIcon(IconCompat.createWithResource(context, icon))
            .setIntent(
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .putExtra(Nav.EXTRA_TAB, tab)
            )
            .build()
}

package uy.eco.musica

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import java.security.MessageDigest
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Avisos programados: un cartel y unos avisos para un día puntual, en el teléfono de una persona.
 * Los datos no están en el código: la compilación los genera cifrados (EspecialData.kt) y solo se
 * pueden leer con la identidad de quien los recibe en la app.
 */
object Especial {

    data class Datos(val date: LocalDate, val lines: Pair<String, String>, val steps: List<Pair<LocalTime, String>>, val target: Boolean)

    @Volatile private var cache: Pair<String, Datos?>? = null

    /** Pedido para mostrar el cartel ahora (al tocar la notificación, o la vista previa del administrador). */
    val showNow = mutableStateOf(false)

    /** Lo último leído (para el cartel). */
    @Volatile var current: Datos? = null
        private set

    internal fun fingerprint(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(24)

    private fun plain(name: String) = Normalizer.normalize(name.trim().lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")

    /** Abre los datos con una identidad («u:usuario» o «n:nombre»); null si no son para ella. */
    internal fun open(who: String, blobs: Map<String, String> = EspecialData.BLOBS): Datos? = runCatching {
        val blob = blobs[fingerprint("alfa-aviso-id:$who")] ?: return null
        val raw = java.util.Base64.getDecoder().decode(blob)
        val key = MessageDigest.getInstance("SHA-256").digest("alfa-aviso-clave:$who".toByteArray())
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.GCMParameterSpec(128, raw, 0, 12))
        val o = org.json.JSONObject(String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8))
        val av = o.getJSONArray("avisos")
        Datos(
            date = LocalDate.parse(o.getString("fecha")),
            lines = o.getString("l1") to o.getString("l2"),
            steps = (0 until av.length()).map { i -> av.getJSONArray(i).let { LocalTime.parse(it.getString(0)) to it.getString(1) } },
            target = o.optBoolean("objetivo"),
        )
    }.getOrNull()

    /** Los datos para este teléfono (o null). */
    fun datos(context: Context): Datos? = runCatching {
        if (EspecialData.BLOBS.isEmpty()) return null
        val access = Access(context.applicationContext)
        val ids = listOfNotNull(
            access.userId.takeIf { it.isNotBlank() }?.let { "u:$it" },
            access.displayName.takeIf { access.code.isNotBlank() && it.isNotBlank() }?.let { "n:" + plain(it) },
        )
        val key = ids.joinToString("|")
        cache?.takeIf { it.first == key }?.let { return it.second }
        val d = ids.firstNotNullOfOrNull { open(it) }
        cache = key to d
        current = d
        d
    }.getOrNull()

    /** ¿Este teléfono es el de la persona del aviso? */
    fun isTarget(context: Context): Boolean = datos(context)?.target == true

    private fun isToday(d: Datos) = LocalDate.now() == d.date

    /** ¿Hay que mostrar el cartel al abrir la app? */
    fun shouldShowOnOpen(context: Context): Boolean = datos(context)?.let { it.target && isToday(it) } == true

    // ---- Avisos con la app cerrada ----

    private const val ACTION = "uy.eco.musica.AVISO"
    private const val CHANNEL = "avisos"
    private const val PREFS = "avisos"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Se llama cuando se ve el cartel: los avisos que faltan ya no salen. */
    fun markSeen(context: Context) {
        prefs(context.applicationContext).edit().putLong("visto", System.currentTimeMillis()).apply()
    }

    private fun seenOnDate(ctx: Context, date: LocalDate): Boolean {
        val seen = prefs(ctx).getLong("visto", 0)
        if (seen == 0L) return false
        return java.time.Instant.ofEpochMilli(seen).atZone(ZoneId.systemDefault()).toLocalDate() == date
    }

    /** Deja programados los avisos del día (al abrir la app, al reiniciar el teléfono y al actualizar). */
    fun schedule(context: Context) {
        val ctx = context.applicationContext
        val d = datos(ctx)?.takeIf { it.target } ?: return
        val date = d.date
        if (seenOnDate(ctx, date)) return
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val times = d.steps.map { date.atTime(it.first).atZone(zone).toInstant().toEpochMilli() }
        if (now >= date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()) return
        val sent = prefs(ctx).getInt("enviados", 0) // cuántos avisos ya salieron
        times.forEachIndexed { i, at ->
            if (i < sent) return@forEachIndexed
            // Si el teléfono estuvo apagado a esa hora, sale solo el último que ya pasó, apenas se pueda.
            val passed = at <= now
            val nextAlsoPassed = i + 1 < times.size && times[i + 1] <= now
            if (passed && nextAlsoPassed) return@forEachIndexed
            val trigger = if (passed) now + 5_000 else at
            runCatching {
                // Ventana de 10 minutos: no necesita el permiso especial de alarmas exactas.
                am.setWindow(AlarmManager.RTC_WAKEUP, trigger, 10 * 60_000L, alarmIntent(ctx, i, test = false))
            }
        }
    }

    /** Solo para el administrador: prueba los cuatro avisos, uno por minuto (tocá uno y los siguientes no salen). */
    fun testNotification(context: Context) {
        val ctx = context.applicationContext
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val d = datos(ctx) ?: return
        prefs(ctx).edit().putLong("prueba_inicio", System.currentTimeMillis()).apply()
        d.steps.indices.forEach { i ->
            runCatching {
                am.setWindow(
                    AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + (i + 1) * 60_000L, 30_000L,
                    alarmIntent(ctx, i, test = true),
                )
            }
        }
    }

    private fun alarmIntent(ctx: Context, step: Int, test: Boolean) = PendingIntent.getBroadcast(
        ctx, (if (test) 20 else 10) + step,
        Intent(ctx, AvisoReceiver::class.java).setAction(ACTION).putExtra("paso", step).putExtra("prueba", test),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    internal fun notify(ctx: Context, step: Int, test: Boolean) {
        val p = prefs(ctx)
        val d = datos(ctx) ?: return
        if (test) {
            if (p.getLong("visto", 0) > p.getLong("prueba_inicio", 0)) return // ya lo tocó durante la prueba
        } else {
            if (!d.target || !isToday(d) || seenOnDate(ctx, d.date)) return
            if (p.getInt("enviados", 0) > step) return
            p.edit().putInt("enviados", step + 1).apply()
        }
        val text = d.steps.getOrNull(step)?.second ?: return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val sound = Uri.parse("android.resource://${ctx.packageName}/${R.raw.aviso_sonido}")
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Avisos", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(
                        sound,
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                }
            )
        }
        val open = PendingIntent.getActivity(
            ctx, 3,
            Intent(ctx, MainActivity::class.java)
                .putExtra(EXTRA_SHOW, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Alfa Music")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSound(sound)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        // Mismo número: cada aviso reemplaza al anterior (queda uno solo en la barra).
        runCatching { nm.notify(7, n) }
    }

    const val EXTRA_SHOW = "especial"
}

/** Recibe la alarma del aviso, y el reinicio del teléfono o la actualización de la app para volver a programarlo. */
class AvisoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "uy.eco.musica.AVISO" -> Especial.notify(
                context, intent.getIntExtra("paso", 0), intent.getBooleanExtra("prueba", false),
            )
            else -> Especial.schedule(context)
        }
    }
}

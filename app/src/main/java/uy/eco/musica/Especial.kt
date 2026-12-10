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
 * Fechas especiales: un saludo que aparece un día puntual, solo en el teléfono de una persona.
 * Los datos van codificados para que no se lean en el código. Detalles: preguntarle al administrador.
 */
object Especial {

    private val KEY = "alfa-music-2026".toByteArray()
    private const val DATE = "U1xUVgBdQF5ZWg=="
    private const val LINE1 = "o80gJGEkL1MtoKBz"
    private const val LINE2 = "JykiJAw="
    /** Huellas de la invitación (sha256 de "alfa:" + código) y del nombre, para no guardar ninguno legible. */
    private val CODES = setOf("2e4c54fbd3b1bc5a9a6c53ef")
    private val NAMES = setOf("f7c6791671d50e7c1cda4334")
    /** Los avisos del día: hora y texto (codificado). Si no tocó el anterior, sale el siguiente. */
    private val STEPS = listOf(
        LocalTime.of(10, 0) to "kfPo6A0lGgpJBl4SRVwWBa/LAA0IBgMMAERTXNC2x0wSDk6u1FMIAO6T",
        LocalTime.of(12, 0) to "JykiJANDW11JN2Jx87MWIC+l4A==",
        LocalTime.of(14, 0) to "NSlGJWQnMFM4NmgSZH1nNCk1QWwutvJJLmR3YnZ3",
        LocalTime.of(15, 0) to "JykqKHdNMbDkIg17d2d3LUJITwNNARwKoIwSUVH1wA==",
    )

    /** Pedido para mostrar el cartel ahora (al tocar la notificación, o la vista previa del administrador). */
    val showNow = mutableStateOf(false)

    internal fun decode(s: String): String {
        val b = java.util.Base64.getDecoder().decode(s)
        return String(ByteArray(b.size) { (b[it].toInt() xor KEY[it % KEY.size].toInt()).toByte() }, Charsets.UTF_8)
    }

    val date: LocalDate get() = LocalDate.parse(decode(DATE))
    val lines: Pair<String, String> get() = decode(LINE1) to decode(LINE2)

    internal fun fingerprint(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(24)

    private fun plain(name: String) = Normalizer.normalize(name.trim().lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")

    /** ¿Este teléfono es el de la persona del saludo? */
    fun isTarget(context: Context): Boolean = runCatching {
        val access = Access(context.applicationContext)
        fingerprint("alfa:" + access.code) in CODES ||
            (access.code.isNotBlank() && fingerprint("alfa:nombre:" + plain(access.displayName)) in NAMES)
    }.getOrDefault(false)

    fun isToday(): Boolean = LocalDate.now() == date

    /** ¿Hay que mostrar el cartel al abrir la app? */
    fun shouldShowOnOpen(context: Context): Boolean = isToday() && isTarget(context)

    // ---- Avisos con la app cerrada ----

    private const val ACTION = "uy.eco.musica.AVISO"
    private const val CHANNEL = "avisos"
    private const val PREFS = "avisos"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Se llama cuando se ve el cartel: los avisos que faltan ya no salen. */
    fun markSeen(context: Context) {
        prefs(context.applicationContext).edit().putLong("visto", System.currentTimeMillis()).apply()
    }

    private fun seenOnDate(ctx: Context): Boolean {
        val seen = prefs(ctx).getLong("visto", 0)
        if (seen == 0L) return false
        return java.time.Instant.ofEpochMilli(seen).atZone(ZoneId.systemDefault()).toLocalDate() == date
    }

    /** Deja programados los avisos del día (al abrir la app, al reiniciar el teléfono y al actualizar). */
    fun schedule(context: Context) {
        val ctx = context.applicationContext
        if (!isTarget(ctx) || seenOnDate(ctx)) return
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val times = STEPS.map { date.atTime(it.first).atZone(zone).toInstant().toEpochMilli() }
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
        prefs(ctx).edit().putLong("prueba_inicio", System.currentTimeMillis()).apply()
        STEPS.indices.forEach { i ->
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
        if (test) {
            if (p.getLong("visto", 0) > p.getLong("prueba_inicio", 0)) return // ya lo tocó durante la prueba
        } else {
            if (!isToday() || !isTarget(ctx) || seenOnDate(ctx)) return
            if (p.getInt("enviados", 0) > step) return
            p.edit().putInt("enviados", step + 1).apply()
        }
        val text = decode(STEPS.getOrNull(step)?.second ?: return)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val sound = Uri.parse("android.resource://${ctx.packageName}/${R.raw.especial_sonido}")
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

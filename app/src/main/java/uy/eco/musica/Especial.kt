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
    private val NOTIFY_AT: LocalTime = LocalTime.of(10, 0)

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

    // ---- Aviso con la app cerrada ----

    private const val ACTION = "uy.eco.musica.AVISO"
    private const val CHANNEL = "avisos"
    private const val PREFS = "avisos"

    /** Deja programado el aviso del día (se llama al abrir la app, al reiniciar el teléfono y al actualizar). */
    fun schedule(context: Context) {
        val ctx = context.applicationContext
        if (!isTarget(ctx)) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("avisado", "") == date.toString()) return
        val zone = ZoneId.systemDefault()
        val at = date.atTime(NOTIFY_AT).atZone(zone).toInstant().toEpochMilli()
        val endOfDay = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val now = System.currentTimeMillis()
        if (now >= endOfDay) return
        // Si el teléfono estuvo apagado a la hora del aviso, se avisa apenas se pueda ese mismo día.
        val trigger = maxOf(at, now + 5_000)
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            // Ventana de 10 minutos: no necesita el permiso especial de alarmas exactas.
            am.setWindow(AlarmManager.RTC_WAKEUP, trigger, 10 * 60_000L, alarmIntent(ctx))
        }
    }

    /** Solo para el administrador: prueba el aviso en un minuto (sin importar la fecha ni el teléfono). */
    fun testNotification(context: Context) {
        val ctx = context.applicationContext
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, AvisoReceiver::class.java).setAction(ACTION).putExtra("prueba", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { am.setWindow(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 60_000L, 60_000L, pi) }
    }

    private fun alarmIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 1, Intent(ctx, AvisoReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    internal fun notify(ctx: Context, test: Boolean) {
        if (!test) {
            if (!isToday() || !isTarget(ctx)) return
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("avisado", date.toString()).apply()
        }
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
            .setContentText("🎉 Hoy es un día especial… tocá acá")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSound(sound)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { nm.notify(7, n) }
    }

    const val EXTRA_SHOW = "especial"
}

/** Recibe la alarma del aviso, y el reinicio del teléfono o la actualización de la app para volver a programarlo. */
class AvisoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "uy.eco.musica.AVISO" -> Especial.notify(context, intent.getBooleanExtra("prueba", false))
            else -> Especial.schedule(context)
        }
    }
}

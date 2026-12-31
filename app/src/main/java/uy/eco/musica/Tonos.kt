package uy.eco.musica

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.common.util.Clock
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.api.Song
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/*
 * Tonos: un pedazo de 30 segundos de un tema como tono de llamada, de notificaciones, de alarma o
 * de un contacto. Se arma en el teléfono (Media3 Transformer: recorta, suaviza el principio y el
 * final, y lo guarda como .m4a) y se agrega a la carpeta de tonos del teléfono.
 * Cada tono es de quien lo hace: no pasa por Firebase.
 */

object Tonos {
    const val SECONDS = 30
    private const val FADE_IN_MS = 300L   // muy sutil
    private const val FADE_OUT_MS = 900L

    /** Para qué se usa un tono. */
    enum class Uso(val label: String, val type: Int) {
        LLAMADAS("Llamadas", RingtoneManager.TYPE_RINGTONE),
        NOTIFICACIONES("Notificaciones", RingtoneManager.TYPE_NOTIFICATION),
        ALARMA("Alarma", RingtoneManager.TYPE_ALARM),
    }

    data class Contacto(val uri: String, val name: String)

    /** Un tono hecho con la app. */
    data class Tono(val uri: String, val title: String, val usos: Set<Uso>, val contactos: List<Contacto>, val created: Long)

    // ── Armar el tono ──

    /** Sube el volumen de a poco al empezar y lo baja al terminar (PCM de 16 bits). */
    @UnstableApi
    private class Suave(private val totalMs: Long) : BaseAudioProcessor() {
        private var frames = 0L
        private var rate = 44100
        private var channels = 2

        override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (input.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(input)
            rate = input.sampleRate
            channels = input.channelCount
            return input
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val n = inputBuffer.remaining()
            if (n == 0) return
            val out = replaceOutputBuffer(n).order(ByteOrder.nativeOrder())
            val inBuf = inputBuffer.order(ByteOrder.nativeOrder())
            val total = totalMs * rate / 1000
            val fadeIn = FADE_IN_MS * rate / 1000
            val fadeOut = FADE_OUT_MS * rate / 1000
            while (inBuf.remaining() >= 2 * channels) {
                val gain = when {
                    frames < fadeIn -> frames.toFloat() / fadeIn
                    frames > total - fadeOut -> ((total - frames).coerceAtLeast(0)).toFloat() / fadeOut
                    else -> 1f
                }.coerceIn(0f, 1f)
                repeat(channels) { out.putShort((inBuf.short * gain).toInt().toShort()) }
                frames++
            }
            out.flip()
        }

        override fun onFlush() { frames = 0 }
        override fun onReset() { frames = 0 }
    }

    /** Arma el .m4a con 30 segundos desde [startSec]. Se llama desde el hilo principal. */
    @UnstableApi
    suspend fun make(context: Context, song: Song, startSec: Long): File = suspendCancellableCoroutine { cont ->
        val ctx = context.applicationContext
        val out = File(ctx.cacheDir, "tono-${song.id}-$startSec.m4a").apply { delete() }
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
        val item = MediaItem.Builder()
            .setUri("$SCHEME://${song.id}")
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startSec * 1000)
                    .setEndPositionMs((startSec + SECONDS) * 1000)
                    .build()
            ).build()
        val edited = EditedMediaItem.Builder(item)
            .setRemoveVideo(true)
            .setEffects(Effects(listOf(Suave(SECONDS * 1000L)), emptyList()))
            .build()
        val transformer = Transformer.Builder(ctx)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setAssetLoaderFactory(
                DefaultAssetLoaderFactory(
                    ctx, DefaultDecoderFactory.Builder(ctx).build(), Clock.DEFAULT,
                    DefaultMediaSourceFactory(ctx).setDataSourceFactory(YtDataSource.Factory(http)),
                    androidx.media3.datasource.DataSourceBitmapLoader(ctx),
                )
            )
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (cont.isActive) cont.resume(out)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    out.delete()
                    if (cont.isActive) cont.resumeWithException(exportException)
                }
            })
            .build()
        transformer.start(edited, out.absolutePath)
        cont.invokeOnCancellation { runCatching { transformer.cancel() }; out.delete() }
    }

    // ── Guardar en la carpeta de tonos ──

    /** Lo agrega a los tonos del teléfono y devuelve su dirección (content://…). */
    suspend fun save(context: Context, file: File, song: Song): Uri = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        val name = "${song.title} - ${song.artist}".replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(80)
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.m4a")
            put(MediaStore.Audio.Media.TITLE, song.title.take(80))
            put(MediaStore.Audio.Media.ARTIST, song.artist.take(80))
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.IS_RINGTONE, true)
            put(MediaStore.Audio.Media.IS_NOTIFICATION, true)
            put(MediaStore.Audio.Media.IS_ALARM, true)
            put(MediaStore.Audio.Media.IS_MUSIC, false)
        }
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_RINGTONES + "/Alfa Music")
            values.put(MediaStore.Audio.Media.IS_PENDING, 1)
            val u = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("No se pudo guardar el tono")
            ctx.contentResolver.openOutputStream(u)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
            ctx.contentResolver.update(u, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            u
        } else {
            // Android 8 y 9: se copia a la carpeta Ringtones (pide permiso de almacenamiento).
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_RINGTONES), "Alfa Music").apply { mkdirs() }
            val dest = File(dir, "$name.m4a")
            file.copyTo(dest, overwrite = true)
            @Suppress("DEPRECATION")
            values.put(MediaStore.Audio.Media.DATA, dest.absolutePath)
            ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: Uri.fromFile(dest).also { MediaScannerConnection.scanFile(ctx, arrayOf(dest.absolutePath), null, null) }
        }
        file.delete()
        uri
    }

    // ── Ponerlo como tono ──

    /** Android pide «Modificar ajustes del sistema» para cambiar los tonos del teléfono. */
    fun canSetDefaults(context: Context) = Settings.System.canWrite(context)

    /** Lo deja como tono del teléfono. Devuelve los usos que no se pudieron poner. */
    fun setDefaults(context: Context, uri: Uri, usos: Set<Uso>): Set<Uso> {
        val p = prefs(context)
        val failed = mutableSetOf<Uso>()
        usos.forEach { u ->
            runCatching {
                // Se guarda el tono original (la primera vez) para poder volver a él.
                val key = "original_${u.name}"
                if (!p.contains(key)) p.edit().putString(key, RingtoneManager.getActualDefaultRingtoneUri(context, u.type)?.toString().orEmpty()).apply()
                RingtoneManager.setActualDefaultRingtoneUri(context, u.type, uri)
                // Algunos teléfonos (Xiaomi) no lo aplican sin avisar: se verifica.
                check(RingtoneManager.getActualDefaultRingtoneUri(context, u.type)?.toString() == uri.toString())
            }.onFailure { failed += u }
        }
        return failed
    }

    /** Tono de un contacto (necesita el permiso de contactos). */
    fun setForContact(context: Context, contact: Uri, tone: Uri): Contacto? = runCatching {
        val name = context.contentResolver.query(contact, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "Contacto"
        val n = context.contentResolver.update(contact, ContentValues().apply {
            put(ContactsContract.Contacts.CUSTOM_RINGTONE, tone.toString())
        }, null, null)
        check(n > 0)
        Contacto(contact.toString(), name)
    }.getOrNull()

    // ── «Tus tonos» ──

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("tonos", Context.MODE_PRIVATE)

    fun list(context: Context): List<Tono> = runCatching {
        val arr = JSONArray(prefs(context).getString("lista", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val us = o.optJSONArray("usos") ?: JSONArray()
            val cs = o.optJSONArray("contactos") ?: JSONArray()
            Tono(
                o.getString("uri"), o.optString("titulo"),
                (0 until us.length()).mapNotNull { k -> runCatching { Uso.valueOf(us.getString(k)) }.getOrNull() }.toSet(),
                (0 until cs.length()).map { k -> cs.getJSONObject(k).let { Contacto(it.getString("uri"), it.optString("nombre")) } },
                o.optLong("creado"),
            )
        }
    }.getOrDefault(emptyList())

    private fun store(context: Context, list: List<Tono>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(JSONObject().put("uri", t.uri).put("titulo", t.title).put("creado", t.created)
                .put("usos", JSONArray(t.usos.map { it.name }))
                .put("contactos", JSONArray(t.contactos.map { JSONObject().put("uri", it.uri).put("nombre", it.name) })))
        }
        prefs(context).edit().putString("lista", arr.toString()).apply()
    }

    fun remember(context: Context, t: Tono) {
        val all = list(context).filterNot { it.uri == t.uri }
        // Un uso (llamadas, etc.) lo tiene un solo tono: se lo saca a los anteriores.
        val cleaned = all.map { o -> o.copy(usos = o.usos - t.usos, contactos = o.contactos.filterNot { c -> t.contactos.any { it.uri == c.uri } }) }
        store(context, listOf(t) + cleaned)
    }

    /** Borra el tono: si estaba puesto, vuelve el tono original del teléfono (y se lo saca a los contactos). */
    fun delete(context: Context, t: Tono) {
        val p = prefs(context)
        t.usos.forEach { u ->
            runCatching {
                val original = p.getString("original_${u.name}", "").orEmpty()
                if (canSetDefaults(context)) RingtoneManager.setActualDefaultRingtoneUri(context, u.type, original.ifBlank { null }?.let(Uri::parse))
            }
        }
        t.contactos.forEach { c ->
            runCatching {
                context.contentResolver.update(Uri.parse(c.uri), ContentValues().apply { putNull(ContactsContract.Contacts.CUSTOM_RINGTONE) }, null, null)
            }
        }
        runCatching { context.contentResolver.delete(Uri.parse(t.uri), null, null) }
        store(context, list(context).filterNot { it.uri == t.uri })
    }

    /** Dónde empezar por defecto: cerca de un tercio del tema (suele estar el estribillo). */
    fun suggestedStart(durationSec: Long): Long =
        if (durationSec <= SECONDS) 0 else (durationSec * 0.3).toLong().coerceIn(0, durationSec - SECONDS)
}

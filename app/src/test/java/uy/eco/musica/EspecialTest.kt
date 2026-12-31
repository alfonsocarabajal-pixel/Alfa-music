package uy.eco.musica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class EspecialTest {
    /** Lo mismo que hace tools/avisos_gen.py. */
    private fun seal(who: String, json: String): Pair<String, String> {
        val key = MessageDigest.getInstance("SHA-256").digest("alfa-aviso-clave:$who".toByteArray())
        val iv = ByteArray(12) { it.toByte() }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val blob = java.util.Base64.getEncoder().encodeToString(iv + c.doFinal(json.toByteArray()))
        return Especial.fingerprint("alfa-aviso-id:$who") to blob
    }

    private val json = """{"fecha":"2030-01-02","l1":"Hola","l2":"Mundo","avisos":[["10:00","uno"],["12:30","dos"]],"objetivo":true}"""

    @Test
    fun seAbreSoloConLaIdentidadCorrecta() {
        val blobs = mapOf(seal("u:abc", json))
        val d = Especial.open("u:abc", blobs)!!
        assertEquals("2030-01-02", d.date.toString())
        assertEquals("Hola" to "Mundo", d.lines)
        assertEquals(listOf(10, 12), d.steps.map { it.first.hour })
        assertEquals("dos", d.steps[1].second)
        assertTrue(d.target)
        assertNull(Especial.open("u:otro", blobs))
    }

    @Test
    fun sinDatosNoHayNada() {
        assertNull(Especial.open("u:abc", emptyMap()))
    }
}

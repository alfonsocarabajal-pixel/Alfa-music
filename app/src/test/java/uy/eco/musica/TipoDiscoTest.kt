package uy.eco.musica

import org.junit.Assert.assertEquals
import org.junit.Test

class TipoDiscoTest {
    @Test
    fun clasifica() {
        assertEquals("album", TipoDisco.classify("album", "Smash"))
        assertEquals("recopilatorio", TipoDisco.classify("album", "Greatest Hits"))
        assertEquals("vivo", TipoDisco.classify("album", "Live at Lollapalooza"))
        assertEquals("vivo", TipoDisco.classify("album", "MTV Unplugged"))
        assertEquals("single", TipoDisco.classify("single", "Come To Brazil"))
        assertEquals("ep", TipoDisco.classify("ep", "Gone Away"))
        assertEquals("recopilatorio", TipoDisco.classify("album", "Running & Cycling with The Offspring"))
        assertEquals("album", TipoDisco.classify("album", "Americana"))
    }
}

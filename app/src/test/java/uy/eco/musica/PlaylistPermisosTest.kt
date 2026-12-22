package uy.eco.musica

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistPermisosTest {
    private val p = Playlist(
        "x", "Prueba", "Ana", 0, emptyList(),
        owner = "ana", members = listOf("ana", "beto", "caro"), editors = listOf("ana", "beto"),
    )

    @Test
    fun elDuenioYLosEditoresModifican() {
        assertTrue(p.canEdit("ana")); assertTrue(p.canEdit("beto"))
        assertFalse(p.canEdit("caro"))   // solo escucha
        assertFalse(p.canEdit("dani"))   // no la tiene
        assertTrue(p.isOwner("ana")); assertFalse(p.isOwner("beto"))
        assertTrue(p.shared)
    }

    @Test
    fun elAdministradorPuedeTodoMenosLasDeAlfaMusic() {
        assertTrue(p.canEdit("dani", admin = true)); assertTrue(p.isOwner("dani", admin = true))
        val oficial = p.copy(official = true)
        assertFalse(oficial.canEdit("ana")); assertFalse(oficial.canEdit("dani", admin = true))
    }

    @Test
    fun unaNuevaEsPrivada() {
        val nueva = Playlist("", "Mía", "Ana", 0, emptyList(), owner = "ana", members = listOf("ana"), editors = listOf("ana"))
        assertFalse(nueva.shared)
    }
}

package uy.eco.musica

import android.app.Application
import android.graphics.Color
import android.util.TypedValue
import android.view.ContextThemeWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * La ventanita de Google para elegir el Chromecast necesita un tema AppCompat, con el teléfono en
 * modo claro y en modo oscuro. Si falta en alguno, la app se cierra al tocar «Transmitir».
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TemaTransmitirTest {

    @Test
    @Config(qualifiers = "notnight")
    fun modoClaro() = revisar()

    @Test
    @Config(qualifiers = "night")
    fun modoOscuro() = revisar()

    private fun revisar() {
        val theme = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Eco).theme
        val v = TypedValue()
        assertTrue("el tema no es AppCompat", theme.resolveAttribute(androidx.appcompat.R.attr.windowActionBar, v, true))
        // Es el color que usa la ventanita para calcular el contraste: no puede faltar ni ser transparente.
        assertTrue("falta colorPrimary", theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, v, true))
        val color = if (v.resourceId != 0) RuntimeEnvironment.getApplication().getColor(v.resourceId) else v.data
        assertEquals("colorPrimary transparente", 255, Color.alpha(color))
    }
}

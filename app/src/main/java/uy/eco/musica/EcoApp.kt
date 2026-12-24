package uy.eco.musica

import android.app.Application

class EcoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ErrorLog.init(this)
        MotorHost.init(this)
        Content.applyCached(this)
        // Si hay un motor nuevo publicado (YouTube cambió algo), se descarga y se usa sin reinstalar.
        Thread({ MotorHost.checkForUpdate() }, "motor").apply { isDaemon = true }.start()
        // Saludos y radios al día (vienen de Firebase, sin actualizar la app).
        Thread({ Content.refresh(this) }, "contenido").apply { isDaemon = true }.start()
    }
}

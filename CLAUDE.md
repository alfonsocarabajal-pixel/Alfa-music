# Instrucciones para Claude en este proyecto

## Idioma (obligatorio)
- Respondé **siempre en español** (rioplatense, voseo) al usuario, en **todos** los mensajes: respuestas, avisos de fin de tarea, resúmenes y reportes de compilación.
- Esto aplica **especialmente** cuando la respuesta sigue a una notificación automática en inglés (fin de una tarea en segundo plano, resultado de GitHub Actions, salida de herramientas). Esas notificaciones no son mensajes del usuario: el idioma de la respuesta sigue siendo el español.
- Antes de enviar cualquier mensaje, verificá que esté en español.

## Proyecto
- Alfa Music: app Android (Kotlin + Compose + Media3 + NewPipe Extractor) con playlists, grupos, invitaciones y karaoke en Firebase Firestore (API REST).
- Compilación y publicación: GitHub Actions (`.github/workflows/compilar.yml`). La rama `prueba` compila sin publicar; `main` publica.
- Para cambios que no deben generar una versión nueva, usar `[skip ci]` en el mensaje del commit.

## Cambios guardados sin publicar (salen con la próxima versión)
El usuario pidió no generar versiones por cambios chicos: se suben a `main` con `[skip ci]` y se publican junto con el próximo cambio que sí genere versión.
**Ojo:** la revisión diaria publica un motor nuevo cuando sale un extractor nuevo (eso no publica la app). Avisarle al usuario qué cambios pendientes hay.
- (Nada pendiente.)
- Publicado 28/12: tele con tarjeta flotante de controles debajo de las pestañas (`TvNowBar` en RemotoUi.kt, reemplaza a TvTopControls). «Transmitir» a Chromecast (`Transmitir.kt`): Google Cast con el reproductor estándar (sin registro), botón de Google junto a 📺 (solo si hay Chromecast), el celular maneja la cola (`CastLink`) y sirve los temas por el wifi (`CastProxy` con `YtDataSource`, http://IP:puerto/a/ID); radios directo (HLS como application/x-mpegURL). Controles y pantalla reutilizan `TvRemote` (host "cast"). Tema de la app pasó a AppCompat y `MainActivity` a FragmentActivity (lo pide el selector de Chromecast).
- Publicado 27/12 (tercera versión): el mismo código del celular sirve para UNA tele (campos `tele`, `tele_modelo`, `tele_activada`, `tele_version`, `tele_visto` en la invitación; regla publicada 27/12; `Access.onTv`). En Invitaciones: «📺 También en la tele». Enlace corto permanente a la última versión publicada: tinyurl.com/27qmf3pp.

## Publicado el 27/12 (segunda versión, tarde)
«¿Qué tema es?» en radios, música en pausa mientras suena una radio, dedicatorias, tiempo real para el administrador, app para Google TV (controles arriba, teclas del control, modo paisaje, efectos), controlar la tele desde el celular, canal de pruebas para el administrador.
  - prueba-150 (27/12):
  - Radios: «¿Qué tema es?» con el título que manda la emisora (ICY / ID3 en HLS, `onMetadata` en el servicio → `replaceMediaItem` con artista «🎵 …» y extra `eco_al_aire`; se ve en app, notificación y reloj). `IdentifyDialog` busca en streaming: escuchar, agregar a playlist o «Para después» (a la música en pausa). Tarjeta «al aire» arriba en Radios. Las radios que no mandan título no se pueden identificar (no hay reconocimiento por audio).
  - Música mientras suena una radio: se guarda la cola de streaming (`QueueState.saveMusic`, prefs `cola/musica`) y la pestaña muestra «Lo que estabas escuchando» con «Volver a la música».
  - Dedicatorias (`Dedicatorias.kt`): botón 🎁 en Sonando ahora → a quién + texto (≤140). Firebase `grupos/G/dedicatorias` (regla publicada 27/12). WorkManager cada 15 min avisa con notificación; al abrir la app se muestran las nuevas.
  - Arreglo: la carátula de Sonando ahora no cambiaba al pasar de tema.
  - prueba-152 (27/12) suma:
  - Tiempo real SOLO para el administrador y SIN qué se escucha (el usuario lo pidió así; NO mostrar a los demás usuarios ni el tema): `Presencia.kt`, Firebase `presencia/{usuario}` (nombre, equipo, actualizado; regla publicada 27/12). Avisa cada minuto mientras la app está a la vista (MainActivity) o sonando (servicio). En Invitaciones: «🟢 Usando la app ahora» / «Usó la app hace N min».
  - Google TV / Android TV: manifest (touchscreen/leanback no requeridos, LEANBACK_LAUNCHER, banner `tv_banner.xml`) y `Modifier.tvFocus()` (borde y agrandado del elemento elegido con el control). La tele usa un código propio: crear código para la persona existente DESMARCANDO «dar de baja el anterior».
  - prueba-153 (27/12) suma «Reproducir en la tele» (`Remoto.kt`, `RemotoUi.kt`): en la tele, `RemoteServer` dentro del servicio (HTTP en el wifi, anunciado por NSD `_alfamusic._tcp`, clave `X-Alfa` = hash del grupo). En el celular, `TvRemote` busca teles, botón 📺 junto a la ruedita, y con conexión `PlayerUi` manda playNow/playPlaylist/playStations/enqueue a la tele; barrita «📺 En la tele» y pantalla de control (barra del tema, volumen de la tele, «A continuación»). Requiere la app abierta en la tele y el mismo wifi.
  - prueba-155 (27/12) suma: en la tele sin pestaña Invitaciones; controles de lo que suena arriba (`TvTopControls`) y «Atrás» lleva el foco a ⏯; teclas del control (play/pausa, siguiente/anterior, canal ±) en `MainActivity.onKeyDown`; logos de radios en grilla adaptable (más chicos en la tele); tocar un tema de la cola o «Volver a la música» con la tele conectada manda la cola a la tele; canal de pruebas solo para el administrador (Preferencias → «Recibir versiones de prueba», `Updater.testChannel`, toma también los `prueba-N`).
  - prueba-156 (27/12) suma Modo paisaje en la tele (`Paisajes.kt`): fotos destacadas de Wikimedia Commons (lista armada por `tools/paisajes.py` en `.github/workflows/paisajes.yml`, mensual, publicada en Firebase `contenido/paisajes`, 627 fotos), cada 20 s con fundido y acercamiento, tema y autor/licencia abajo, hora arriba.
  - prueba-157 (27/12) suma:
  - Efectos al ritmo de la música (`Efectos.kt`, IGUAL en `desktop/.../pc/Efectos.kt` salvo el package): Barras, Ondas, Círculo, Galaxia, Lava. En la tele el audio llega por `AudioTap` (TeeAudioProcessor, sin micrófono); botón ✨ arriba y opción en Preferencias «sin tocar el control: paisajes / efectos / nada» (pref `reposo`). En la PC: botón ✨ en la barra de abajo y tocando el visor de la skin retro (`EfectosPc.kt`); instalador pc-prueba con eso.
  - Dedicatorias: con la app abierta se revisa cada minuto (se muestran en pantalla) y mientras suena música el servicio revisa cada minuto (notificación). Con la app cerrada y sin música sigue siendo WorkManager cada 15 min (para instantáneo haría falta Firebase Cloud Messaging + un servidor).


## Publicado el 27/12
Arrastrar temas en la cola (dejándolo apretado), audio de a pedazos contra los cortes 403 de YouTube, errores más claros, invitaciones agrupadas por persona, colores fijos (sin teñir con la carátula), estética nueva (portadas, barra flotante, animaciones, Seguir escuchando, radios en grilla), 4 colores con degradé y 10 radios argentinas (lista de radios publicada en Firebase con las AR).
  - prueba-141 (27/12), sin publicar: arrastrar temas en la cola (manija ≡; con aleatorio cambia el orden aleatorio vía comando `uy.eco.musica.MOVE` del servicio) y audio de a pedazos de 1 MB (`YtDataSource.kt`) que renueva el enlace si YouTube corta con 403 (era el 80 % de los errores). El registro de errores ya no anota el primer fallo reintentado; anota la posición («a los M:SS») y si se salteó. Videos no disponibles se saltean sin reintentar.
  - prueba-142 (27/12) suma: Invitaciones agrupadas por persona (campo `user` de la cuenta), otros códigos debajo con «Dar de baja»; al crear código para alguien existente, casilla (marcada) que da de baja los anteriores. Leer invitaciones/personas: rama `leer-personas` → `datos-personas` (cifrado).
  - prueba-143 (27/12) suma: la app ya no se tiñe con el color de la carátula (colores fijos del modo/paleta elegidos).
  - prueba-145 (27/12) suma estética nueva (`Estetica.kt`): portada grande con mosaico en cada playlist y mosaicos en la lista, barra de abajo flotante, «A continuación» en Sonando ahora, carátula que respira, ▶/⏸ animado, barritas de ecualizador en el tema que suena, tipografía más gruesa, «Seguir escuchando» (historial en prefs `seguir`), radios en grilla de 3, búsquedas recientes como chips, estados vacíos con ícono.
  - prueba-147 (27/12) suma: arrastrar en la cola dejando el tema apretado (sin manija); 4 colores nuevos con degradé (Atardecer, Océano; Aurora y Arcoíris animados, campo `glow`/`animated` de `Palette`); 10 radios argentinas (`"pais": "AR"`, chip «AR»; Latina, Pop, Mega y Urbana son HLS → `media3-exoplayer-hls`). Los 40 no tiene transmisión que responda: se puso Blue 100.7.
    - Publicado: subir también la lista de radios a Firebase (`contenido/radios.json` ya tiene las AR; hay que tocarla en un commit sin `[skip ci]` o empujar a `publicar-contenido`). No antes: las versiones viejas mostrarían las AR mezcladas con las FM y no tienen HLS. Mientras tanto la app nueva suma las AR desde sus assets.


## Publicado el 24/12 (versión grande)
Motor que se actualiza solo, actualización silenciosa, contenido remoto, playlists por persona, widget (4 tamaños, fondos), estética (modos y colores, «Sonando ahora», pestaña Música, pestañas deslizables), karaoke para todos con sincronización automática, arbolito del 24/12 al 1/1.
- Detalles técnicos: karaoke en el módulo JVM `karaoke` + KaraokeSync.kt/AudioDecode.kt; memoria en Firebase `grupos/G/karaoke/{videoId}` (leer con la rama `leer-karaoke` → `datos-karaoke`, cifrado). Fondos del widget en `contenido/fondos.json` (igual a `app/src/main/assets/fondos.json`). Playlists personales compartidas desde `listas/X.txt` con `# personal: listas/X.compartir.enc`.
- **Pendiente:** tras 1–2 semanas (≈ 7/1), correr la mudanza otra vez (`mudanza-listas`) y cerrar los grupos con el aviso «⚠️ TU APP ESTÁ VIEJA».
- **App de PC (Windows)** en marcha: módulo `desktop` (Compose Desktop + FFmpeg/JavaCV + motor/karaoke JVM). Compila con `.github/workflows/pc.yml` al subir a la rama `pc-prueba` → prerelease `pc-prueba-N` con `AlfaMusic-PC.msi` (nunca «latest»). `compilar.yml` ignora `desktop/**`. Acceso: mismo código del celular (campo `pc` en la invitación; regla publicada 24/12) o clave ADMIN. Estilo del celular como principal + skin retro propia (Preferencias). La skin no debe copiar a Winamp (diseño y logo propios).
  - Actualización automática de la PC (`Actualizar.kt`, 28/12): al abrir y cada 6 h busca el `pc-prueba-N` más nuevo que `Config.BUILD`, lo baja a %TEMP%\AlfaMusic y ofrece «Actualizar» (script .cmd: msiexec /passive y vuelve a abrir). Instalación por usuario → sin permiso de administrador.
  - Pendiente PC: achicar el instalador (155 MB), teclas multimedia globales, compartir playlists.
- Próximo proyecto: app de escritorio para Windows que reutilice el motor (módulos JVM `motor-api`/`motor`/`karaoke`), Firebase y el contenido remoto.
- «Fechas especiales» (Especial.kt / EspecialUi.kt) ya está en la app. Es secreta: el repositorio es público, así que nunca escribir en commits, README ni acá de qué se trata, para quién es ni la fecha.
- Regla de `errores` pegada en Firebase el 11/12 (la compilación la verifica).
- Mudanza del grupo principal (11/12): sus playlists pasaron a `equipos/principal/playlists`. La ubicación vieja (`grupos/G/playlists`) se vació el 11/12: solo tiene la playlist «⚠️ TU APP ESTÁ VIEJA» para las versiones viejas.

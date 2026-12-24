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
**Ojo:** la revisión diaria publica sola cuando sale un extractor nuevo, y esa versión incluye todo lo que esté en `main`. Avisarle al usuario qué cambios pendientes van a salir así.
- **Playlists por persona** (reemplaza los grupos): app lista y probada en `prueba`, sin publicar. Orden para salir:
  1. ✔ Reglas nuevas pegadas (24/12). 2. ✔ Mudanza hecha (24/12: 12 personas, 12 compartidas, 2 de Alfa Music).
  3. Publicar la versión cuando el usuario diga (antes, volver a correr `mudanza-listas` para pasar cambios recientes de los grupos). 4. Tras 1–2 semanas, correr la mudanza otra vez (actualiza cambios hechos con versiones viejas) y cerrar los grupos con el aviso.
- Estética (AppTheme.kt): Preferencias (ruedita junto a las pestañas) con modos Normal (claro pastel con 4 colores a elegir: violeta, celeste, menta, durazno + tinte de la carátula que suena), Oscuro (negro) y Claro (gris muy suave). Pantalla «sonando ahora» (NowPlaying.kt), karaoke a pantalla completa con carátula difuminada, saludo con el fondo del día, pestañas deslizables (HorizontalPager). Pestaña «Música» = búsqueda + cola (resultados con «Volver a la cola»; sin cola, últimas búsquedas); el reproductor de abajo ya no tiene botón de cola. Íconos del widget: cuadrados con esquinas redondeadas como en la app.
- Widget: 4 tamaños (chico, ancho, mediano, grande) y fondo = carátula difuminada mientras suena un tema; si no, el del día (WidgetLook.kt: fechas especiales en `contenido/fondos.json`, que se manda a Firebase; si no hay fecha, estación + momento del día y notas el finde). `app/src/main/assets/fondos.json` tiene que ser igual (lo verifica una prueba).
- Playlists personales compartidas desde un archivo: `listas/X.txt` con `# personal: listas/X.compartir.enc` (nombres cifrados). THPS2 creada el 24/12.
- Widget de pantalla de inicio (Widget.kt: controles + última playlist, último tema y radio —la última usada o una FM sugerida del día—) y accesos rápidos del ícono (Mis playlists, Radios, Karaoke si tiene permiso): listos, salen con la versión grande.
- Karaoke: la pestaña se llama «Karaoke» y la ven todos (ya no se activa por persona). Sale con la versión grande.
- Karaoke con sugerencias y letra sincronizada automáticamente: sale con la versión grande.
  - Lógica en el módulo JVM `karaoke` (Analysis/Align/RangeFetch, sin Android, reutilizable en escritorio); en la app: KaraokeSync.kt, AudioDecode.kt.
  - Compara acordes (chroma) + ajuste fino por golpes; acepta si es muy clara o si las dos mitades coinciden. Busca la original entre todas las ediciones de LRCLIB.
  - Memoria compartida en Firebase `grupos/G/karaoke/{videoId}` (regla publicada el 24/12) con `detalle` de cada intento. Leerla: push a la rama `leer-karaoke` → rama `datos-karaoke` (cifrado con ALFA_KS_PASS).
  - La prueba con canciones reales (`probar-karaoke`) no sirve desde GitHub: YouTube bloquea esas IP. Ajustar con los `detalle` de los teléfonos.
- Próximo proyecto (después de esta etapa): app de escritorio para Windows que reutilice el motor (módulo JVM `motor-api`/`motor`), Firebase y el contenido remoto. Tenerlo en cuenta: la lógica nueva conviene dejarla fuera de las pantallas de Android cuando se pueda.
- «Fechas especiales» (Especial.kt / EspecialUi.kt) ya está en la app. Es secreta: el repositorio es público, así que nunca escribir en commits, README ni acá de qué se trata, para quién es ni la fecha.
- Regla de `errores` pegada en Firebase el 11/12 (la compilación la verifica).
- Mudanza del grupo principal (11/12): sus playlists pasaron a `equipos/principal/playlists`. La ubicación vieja (`grupos/G/playlists`) se vació el 11/12: solo tiene la playlist «⚠️ TU APP ESTÁ VIEJA» para las versiones viejas.

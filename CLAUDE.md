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
- (ninguno: todo salió en la versión del 11/12)
- «Fechas especiales» (Especial.kt / EspecialUi.kt) ya está en la app. Es secreta: el repositorio es público, así que nunca escribir en commits, README ni acá de qué se trata, para quién es ni la fecha.
- Regla de `errores` pegada en Firebase el 11/12 (la compilación la verifica).
- Mudanza del grupo principal (11/12): sus playlists pasaron a `equipos/principal/playlists`. La ubicación vieja (`grupos/G/playlists`) la siguen usando las versiones viejas; cuando el usuario lo confirme, se vacía y queda solo la playlist «⚠️ TU APP ESTÁ VIEJA» (rama `mudanza-aviso`, que antes vuelve a copiar lo más nuevo).

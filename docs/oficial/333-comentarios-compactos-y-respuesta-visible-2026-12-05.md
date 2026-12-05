# Comentarios compactos y «En respuesta a…» en publicaciones

5 de diciembre de 2026. La revisión móvil integral sigue abierta. Esta entrega publica un
cambio de Android que estaba preparado y probado, pero que no se había publicado.

## Qué cambia

- **`CommentItem.kt`.** Se reorganizan las acciones de cada comentario de publicación:
  - La fecha, «Responder» y las reacciones quedan en una sola fila accesible, que se adapta
    al ancho disponible.
  - Editar, borrar y denunciar pasan a un menú secundario (`MoreVert`).
  - Los permisos no cambian: las acciones del propietario no se muestran a quien solo
    puede denunciar.
  - Se conservan todas las retrollamadas.

  Es el ajuste que el propietario pidió el 16 de noviembre: ordenar las acciones, revisar
  las respuestas y mejorar la legibilidad.
- **`PostCommentWindow.kt`.** Cada fila de la ventana paginada lleva ahora `PostCommentRow`
  (`comment`, `depth`, `replyingToUserName`). El autor del comentario padre se busca en todo
  el conjunto de comentarios, no solo en la página visible. Los comentarios raíz y los
  huérfanos no muestran la etiqueta.
- **`CommentsSheet.kt` y `PostDetailScreen.kt`.** Pasan `replyingToUserName` a `CommentItem`.
  Antes solo lo calculaba `ThreadedCommentItem`, que ninguna de las dos pantallas usa, así
  que «En respuesta a…» nunca se veía en ellas.

## Pruebas

- **JVM** (`PostCommentWindowTest` y pruebas relacionadas): 9 casos en verde (Codex, 4 de
  diciembre).
- **Instrumentadas**, `CommentItemLayoutDeviceTest`, en un AVD Android 16 (API 36) de solo
  lectura: **7/7**.
  - Comentario corto con «Responder» y reacciones en una fila accesible.
  - Respuesta profunda con texto grande en un teléfono estrecho.
  - Reacción seleccionada y retrollamadas principales.
  - Acciones del propietario en el menú.
  - Denunciar sin exponer las acciones del propietario.
  - Temas claro y oscuro.
  - **La hoja de comentarios muestra el autor del padre inmediato.**
- Paquetes de depuración probados, desde la extracción de `584c6a90` con los cambios:
  - `app-debug.apk`: `51090fbc3eff94e938ae87a0903603291f2bc52c72be503271c1759abc4fd422`.
  - `app-debug-androidTest.apk`: `f51f4424cd8f1a2be2e55ef245435205012d22e1124a2d6b088761b2855d3e43`.
- Los dos primeros intentos instrumentados terminaron con «Process crashed». No fue un fallo
  del código, sino un ANR de arranque del emulador: `Process … failed to complete startup`,
  con el hilo principal verificando clases del APK de depuración, de 257 MB, en
  `androidx.startup.AppInitializer` y bajo falta de memoria.
  - Con `cmd package compile -m speed -f` aplicado a los dos paquetes antes de ejecutar, la
    suite pasa completa.
  - El guion queda en las evidencias.

Evidencias en `D:/Novvin-Entregas/evidencias/2026-12-05-comentarios-publicacion`:
- registro 7/7;
- guion de instrumentación;
- respaldo de las versiones locales anteriores de `CommentItem.kt` y de la prueba
  instrumentada, que esta entrega sustituye.

## Pendiente

- La próxima APK de Android incluirá este cambio. La 206 ya enviada no lo contiene.
- El ensayo en dispositivo físico de la pantalla completa de publicación queda para la
  siguiente candidata.

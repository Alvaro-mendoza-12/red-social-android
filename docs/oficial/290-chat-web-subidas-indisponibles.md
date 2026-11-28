# Recuperación de adjuntos del chat web ante HTTP 503

El flujo duradero del chat web guardaba el archivo en IndexedDB y ofrecía reintentar, pero un 503 de `/v1/storage/upload` quedaba sin una explicación útil. Ahora identifica esa respuesta como `OUTBOX_UPLOAD_TEMPORARILY_UNAVAILABLE`. El chat muestra que el adjunto sigue guardado y conserva la acción `Reintentar`.

La reproducción usó dos cuentas ficticias, Chromium, IndexedDB y una API/PostgreSQL aisladas. Se forzó HTTP 503 solo en la petición del adjunto. Tras enviar, recargar y reintentar, se recibieron dos 503, se conservaron los mismos bytes del archivo, siguió visible `Reintentar` y no se creó un mensaje con un adjunto que el servidor no aceptó. Un mensaje de texto independiente sí se guardó para el destinatario. No hubo errores JavaScript.

Pasaron las 27 pruebas dirigidas, las 1.363 pruebas de la suite web, ESLint en los dos módulos y la prueba modificada, y la compilación de publicación con prerender y verificaciones SEO de las 22 páginas públicas. La prueba de navegador y las pruebas automatizadas son evidencias separadas.

El API de Ubuntu respondió `/health 200` y `/ready 503` en la verificación del 28 de noviembre de 2026. ClamAV continúa sin dejar pasar subidas. Este cambio mejora el aviso y la conservación en el cliente web; no repara el escáner, no valida la APK, no despliega cambios ni certifica el producto completo para producción.

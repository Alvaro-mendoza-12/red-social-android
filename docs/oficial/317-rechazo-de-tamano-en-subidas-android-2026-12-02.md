# Rechazo por tamaño en subidas de Android

2 de diciembre de 2026.

Android probaba primero la subida directa y usaba el formulario multipart si el servidor declaraba que esa ruta no estaba disponible. El cliente ya detenía la subida ante un HTTP 413, pero podía entregar el código `PAYLOAD_TOO_LARGE` o el HTML del proxy como mensaje de error. Ahora las dos rutas conservan el estado 413 y usan el mismo aviso de tamaño que las subidas por flujo. El usuario recibe una indicación de elegir un archivo más pequeño.

La referencia reprodujo tres fallos de mensaje. La prueba de compatibilidad observó, en el cuerpo serializado por Ktor, el orden `bucket`, `path`, `file` y el contenido del archivo. Con la corrección pasaron 24 casos JVM en las suites de compatibilidad multipart, política de fallo y subidas por flujo. El ensayo usó el cliente Android y respuestas HTTP simuladas. Queda pendiente probar el aviso en una APK que incluya la corrección y validar el conjunto Android y Ubuntu con el límite de servidor.

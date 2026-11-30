# Juegos de mesa, enlaces y vistas de salas en Android

Ludo muestra la caída del dado al recibir la tirada confirmada por el servidor. Después anuncia el resultado y habilita las fichas que pueden moverse. Con movimiento reducido, el resultado aparece de inmediato. El área de turno reserva su altura y los mensajes de conexión aparecen debajo del tablero.

El botón de chat abre el panel de la mesa y enfoca el campo de texto. Se retiró el acceso al chat privado desde el tablero Android. El perfil del rival sigue disponible. Al cambiar de mesa se limpia el borrador del chat.

Juegos vuelve a abrir el tablero tras perder el renderizador y consulta la partida confirmada. La vista de enlaces de las salas de voz puede recrear su WebView desde la dirección inicial. Los dominios oficiales de Novvin mantienen 18 rutas HTTPS y la app sigue aceptando el esquema `conectate://` de los QR.

## Comprobaciones

- Pasaron 60 pruebas Node y 20 comprobaciones de Chromium en siete juegos. El aviso de conexión desplazaba el tablero unos 45 px en la referencia. Las mediciones con el cambio dieron 0 px en todas las pruebas.
- Dos interfaces de Ludo a 390 px se conectaron a la API real con cuentas de prueba y PGlite en memoria. Ambos jugadores vieron la jugada confirmada. El destinatario recibió el mensaje de mesa. Las fichas se habilitaron tras caer el dado. La API recibió una escritura de chat, una de tirada y una de jugada.
- Pasaron siete pruebas en Android 16. Tres de Juegos cubrieron Ludo y chat, ajedrez y torneo, y reapertura de una partida tras terminar el renderizador. Dos comprobaron la vista de enlaces de voz y dos verificaron la resolución de enlaces Android.
- Se cotejaron los recursos de Juegos dentro de la APK de depuración y el manifiesto binario. Android Lint terminó con cero errores y 342 advertencias en el paquete de laboratorio.

La suite JVM general perdió el ejecutor antes de escribir sus resultados. El segundo ensayo de Documentos sigue pendiente. Se conserva la evidencia de cada ejecución. El código se prepara para las dos ramas estables con la marca de omisión de despliegue. Quedan pendientes el paquete firmado con estos cambios y su comprobación.

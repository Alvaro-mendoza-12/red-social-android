# Reloj del torneo en la prueba Android

El encabezado de la clasificación y el tiempo restante ocupan elementos distintos desde el cambio de diseño del torneo. La prueba Android seguía buscando ambos en el encabezado. Ahora comprueba el texto del encabezado y que el reloj esté visible con el formato de minutos y segundos de la cuenta regresiva.

`assembleDebugAndroidTest` terminó correctamente. `BoardGamesDeviceTest` pasó en Android 16 con los paquetes de depuración precompilados por ART. El caso recorre ajedrez local, una partida en línea con transporte controlado, un movimiento válido, la clasificación semanal, el podio y el reloj. El código del torneo y de los juegos se conserva. Falta el recorrido autenticado entre dos teléfonos y la verificación de notificaciones de invitación.

En el mismo emulador pasaron dos casos de multimedia de invitado. El primero verifica que al volver se reutilicen los píxeles decodificados, sin compartir caché entre cuentas. El segundo reproduce un video local, comprueba la reanudación al volver de segundo plano y conserva una pausa manual. Los ensayos usan recursos y respuestas de prueba.

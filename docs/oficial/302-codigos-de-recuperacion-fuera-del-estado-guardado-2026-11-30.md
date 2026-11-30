# Códigos de recuperación fuera del estado guardado de Android

La versión firmada 9.2.6 (199) volvía a mostrar el código de respaldo introducido a mano cuando Android cerraba el proceso y restauraba la tarea. Se reprodujo con un valor ficticio y la red desactivada. Los registros de referencia están en el [ensayo 301](301-acceso-y-recuperacion-tras-muerte-de-proceso-2026-11-30.md).

`LoginScreen` mantiene en memoria el código y los datos del paso que lo utiliza. Al recuperar la tarea, la persona conserva el formulario de entrada y puede volver a introducir el código. El correo de entrada y la opción de recuperación mantienen su restauración. El flujo de recuperación por correo conserva su almacén cifrado.

Se creó una APK de depuración con este ajuste y se comprobó en Android 16. Se terminó el proceso en segundo plano tres veces y la misma tarea volvió con un PID nuevo en cada caso. Acceso conservó el correo y devolvió el campo de contraseña vacío y oculto. Recuperación por correo conservó su pantalla y el correo. El modo de código de respaldo volvió al paso anterior y mostró el campo vacío al abrirlo de nuevo. Se usaron datos ficticios y no se envió ninguna solicitud.

Pasaron 3648 pruebas JVM en 607 clases con una ruta temporal corta. Los recibos de la compilación, el recorrido Android y la suite JVM se conservaron en `2026-11-30-acceso-credenciales-transitorias` y `2026-11-30-acceso-jvm`. El paquete firmado 199 corresponde a la referencia anterior al ajuste. La comprobación en la nueva APK firmada y los recorridos autenticados de recuperación por correo continúan pendientes.

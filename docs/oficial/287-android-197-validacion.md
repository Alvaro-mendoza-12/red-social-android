# Novvin 9.2.4 (197)

La versión parte de `176c09218f61cff12d234088e51f1ca5be4aa532`. Incorpora la reconexión del motor de voz de Android cuando cambia el identificador de señalización. Los detalles y el ensayo nativo de la corrección están en el [informe 286](286-android-reconexion-de-voz-nativa.md).

Los APK universal y ARM64 y el AAB se compilaron desde `af58f24b3b4e0f43166557354966644cef94887b`. Se verificó el certificado de la versión 196, el paquete `conectate.com`, el SDK objetivo 36 y la compatibilidad con páginas de 16 KiB. Las partidas incorporadas a Android conservaron los cinco recursos de Juegos de mesa verificados. El informe del optimizador identifica el código de reconexión en el paquete de lanzamiento.

Pasaron 3.643 pruebas JVM en 606 clases, sin fallos, errores ni omisiones. El AAB ocupa 125.440.896 bytes, por debajo del presupuesto de 209.715.200 bytes. Los APK universal y ARM64 ocupan 214.010.402 y 87.680.549 bytes, respectivamente.

En el emulador Android 16 se actualizó la instalación firmada de 196 a 197. El arranque sin conexión permitió entrar como invitado y no mostró un aviso falso de actualización. La navegación abrió Mensajes, Videos, Social, Juegos y Perfil. Búsqueda y comentarios mostraron su error sin conexión y se recuperaron al reintentar. La salida de invitado volvió al inicio de sesión y no se registraron cierres de la aplicación durante el recorrido.

La revisión de producción sigue abierta. Quedan por verificar el audio entre teléfonos, la notificación de invitaciones de LIVE y el tránsito de voz por TURN. La API de Ubuntu seguía devolviendo HTTP 503 en `/ready` por las firmas de ClamAV al iniciar esta compilación.

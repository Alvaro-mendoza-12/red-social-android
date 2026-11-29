# Borradores de encuestas y preguntas de LIVE

El borrador de una encuesta permanece al cambiar de pestaña. Android registra por separado las confirmaciones de encuestas y preguntas. Si el servidor confirma una encuesta, se limpia ese formulario. Si confirma una pregunta, se limpia solo la pregunta. Los envíos fallidos conservan el borrador y el identificador de solicitud para poder reintentar.

Gradle terminó `assembleDebug`, `assembleDebugAndroidTest` y ocho clases JVM con 70 casos aprobados. Once corresponden al estado y la sesión de LIVE, 25 al controlador de Rondas, 23 a Invitado y ocho a administración. Los otros tres correspondían al reloj auxiliar que la continuación 297 sustituyó en las pruebas. La APK de depuración 9.2.4 (197) se construyó en el worktree compartido y conserva las modificaciones locales ajenas de ese entorno.

Pasaron siete casos de `LiveAudienceInteractionDeviceTest` en un emulador Android 16 con Wi-Fi y datos desactivados y los paquetes precompilados por ART. El caso nuevo confirma una pregunta con una encuesta sin enviar, recupera la encuesta al volver y la confirma sin borrar la siguiente pregunta. También comprueba que una encuesta ya confirmada abre un formulario vacío. El primer intento se detuvo antes de instalar porque el servicio de telefonía del emulador aún no estaba disponible. El reintento esperó los servicios del sistema y ejecutó la suite completa.

La comprobación usa respuestas controladas. Quedan pendientes el recorrido autenticado en LIVE desde dos teléfonos y una APK firmada que incorpore este cambio y el de Rondas.

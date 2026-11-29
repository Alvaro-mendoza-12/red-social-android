# Participación en directos con poco espacio

El diálogo Android de encuestas y preguntas mide el espacio que le da su ventana. Las pestañas, las duraciones de encuesta y los controles de moderación pasan a otra fila cuando falta ancho. El contenido se puede desplazar y el botón de cierre queda en la cabecera.

`assembleDebug` y `assembleDebugAndroidTest` terminaron correctamente. Los paquetes de laboratorio corresponden a Novvin `9.2.4-debug (197)` y se generaron en el worktree compartido, con los cambios locales ajenos que ya estaban presentes. En un emulador Android 16 con datos aislados y los paquetes precompilados por ART pasaron seis pruebas de participación y tres del formulario de avisos de administración. El caso nuevo usa 170 × 300 dp y texto al 150 %. Comprueba el cambio de pestaña, la disposición y selección de la duración y la visibilidad de Cerrar. La prueba del administrador usa un receptor local y conserva la verificación de permisos y borrador.

La primera instalación encontró en el emulador base una APK con otra firma. Se cambió a una partición nueva. En el ensayo con instalación limpia y sin precompilación, Android informó tres ANR de arranque de la app de depuración y también ANR de servicios del emulador. La instrumentación no llegó a ejecutar métodos en ese ensayo. Las pruebas posteriores sirven como evidencia de interfaz en emulador. Sigue pendiente medir el arranque en frío de un candidato firmado en un teléfono.

Pasaron 59 casos Node de los recursos fuente de juegos que Android incorpora. Cubren reglas, conexión, invitaciones, reintentos y torneo con respuestas controladas. Ninguno usa partidas ni notificaciones de producción.

En el mismo emulador, la prueba nativa de Juegos recorrió ajedrez local, una partida en línea simulada y el torneo. Mostró el podio, el ranking y `4:40` en el reloj. Falló la última aserción, que todavía esperaba encontrar el reloj dentro del encabezado. Su corrección y repetición quedan separadas del cambio de LIVE.

El 28 de noviembre, a las 21:53 COT, `/health` y `/ready` del API público devolvieron HTTP 200 y `ok: true`. `/ready` anunció ClamAV 1.4.6. Se verificó la disponibilidad con lecturas públicas. Sigue pendiente el recorrido autenticado de subida y descarga de adjuntos.

La revisión de código detectó dos casos pendientes en LIVE. El formulario de encuesta pierde su borrador al cambiar de pestaña. Una confirmación de encuesta también borra el borrador de pregunta porque ambos comparten el mismo contador de confirmación. El ajuste visual no incluye esa corrección ni un nuevo paquete firmado.

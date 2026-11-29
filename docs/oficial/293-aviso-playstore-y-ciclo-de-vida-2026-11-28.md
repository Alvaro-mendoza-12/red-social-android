# Aviso de Google Play y revisión de lint Android

El recordatorio registra y retira su observador directamente en `ProcessLifecycleOwner`. Con esto se elimina el campo señalado por `StaticFieldLeak`. El observador ya se retiraba antes del cambio, por lo que la advertencia por sí sola no demostraba una fuga.

Las cinco pruebas de `PlayStoreUpdateReminderTest` pasaron con el cambio compilado. Cubren la reapertura tras cancelar, la comparación con la versión instalada, los reintentos tras un fallo, el tiempo límite y el descarte de respuestas tardías. Sigue pendiente comprobar el aviso y la apertura de Google Play en una instalación distribuida por la tienda.

El `lintRelease` anterior al ajuste terminó con 354 advertencias y cero errores. El recuento corresponde al worktree compartido, que incluía un cambio local ajeno en el manifiesto. Sigue pendiente repetir el análisis sobre el candidato firmado o su código exacto para confirmar el recuento y la desaparición de `StaticFieldLeak`.

La lectura de `VoiceRoomLinkDialog` confirmó los bloqueos de acceso a archivos y contenido local, la restricción de tráfico mixto y la destrucción de la vista al salir de primer plano. La vista aún carga páginas de terceros con JavaScript. Queda pendiente comprobar su navegación y recuperación en Android. Los dos almacenamientos que lint señaló por usar `commit()` requieren revisar durabilidad e invalidación antes de sustituir las escrituras síncronas. En el diálogo de participación en directos queda pendiente comprobar el espacio real disponible en modo multiventana.

Esta continuación no incluye APK ni AAB nuevos.

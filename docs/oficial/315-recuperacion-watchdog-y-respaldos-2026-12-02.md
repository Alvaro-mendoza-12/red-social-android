# Recuperación de Nginx y comprobación del respaldo

2 de diciembre de 2026 · Revisión de preparación para producción.

## Recuperación automática

Durante la recuperación del stack, el watchdog reiniciaba `edge` si fallaba `nginx -t`. El proxy puede seguir atendiendo con la configuración anterior y fallar al arrancar con la configuración en disco. El watchdog devuelve un error de validación y conserva el proceso de `edge`. Después de una validación correcta, mantiene el reinicio como respaldo si falla la recarga.

La referencia ejecutó `compose restart edge` tras fallar `nginx -t`. Con el ajuste pasaron cuatro escenarios en Git Bash con Docker y las sondas simulados. Una configuración rechazada devuelve error y conserva `edge`, una recarga fallida con configuración válida ejecuta el reinicio, una recarga correcta recupera el servicio y un stack sano sigue atendiendo. Se añadieron dos regresiones a la suite del watchdog para Linux. La comprobación local usó el script real con servicios simulados. La activación del ajuste en Ubuntu y el ensayo con Nginx y Docker reales quedan pendientes.

## Restauración y aceptación móvil

El verificador real del archivo de medios pasó seis casos con datos sintéticos. Aceptó un archivo íntegro y un enlace duro válido. Rechazó un archivo con contenido alterado de igual tamaño, un objeto faltante, una fila heredada que cambió durante la copia y un archivo gzip truncado.

El respaldo del 26 de noviembre a las 03:20 de Bogotá recuperó 279 tablas con roles, propietarios y permisos en PostgreSQL aislado. El archivo de medios pasó la comprobación de integridad. Siguen pendientes el arranque de la aplicación desde un respaldo actual y la lectura autenticada de un avatar y un adjunto restaurados. [Ensayo de restauración real](258-notificaciones-ajustes-y-restauracion-2026-11-27.md#respaldo-real-en-restauración-aislada).

La aceptación de la APK firmada 9.2.10 (203) en un emulador aislado confirmó el acceso de invitado, el registro, el inicio de sesión y la recuperación de contraseña con una cuenta de prueba. Para mensajería, llamadas, audio de salas y partidas en línea siguen pendientes las pruebas entre dispositivos. [Estado de la entrega Android](313-entrega-android-203-y-operacion-2026-12-01.md).

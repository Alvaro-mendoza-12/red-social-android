# Reconexión de Android ante una interrupción del servicio

2 de diciembre de 2026. Novvin usa un WebSocket compartido para recibir eventos de chats y otras pantallas desde el servidor Ubuntu. En la versión 9.2.10 (203), al fallar ese transporte, cada cliente esperaba 900 ms antes de reconectar. Abrir otra pantalla podía iniciar un intento durante esa espera.

Android ahora conserva las suscripciones y programa un único reintento por conexión. La primera espera varía entre 0,9 y 1,8 s. Después aumenta hasta una ventana de 4 a 8 s. Una conexión autenticada que dura 30 s restablece la espera inicial. Una respuesta HTTP 429 o 503 con `Retry-After` aplaza el intento hasta después del plazo del servidor. Ante una credencial revocada o caducada, se espera al cambio de token. El cliente también confirma el cierre solicitado por el servidor.

## Interrupción de 24 segundos

Doce sesiones sintéticas abrieron su propia suscripción y recibieron un evento. Un servidor de laboratorio cortó sus conexiones y respondió HTTP 503 durante 24 segundos. Al volver, el servidor registró la reanudación de cada suscripción y el cliente comprobó la recepción de otro evento. El plazo de recuperación se mide desde el final de la interrupción hasta la suscripción observada por el servidor.

| Transporte ensayado | Intentos durante el corte | Suscripciones recuperadas | Primera y última recuperación |
| --- | ---: | ---: | ---: |
| Código de la 203 en JVM, referencia | 312 | 12 de 12 | 0,500 a 0,575 s |
| Propuesta intermedia con techo de 30 s, JVM | 48 | 12 de 12 | 10,793 a 24,222 s |
| Corrección con techo de 8 s, JVM | 60 | 12 de 12 | 1,239 a 5,779 s |
| Corrección con techo de 8 s, Moto g04 | 57 | 12 de 12 | 0,040 a 5,626 s |

El techo elegido redujo los intentos un 80,8 % en la comparación JVM. La recuperación más lenta aumentó de 0,575 a 5,779 s. La prueba física ejecutó el transporte corregido con ART en Android 14 y enlazó el servidor del laboratorio por USB. Las doce sesiones compartieron ese teléfono. El experimento midió la reanudación de eventos nuevos. La recuperación del historial perdido y el aviso de una llamada durante el corte requieren sus propios recorridos.

## Wi‑Fi y datos móviles

Una aplicación temporal de instrumentación usó las fuentes del resolvedor de Novvin, los dos orígenes públicos de la configuración firmada 203 y OkHttp 4.12. Cada ejecución solicitó un transporte a Android y vinculó exclusivamente su propio proceso. La aplicación de diagnóstico se retiró al terminar.

- **Wi‑Fi.** El sistema devolvió una dirección CGNAT para el origen y el resolvedor de Novvin obtuvo dos IPv4 públicas. En dos ejecuciones, `/health` y `/ready` devolvieron HTTP 200 y `/ready` anunció 26 capacidades. En la segunda, las respuestas tardaron 1.060 y 254 ms. El dominio de marca respondió 200 y el control de conectividad de Android, 204.
- **Datos móviles.** Android permitió solicitar la red celular. Siguió sin validarla durante las dos ejecuciones. El resolvedor obtuvo direcciones públicas. En la segunda se abrió TCP y comenzó TLS con el origen, el dominio de marca y el control de Android. Los tres destinos agotaron su plazo antes de recibir cabeceras HTTP. La aceptación por datos móviles queda abierta hasta repetir con conectividad celular operativa.
- **Control de escritorio.** El origen respondió 200 a `/health` y `/ready`. Anunció 26 capacidades. Las sondas de disponibilidad corresponden a tráfico ordinario.

La primera sonda pública del ejecutable de transporte llevaba la configuración de un dominio ficticio de depuración y agotó su plazo en Wi‑Fi. Las dos mediciones por transporte de este apartado usan la configuración de la 203.

## Regresión y entrega

En la referencia `289e154d` se reprodujeron tres fallos en 19 pruebas. Una nueva suscripción se saltó la espera, una credencial revocada volvió a abrir el socket y el cliente omitió la confirmación de cierre. En la corrección pasaron 26 pruebas JVM de reconexión, admisión y suscripciones. Cubren también múltiples pantallas, cambios de cuenta o token durante la espera, conexiones intermitentes y los formatos de segundos y de fecha de `Retry-After`.

La APK 9.2.10 (203) instalada durante el ensayo precede a esta corrección. La validación de su sucesora firmada, la llamada con audio en ambos sentidos, la notificación con la aplicación en segundo plano y la capacidad sostenida del Ubuntu activo son comprobaciones independientes. [Mediciones de la ronda](../quality/evidence/314-reconexion-android.json) · [Entrega Android 203](313-entrega-android-203-y-operacion-2026-12-01.md)

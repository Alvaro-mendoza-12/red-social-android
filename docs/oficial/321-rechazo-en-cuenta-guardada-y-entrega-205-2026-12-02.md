# 321 — Rechazar una llamada en otra cuenta guardada

Novvin Android 9.2.12 (205) confirma el rechazo con la sesión que recibió la invitación. Antes de avisar a quien llama, la aplicación espera a que Ubuntu acepte el cambio de estado. Si esa sesión ha caducado, la renueva una sola vez. La API de Ubuntu impide que el rechazo desde un segundo dispositivo termine una llamada ya contestada. [Prueba pública con dos sesiones](324-llamadas-en-dos-dispositivos-y-publicaciones-compartidas-2026-12-02.md) [Resultados y paquetes](../quality/evidence/321-rechazo-cuentas-y-entrega.json)

## Actualización y prueba con tres cuentas

En un Android 15 virtual con Google Play Services se instalaron las APK universales firmadas. Una cuenta inició la llamada desde su chat de prueba, otra la recibió y una tercera permaneció activa en Android. El proceso de Novvin estaba cerrado y la pantalla apagada antes de cada envío. El cliente de quien llamaba permaneció suscrito por WebSocket. Los estados se leyeron antes de que quien inició la llamada hiciera la limpieza.

| Versión | Tiempo hasta el aviso | Resultado tras pulsar Rechazar |
| --- | ---: | --- |
| 9.2.11 (204) | 9,219 s | El destinatario siguió como `invited` y la llamada como `ringing`. Quien llamó siguió sin recibir la respuesta durante la observación. |
| 9.2.12 (205) | 5,422 s | Ubuntu confirmó `declined` y `ended`. Quien llamó recibió `call_response` con `decline` para la misma llamada y el mismo destinatario. |

La instalación sobre 204 conservó el identificador de aplicación de Android, la fecha de primera instalación y las cuentas guardadas. En ambos recorridos, al abrir Novvin volvió a mostrarse la cuenta que estaba activa antes de la llamada. Se retiraron las tres cuentas sintéticas. Sus credenciales devolvieron HTTP 401 y el servidor registró cero tokens de notificación asociados. En la variante `testReleaseUnitTest` pasaron 18 pruebas de selección de cuenta, protocolo de llamada e identidad de las acciones de notificación.

## Paquetes de la 205

Los 2.190 archivos que intervienen en la compilación se cotejaron con el commit `d6eebca7ff4dc1edabf0fe8455849c75ea603cbb`. Las dos APK y el AAB tienen el certificado de la entrega 197. Se comprobaron el manifiesto, la alineación de 16 KiB, la configuración R8 y el presupuesto de tamaño.

| Archivo | Bytes | SHA-256 |
| --- | ---: | --- |
| `Novvin-9.2.12-205-d6eebca7-arm64-v8a.apk` | 87.685.162 | `9fd9930ff752292de2f134661f7df30c66ddcf45507da6f71c30bc11fcdeaded` |
| `Novvin-9.2.12-205-d6eebca7-universal.apk` | 214.015.015 | `59776bf7ec8c3e8e861d16106d2962021c0196d3224d402ccd3b8e3fbc05acff` |
| `Novvin-9.2.12-205-d6eebca7.aab` | 125.476.350 | `52d7e939f0c56684d8ae5d5e406f07ddeb4f7f18896cfb0754935d1303d61ba8` |

## Capacidad antes del ajuste de actividad de las sesiones

En un laboratorio aislado, diez cuentas consultaron el feed, perfiles y notificaciones y enviaron mensajes privados. Cinco clientes escucharon avisos en tiempo real. Se usaron las imágenes que atendían Novvin antes de las 22:35 de Bogotá, el bus local del gateway, un máximo de 128 verificaciones de identidad y un pool de diez conexiones a PostgreSQL. Cada escalón duró 180 s. El generador admitía hasta 16 solicitudes en vuelo. Una medición posterior compara la nueva API y la anterior. [Actividad de sesiones y despliegue](323-actividad-y-vigencia-de-sesiones-en-ubuntu-2026-12-02.md)

| Ritmo | HTTP 2xx / turnos previstos | Avisos dentro de 3 s | Peor p95 HTTP en ventanas de 10 s |
| ---: | ---: | ---: | ---: |
| 8/s | 1.439 / 1.440 | 360 / 360 | 173 ms |
| 10/s | 1.800 / 1.800 | 450 / 450 | 454 ms |
| 12/s | 2.142 / 2.160 | 533 / 534 | 3.101 ms |

A 8/s el generador omitió un turno por retraso de programación. A 12/s agotó su cupo de concurrencia en 18 turnos. Todas las solicitudes despachadas terminaron en 2xx y, después de cada etapa, pasaron diez lecturas del feed y cinco sondas de preparación. El servicio siguió atendiendo mientras crecía la latencia. El ensayo previo de 15 minutos completó 5.400 solicitudes y 1.350 avisos a 6/s. Estas mediciones describen la mezcla y duración ensayadas. [Medición sostenida y ajuste de reconexión](318-entrega-android-204-y-capacidad-ubuntu-2026-12-02.md)

Para comprobar si el cupo del generador explicaba el deterioro, se repitieron los 12/s en dos instancias nuevas con la misma configuración de Ubuntu. Al permitir 32 solicitudes en vuelo, las 94 despachadas terminaron en 2xx y sólo 10 de 24 avisos llegaron dentro de tres segundos. El ensayo se detuvo a los 11 s por el umbral de fallos de entrega. En la repetición con cupo 16 hubo 130 respuestas 2xx y 26 de 33 avisos a tiempo antes de detenerse a los 15 s. El punto de degradación varió entre repeticiones. En ambos casos, las diez lecturas del feed y las cinco sondas de preparación posteriores pasaron, y el contador de descarte de carga quedó en cero.

El Moto g04 con 203 y la 204 firmada intercambiaron tráfico de voz por Wi-Fi. También se comprobó la recuperación al regresar el Wi-Fi. Siguen pendientes una llamada con datos móviles que tengan salida a Internet, la escucha humana de la voz, la revisión móvil de otros módulos, los recorridos autenticados de la web y la distribución de la 205 en Play. [Ensayo físico](320-llamadas-fcm-y-recuperacion-del-moto-2026-12-02.md) · [Verificación de Android en CI](322-descarga-verificada-de-robolectric-en-ci-2026-12-02.md) · [Cobertura de revisión](review-coverage.json)

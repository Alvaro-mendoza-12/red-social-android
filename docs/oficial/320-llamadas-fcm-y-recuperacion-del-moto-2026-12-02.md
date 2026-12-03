# 320 — Llamadas y notificaciones con el Moto g04

El Moto g04 con Android 14 y Novvin 9.2.10 (203) recibió dos llamadas con la pantalla bloqueada y realizó una tercera a la APK firmada 9.2.11 (204) en Android 15. Se usaron dos cuentas nuevas en un chat privado de prueba y el servidor público de Novvin. El teléfono volvió al perfil habitual con Novvin 203 y el Wi-Fi activo. El perfil temporal y las dos cuentas de prueba se retiraron. [Resultados de dispositivo](../quality/evidence/320-comunicaciones-android.json)

## Llamadas de voz

| Recorrido | Observación |
| --- | --- |
| 204 llama al Moto bloqueado por Wi-Fi, primer intento | La notificación de llamada apareció a los 3,406 s. Se contestó desde Android. Ambos extremos mostraron tiempo de llamada y el emulador colgó. |
| 204 llama al Moto bloqueado por Wi-Fi, segundo intento | La notificación apareció a los 2,813 s. En la interfaz de red del emulador se contaron 955 paquetes de audio enviados y 947 recibidos durante unos 19 s. |
| El Moto llama a la 204, que está en primer plano | Se contestó en la 204. Se apagó el Wi-Fi del Moto durante 5,282 s. Tras recuperarse la red, en el emulador se contaron 864 paquetes enviados y 866 recibidos. Ambos extremos siguieron mostrando tiempo de llamada hasta colgar. |

Se contaron las cabeceras del tráfico cifrado del emulador desechable durante la llamada de voz. Se exigieron una pareja de flujos en ambos sentidos, identificadores y secuencias RTP consistentes, avance temporal y tráfico de control en los mismos puertos. Los recuentos posteriores al corte empiezan cuando Android volvió a validar el Wi-Fi. La inteligibilidad y el volumen quedan pendientes de una escucha humana. [Cabecera RTP](https://www.rfc-editor.org/rfc/rfc3550.html#section-5.1) · [Identificación del tráfico multimedia](https://www.rfc-editor.org/rfc/rfc7983.html#section-7)

## Notificaciones de mensajes

El primer mensaje llegó al Moto en segundo plano con la pantalla apagada. Se detectó a los 5,750 s. En otra pasada se detuvo la aplicación con la acción de Android para cerrar el proceso y sus servicios. Justo antes del envío el proceso estaba ausente y el paquete seguía habilitado para recibir mensajes. El servidor aceptó el mensaje con HTTP 201. El registro de Android mostró que el receptor de Firebase arrancó el proceso de Novvin, y la notificación del perfil temporal mostró el texto específico de la prueba a los 5,672 s. Los intervalos incluyen la detección por sondeo. [Acción de Android para detener la aplicación](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping)

En un segundo Android 15 virtual con Google Play Services se instaló exactamente la APK universal 204 firmada. Con su proceso ausente y la pantalla apagada, Firebase inició la aplicación y Android mostró el contenido específico del mensaje a los 5,765 s del envío.

En ese emulador se probó también el botón **Rechazar**. Una de las dos cuentas inició la invitación desde la API en su chat. Con la 204 cerrada y la pantalla apagada, la notificación de llamada apareció a los 3,234 s. Al pulsar el botón nativo, el registro de la llamada confirmó el estado `declined` para el destinatario. Al cerrar el ensayo la sesión figuraba como `ended`. Durante el primer arranque de esta imagen virtual Android mostró un aviso de proceso del sistema ocupado. Tras elegir esperar se completaron el inicio de sesión y las dos pruebas.

## Datos móviles y alcance

Android pasó al transporte celular con los datos habilitados, pero la red siguió sin validación de Internet durante 33 s. En la prueba de rutas con esa misma línea, las solicitudes HTTPS tanto a Novvin como al control de conectividad de Android agotaron su tiempo de espera. El cambio de una llamada entre Wi-Fi y una red celular con Internet sigue pendiente. La recuperación de la llamada al regresar el Wi-Fi sí quedó medida. [Diagnóstico de conectividad](314-reconexion-android-y-redes-del-moto-2026-12-02.md)

La publicación en Google Play queda pendiente para la 204. Continúan abiertos la revisión móvil por módulo y los recorridos autenticados de la web. [Entrega y capacidad de Ubuntu](318-entrega-android-204-y-capacidad-ubuntu-2026-12-02.md) · [Cobertura de revisión](review-coverage.json)

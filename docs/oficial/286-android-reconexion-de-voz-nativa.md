# Reconexión de voz en Android

Revisión del 28 de noviembre de 2026 sobre `c995113a95be53d1d7d8c5ed0c8bf0c6f8501bf7`. La sala podía conservar conexiones WebRTC y candidatos ICE asociados a la identidad de señalización anterior. Un reingreso con otro identificador vuelve a negociar con los participantes actuales y conserva la captura local. Una reconexión que mantiene su identificador conserva también sus conexiones.

El repositorio espera a que el motor aplique el nuevo identificador antes de pedir el ingreso. Los eventos de medios se procesan desde la sesión confirmada de la sala. Los callbacks SDP iniciados en una generación anterior se descartan.

## Verificación

Se ensamblaron el APK QA `9.2.3-qa` (196) y el paquete completo de pruebas de comunicaciones. La compilación detectó dos pruebas desfasadas. La de LIVE usa ahora un cliente de tiempo real con la sesión de la cuenta ficticia y la de Perfil usa la firma vigente de `BadgeRow`.

En un emulador Android 16 x86_64, la variante de referencia conservó incorrectamente el participante anterior y falló en la aserción prevista. La variante corregida pasó. Con el mismo identificador mantuvo la conexión existente. Al cambiarlo, retiró la conexión antes del reingreso y pudo crear una nueva conexión para el mismo participante. También pasó la prueba del encabezado de Perfil. Para completar el arranque del APK QA sin optimización en el emulador, se verificó el DEX de la app y de su paquete de pruebas antes de ejecutarlos. La prueba de invitación LIVE quedó compilada y pendiente de ejecución autenticada.

## Alcance

La prueba de regresión comprueba el ciclo de las conexiones del motor WebRTC nativo. No cubre todavía el audio entre teléfonos, una red móvil con TURN ni el flujo completo de una sala Android frente a Ubuntu. La versión firmada 9.2.3 (196) se documentó antes de este cambio. La API de producción seguía respondiendo HTTP 503 en `/ready` al iniciar la revisión.

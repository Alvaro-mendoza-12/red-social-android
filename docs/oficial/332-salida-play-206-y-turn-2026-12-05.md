# 332 — Candidata 206 y relevo TURN de producción

## Google Play

El 5 de diciembre de 2026, la API de Google Play confirmó `203 (9.2.10)` en estado publicado en la pista de producción. La huella de la firma aplicada por Google a los APK de esa versión coincide con la segunda huella de Asset Links del dominio de Novvin.

La carga privada del AAB `206 (9.2.13)` devolvió el código correcto y SHA-256 `13fc38bb24b3d66b460ef2fdfc0057983d56c08fde16b7452ffcc518d2f1bb1e`. El AAB incluye el mapa de ofuscación. Tras preparar la pista de producción dentro de esa edición, Google devolvió HTTP 403 `PERMISSION_DENIED` en la validación. Se descartó la edición y una nueva lectura confirmó que la 203 sigue publicada. La 206 requiere una sesión con permiso para enviar la actualización y una comprobación de instalación desde la tienda en un teléfono físico. [Candidata Android](328-seleccion-tras-eliminar-y-entrega-206-2026-12-03.md) · [Ediciones de Google Play](https://developers.google.com/android-publisher/edits)

## TURN

La señalización efectiva anunciaba solo el VPS externo. La configuración predeterminada de Compose excluía el perfil TURN local y el control de salud no dependía del contenedor Coturn local. Se detuvo ese contenedor y se desactivó su reinicio automático. El volumen quedó disponible para retorno. Antes y después respondieron STUN por UDP y TLS del VPS, el inicio de Socket.IO para llamadas, la API y LeeContigo.

Después del cambio, una cuenta temporal de Novvin obtuvo credenciales en el endpoint de producción. Dos pares WebRTC se comunicaron mediante TURN/TLS por el puerto 443 y completaron un intercambio de datos en 2,36 s. Se retiró la cuenta de prueba. El resultado verifica el relevo de datos y la obtención de credenciales. Quedan pendientes la prueba física de voz y el nivel de parches del VPS.

La unidad SSH de Ferrenorte sigue habilitada en el sistema. La cuenta operativa de Ubuntu requiere autorización de administrador para detenerla. [Estado general de Ubuntu](331-web-estable-y-servicios-ubuntu-2026-12-05.md)

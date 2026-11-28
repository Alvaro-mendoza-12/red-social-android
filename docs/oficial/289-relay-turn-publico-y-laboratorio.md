# Transportes TURN públicos y verificación de relé

El 28 de noviembre de 2026, la señalización activa de Novvin anunció UDP y TCP en el puerto 3478 y TLS en el puerto 443. El relé respondió a peticiones STUN Binding desde Windows y Ubuntu por los tres transportes. La primera petición UDP desde Windows agotó cinco segundos y el segundo intento respondió. TCP y TLS respondieron en las dos tandas. TLS validó el nombre y la cadena del certificado, con vencimiento registrado el 18 de febrero de 2027.

En una red Docker interna se verificó también el tránsito autenticado con la misma imagen de Coturn que usa el servidor activo. Dos asignaciones de prueba, con credenciales efímeras, intercambiaron 16 de 16 paquetes por transporte del cliente al relé en UDP, TCP y TLS. El laboratorio comprobó la CA de prueba para TLS y se eliminó al terminar. Se ejecutó con `turnutils_uclient` en modo de comunicación entre asignaciones, según el [manual de Coturn](https://github.com/coturn/coturn/blob/master/man/man1/turnutils.1).

La prueba pública confirma alcance y respuesta STUN en los puertos anunciados. La transferencia autenticada de paquetes se verificó en el laboratorio. El [informe 288](288-voz-web-relay-turn.md) documenta además audio WebRTC tras reconexión en dos navegadores mediante TURN TCP. Queda pendiente la transferencia de audio con la APK firmada en teléfonos y redes móviles reales.

Las rutas de aplicación `/app/voice` y `/app/calls` de `novvinapp.com` redirigieron a Ubuntu. Su endpoint de credenciales TURN devolvió HTTP 401 con `Cache-Control: no-store` al consultarlo sin sesión. Ubuntu mantuvo HTTP 200 en `/health` y HTTP 503 en `/ready`. Las firmas de ClamAV seguían en la versión 28194.

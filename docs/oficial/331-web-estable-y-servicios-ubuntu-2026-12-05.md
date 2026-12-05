# 331 — Web estable, servicios de Ubuntu y portada

El 5 de diciembre de 2026 se activó la aplicación web de Novvin en el origen local 4213. Se cotejaron 698 entradas del build con el commit `02cd0ff43e731a219b697588b3dd0b1d860a754b`. Cambió el manejador raíz de Funnel y se conservó su configuración para los demás manejadores. El origen 4212 quedó detenido, con sus archivos y su contenedor preservados para retorno. La ruta de autorización de Capy devuelve 404.

En Chromium, una cuenta temporal entró desde `novvinapp.com` y abrió Mensajes a 390 píxeles de ancho. El acceso devolvió 200, sin errores JavaScript ni desbordamiento horizontal en ese recorrido. La cuenta se retiró al terminar. La revisión integral de flujos autenticados continúa abierta.

## Servicios de Ubuntu

| Servicio | Comprobación posterior al cambio |
| --- | --- |
| Nginx 1.30.7 | Sirve la configuración de Git. Pasaron las rutas de API y Socket.IO. Las métricas internas devuelven 404 por la entrada pública 8443. |
| Asistente | Respondió una consulta de prueba tras arrancar. |
| Pasarela en tiempo real | Recuperó la salud en el modo local configurado. La imagen también pasó un ensayo separado con Redis. |
| Antivirus de almacenamiento, actualizador y antivirus de encuestas | ClamAV 1.4.7. Se escaneó un archivo benigno en ambos servicios en aislamiento. La API confirmó escaneo obligatorio con firmas 28202. |
| Conversor de Office | Convirtió DOCX a PDF en aislamiento y un archivo de texto de control a PDF después de activarse. Se confirmaron las versiones de sus bibliotecas. |
| Redis 7.4.12 | Se verificó un RDB nuevo antes del cambio. Se conservó el volumen con AOF y se recuperó el enlace de señalización. |
| PostgreSQL 16.16 | Se comprobó un respaldo nuevo con el catálogo de restauración. Arrancó en el volumen existente y la API recuperó el acceso. En un volumen aislado con una copia de producción se comprobó el retorno a 16.15 conservando una escritura de prueba. |

Los controles automáticos devolvieron la pasarela, el actualizador y PostgreSQL a sus imágenes anteriores durante sus primeros intentos. La pasarela estaba configurada en modo local, el cotejo del actualizador incluía un contenedor efímero de pruebas de LeeContigo y la consulta de PostgreSQL tenía un error de comillas. Se corrigieron los controles y pasaron las segundas activaciones. LeeContigo respondió durante los cambios. El espejo R2 y Coturn conservaron sus imágenes.

## Portada en Firebase

Se verificó la versión `725ec76617da3d1d` en un canal de vista previa y se promovió esa versión exacta. El generador de la entrega está en `68554e99ae09817ed5ea2d43fb0a7d9ea61a4928`. En `novvinapp.com` y `www.novvinapp.com` se cotejaron 22 páginas, sus hashes de CSP, 12 imágenes de marca, siete redirecciones privadas, Asset Links, IndexNow y la página 404. El comprobador SEO pasó de 65 a 93 de 100 comprobaciones: los siete casos restantes corresponden al 302 del dominio personalizado sin cabecera `X-Robots-Tag`. El destino en Ubuntu sí envía `noindex`, y se conserva la redirección al origen de la aplicación.

La comprobación pública independiente de Claude pasó 53 de 53 casos tras el despliegue. Android 9.2.13 (206) sigue siendo la candidata firmada. El envío y la instalación desde Google Play requieren el acceso a Play Console y un teléfono físico. [Entrega Android 206](328-seleccion-tras-eliminar-y-entrega-206-2026-12-03.md)

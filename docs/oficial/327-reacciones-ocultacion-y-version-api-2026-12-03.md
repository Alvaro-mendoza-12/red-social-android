# 327 — Reacciones simultáneas, borrado para mí e identidad de la API

Dos personas que reaccionaban al mismo mensaje podían sobrescribir sus reacciones. También podía reaparecer un mensaje si ambas elegían «borrar para mí» al mismo tiempo. La API de Ubuntu ahora serializa los cambios de reacción por mensaje y añade cada participante a la lista de ocultación mediante una única actualización en PostgreSQL. La API comprueba quién puede participar antes de cambiar la reacción. La edición genérica del remitente permite modificar el texto, retirar el mensaje u ocultarlo. Protege el mapa de reacciones y los atributos de origen y adjuntos que la API comprobó durante el envío. [Ramas estables](https://github.com/Alvaro-mendoza-12/red-social-android/commit/17190f9f1d2d10e0c2070daaf443af508402dbb1) · [Evidencia técnica](../quality/evidence/327-reacciones-ocultacion-y-version-api.json)

## Comportamiento en chats, grupos y comunidades

Dos cuentas sintéticas realizaron seis rondas en cada una de las tres conversaciones. En las dieciocho rondas se guardaron las dos reacciones al mismo mensaje y ambos usuarios dejaron de verlo tras elegir «borrar para mí». En los tres tipos de conversación el remitente editó un mensaje propio y lo retiró para ambos. Se comprobó el resultado desde la otra cuenta. Se usaron las interfaces HTTP de la aplicación y PostgreSQL en una red de laboratorio aislada. La prueba de transacciones comprobó que la segunda conexión esperaba el bloqueo y que se conservaron las dos reacciones en otros cuarenta mensajes. También pasaron los 76 casos del almacén de llamadas y los contratos de publicaciones compartidas.

En la API pública se usó un chat privado de diagnóstico. Los dos usuarios vieron ambas reacciones. Tras borrar el mensaje para el primer usuario, el segundo siguió viéndolo. Al borrarlo también para el segundo, ambos conservaron el mensaje original del monitor y dejaron de ver el mensaje de prueba. Se comprobaron además la repetición de un envío sin duplicados y el rechazo de llamada desde una segunda sesión. Las cinco sesiones de diagnóstico se revocaron.

## Identidad de la versión y retorno

La imagen activa es `sha256:46a50d3b20d0c469bd8a7db858f8813cc36df0a04b279805e8d205f34ba95ec9`. La nueva identidad específica de la API aparece en `/ready` con el nombre `novvin-api-327-46a50d3b20d0`, el commit de las correcciones y una huella calculada sobre los 206 archivos de código y manifiestos del servicio. Antes, el endpoint seguía mostrando la fecha del 14 de noviembre tras las actualizaciones de la API. El marcador general de la instalación mantiene su historial. La receta de la imagen, la versión anterior y la configuración de retorno se cotejaron en Ubuntu.

La comprobación de salud de la API terminó en 23,2 s, con 26 capacidades. Las doce instancias restantes conservaron sus identificadores y el monitor de lecturas terminó sin fallos. [Despliegue anterior](326-controles-de-entrada-y-costo-de-cuotas-en-ubuntu-2026-12-02.md)

## Estabilidad a ocho solicitudes por segundo

La prueba sostenida se ejecutó sobre una copia aislada de la imagen 326, antes de activar 327. Se recibieron 7199 respuestas 2xx de 7199 solicitudes enviadas en 900 s, con 7200 turnos previstos. El generador omitió un turno por un retraso de programación. Llegaron a tiempo 1800 de 1800 avisos de chat. El peor p95 HTTP en ventanas de diez segundos fue de 1315 ms. El ensayo alcanzó los quince minutos previstos. Pasaron diez lecturas del feed y cinco de preparación al finalizar. Los ensayos previos a 10/s ya habían identificado retrasos en los avisos. [Mediciones por variante](326-controles-de-entrada-y-costo-de-cuotas-en-ubuntu-2026-12-02.md)

Se repitieron tres escalones sobre la imagen 327 exacta, con diez cuentas, cinco receptores WebSocket y hasta dieciséis operaciones en vuelo. Las cifras de entrega reflejan los avisos observados en tres segundos. Las diez lecturas del feed y las cinco de preparación pasaron después de cada escalón.

| Ritmo | Duración | HTTP 2xx / enviados | Turnos previstos | Avisos a tiempo | Peor p95 HTTP | Fin |
| ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 8/s | 300 s | 2397 / 2397 | 2400 | 600 / 600 | 308 ms | Fin previsto |
| 10/s | 180 s | 1799 / 1799 | 1800 | 449 / 449 | 585 ms | Fin previsto |
| 12/s | 120 s | 1396 / 1396 | 1440 | 351 / 351 | 2604 ms | Fin previsto |

## Recorrido desde la APK firmada

En un emulador con Android 15 se abrió un chat privado desde Novvin 9.2.12 (205). La reacción elegida en el menú del mensaje llegó a la otra cuenta. Tras volver a abrir la aplicación aparecieron ambas reacciones. La opción «Eliminar para mí» ocultó el mensaje de quien la pulsó y la otra cuenta pudo seguir leyéndolo. Después, la barra de Android aún mostraba «1 seleccionados» sobre el historial vacío. Se conservó el ensayo para verificar la siguiente versión y se cerró el emulador. [Entrega Android 205](321-rechazo-en-cuenta-guardada-y-entrega-205-2026-12-02.md)

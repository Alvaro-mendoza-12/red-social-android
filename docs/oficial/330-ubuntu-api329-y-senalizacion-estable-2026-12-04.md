# 330 — API 329 y señalización estable en Ubuntu

La API y la señalización de Novvin se reconstruyeron desde `e99709cb025e86d5cb6730935ead4eeffbd87f6e` el 4 de diciembre de 2026. Los dos despliegues conservaron PostgreSQL, Redis y los demás servicios. Se retiraron las rutas de Ferrenorte, Elara, Capy Battle y el plan experimental 105. Los servicios de prueba quedaron detenidos y se conservaron los volúmenes y respaldos. La portada pública de Novvin y LeeContigo siguieron respondiendo. La unidad de sistema `ferrenorte-sshd.service` quedó pendiente de deshabilitación administrativa.

## API

La API `novvin-api-329-cdd251f328ea` identifica su commit en `/ready` y anuncia 25 capacidades. Se cotejaron 277 archivos de ejecución con Git. Pasaron las pruebas de acceso, revocación, reacciones y ocultación en una copia aislada de PostgreSQL. El primer intento de activación volvió a 328 debido a que el control esperaba también la capacidad retirada de Capy. Se corrigió esa comparación y se verificó la segunda activación.

Los recorridos autenticados en producción comprobaron mensajes idempotentes, reacciones, ocultación individual y el rechazo de una respuesta de llamada desde una sesión distinta de la que ya la había aceptado. Una sesión web revocada recibió cierre WebSocket 4401 y su token anterior obtuvo HTTP 401.

## Señalización

La imagen activa `novvin-signaling:estable-e99709cb` tiene huella `sha256:8474be79ed575042fd5a6735967f9685d7e60bfaf2c9e02a9c0a5a93a0edb86b`. Se cotejaron sus 16 archivos de ejecución. Con Redis aislado pasaron los dos ensayos de bloqueo y liberación de anfitriones LIVE. También arrancó la imagen de retorno sobre el mismo Redis de prueba. El despliegue se hizo con cero llamadas, directos y salas de voz en las comprobaciones previas.

La señalización activa vuelve a cargar el estado LIVE desde Redis y limita las reacciones de voz y llamadas a los campos permitidos. En producción pasaron la apertura de Socket.IO en voz, llamadas y directos, el listado de directos, y los controles de autenticación de TURN y de métricas internas. La prueba confirmó que Compose cambió únicamente la imagen de señalización y que los otros 17 contenedores conservaron su identificador.

## Android

La candidata firmada sigue siendo 9.2.13 (206). La instalación desde Play y la prueba física de comunicaciones con esta combinación de Android y servidor siguen pendientes. [Entrega Android 206](328-seleccion-tras-eliminar-y-entrega-206-2026-12-03.md) · [Último ensayo físico](320-llamadas-fcm-y-recuperacion-del-moto-2026-12-02.md)

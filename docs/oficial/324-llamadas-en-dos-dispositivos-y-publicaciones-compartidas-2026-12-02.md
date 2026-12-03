# 324 — Llamadas contestadas en otro dispositivo y publicaciones compartidas

La API de Ubuntu conserva la llamada cuando una cuenta contesta en un dispositivo y pulsa «Rechazar» en el otro. También anuncia el soporte de tarjetas de publicaciones y permite que el destinatario consulte la vista previa mientras conserva acceso al mensaje y a su origen. [Evidencia de la activación](../quality/evidence/324-llamadas-y-compartir-ubuntu.json)

## Resultado para las personas que usan la aplicación

| Recorrido | Imagen anterior en laboratorio | Resultado con la corrección |
| --- | --- | --- |
| Contestar en un dispositivo y rechazar en el otro | El rechazo devolvía 200 y ambos participantes perdían acceso a la llamada. | En Ubuntu público, la segunda sesión recibió 409. Quien llamó y quien contestó siguieron viendo la llamada activa hasta que su propietario colgó. |
| Rechazar en Android una invitación dirigida a otra cuenta guardada | La 204 dejaba al llamante esperando. | La APK 205 firmada volvió a recibir el aviso con la pantalla apagada y el proceso cerrado en 1,734 s sobre la nueva API. El llamante recibió el rechazo y Android conservó la otra cuenta activa. |
| Compartir una publicación | El cliente recibía 404 al consultar si había tarjetas disponibles. | La ruta autenticada pública anuncia `post`. En laboratorio se guardó la tarjeta con 201, el destinatario recibió la vista previa con 200 y una persona ajena no pudo enviarla al chat. |

Claude comprobó el caso de las dos sesiones sobre la versión anterior y la candidata con el servicio real y PostgreSQL efímero. En Ubuntu aislado pasaron 76 casos de acceso a llamadas y dos pruebas de Compartir, entre ellas el recorrido HTTP de chat, grupo y comunidad. Para ejecutar las aserciones de la rama estable con esa imagen se usaron tres identidades UUID y las columnas y tablas de lectura que consulta el servicio activo. Los controles cubren reintentos, cambios de visibilidad, eliminación y permisos del destinatario. Se retiraron los contenedores del laboratorio.

## Activación y recuperación

La imagen activada fue `sha256:a793757636665ac86b4c9342576df4409d29160bc6103de4c9314870a10030af`. Se compararon todos los archivos de código y los dos manifiestos de dependencias con la base activa. Cambiaron siete archivos y se añadieron dos, incluidos el registro de la sesión que contestó y la notificación a los demás dispositivos. Se conservaron el ajuste de actividad de sesiones y los recorridos que ya funcionaban en el servidor. [Actividad de las sesiones](323-actividad-y-vigencia-de-sesiones-en-ubuntu-2026-12-02.md)

Antes de recrear la API se observaron tres muestras consecutivas sin llamadas, salas ni emisiones, y PostgreSQL sin consultas en espera. Las otras doce instancias de Compose conservaron su identificador. El servidor volvió a declarar 26 capacidades, y pasaron las comprobaciones públicas de la API, tiempo real y Capy, además del control de acceso a TURN. El monitor independiente de lecturas terminó con cero fallos consecutivos.

El contexto de construcción de esta versión queda en el directorio permanente del despliegue en Ubuntu. Se verificaron sus nueve archivos, la configuración de ejecución y todas las capas reconstruidas. La imagen desplegada conserva el identificador exacto del laboratorio. Los archivos históricos del host, que ya diferían de su imagen, conservan sus huellas. La primera activación volvió automáticamente a la imagen anterior porque la sonda esperaba soporte de vídeo, ajeno al contrato versionado de esta entrega. Se comprobó la recuperación antes de repetir la activación con el contrato de publicaciones. La imagen previa y su configuración siguen disponibles para volver atrás.

La prueba de dos dispositivos utilizó dos sesiones autenticadas de la misma cuenta de prueba. La voz por Wi-Fi en el Moto y el corte y retorno de esa red están documentados por separado. El ensayo por datos móviles con Internet y la escucha humana de audio siguen pendientes. [Prueba física](320-llamadas-fcm-y-recuperacion-del-moto-2026-12-02.md) · [Entrega Android 205](321-rechazo-en-cuenta-guardada-y-entrega-205-2026-12-02.md)

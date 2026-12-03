# 326 — Validación de entradas y coste de las cuotas de la API

Ubuntu aplica la validación de los cuerpos y las consultas de la API y el tratamiento de tamaños de adjuntos que ya utilizaban las ramas estables. La validación comprueba caracteres admitidos, profundidad y número de elementos. Los dos puntos de entrada de mensajes acotan el tamaño antes de escribirlo en PostgreSQL. Se activó el control de entradas. Las cinco cuotas adicionales permanecen fuera de la imagen pública. Su coste se midió en la variante C. [Mediciones y comprobaciones](../quality/evidence/326-controles-y-cuotas-ubuntu.json)

## Tráfico ordinario en tres imágenes

Se compararon tres imágenes en Ubuntu con diez cuentas sintéticas y cinco receptores WebSocket. Cada variante usó una base de datos temporal nueva, un máximo de diez conexiones a PostgreSQL y el mismo ritmo de ocho solicitudes por segundo. Los contadores de la última columna suman inserciones y actualizaciones de la tabla de cuotas durante el recorrido. El p95 corresponde a la peor ventana de diez segundos.

| Variante | Duración | Respuestas 2xx / turnos | Avisos en 3 s | Peor p95 HTTP | Escrituras de cuotas |
| --- | ---: | ---: | ---: | ---: | ---: |
| Imagen de partida | 100 s | 800 / 800 | 200 / 200 | 512 ms | 11 |
| Validación de entradas y tamaño de adjuntos | 100 s | 800 / 800 | 200 / 200 | 376 ms | 11 |
| Validación y cinco cuotas por operación | 100 s | 800 / 800 | 200 / 200 | 1032 ms | 218 |

## Entrega de mensajes al aumentar el ritmo

Se repitió el recorrido con un máximo de dieciséis operaciones en vuelo. La variante Redis aplicaba las cinco cuotas adicionales mediante una caché privada con retorno a PostgreSQL. La columna de avisos cuenta las entregas observadas por el receptor dentro de tres segundos. Los turnos previstos incluyen los que el generador dejó de programar cuando alcanzó el umbral de parada. [Configuración del recorrido y medición de la imagen anterior](325-monitor-con-cuenta-privada-y-capacidad-ubuntu-2026-12-02.md)

| Variante | Ritmo previsto | Duración observada | Respuestas 2xx / turnos previstos | Avisos en 3 s | Peor p95 HTTP | Final de la etapa |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| PostgreSQL | 10/s | 10 s | 70 / 1800 | 10 / 17 | 3661 ms | Parada por retrasos |
| PostgreSQL | 12/s | 180 s | 2103 / 2160 | 528 / 528 | 2914 ms | Fin previsto |
| Entradas | 10/s | 120 s | 1195 / 1200 | 298 / 299 | 3113 ms | Fin previsto |
| PostgreSQL, repetición | 10/s | 11 s | 82 / 1200 | 18 / 21 | 3361 ms | Parada por retrasos |
| Redis | 10/s | 47 s | 443 / 1200 | 107 / 112 | 4374 ms | Parada por retrasos |
| Redis | 12/s | 131 s | 1500 / 2160 | 367 / 372 | 3495 ms | Parada por retrasos |

En la imagen de entradas que se desplegó, el peor p95 a 10/s ocurrió durante los primeros diez segundos de carga. En las ventanas restantes el mayor p95 fue de 342 ms. Las dos etapas a 10/s con las nuevas cuotas en PostgreSQL terminaron antes de tiempo y las dos con Redis también. La etapa a 12/s con PostgreSQL llegó al final con 528 de 528 avisos a tiempo y dejó turnos sin despachar. Las seis etapas terminaron con diez lecturas del feed y cinco sondas de preparación correctas. El laboratorio retiró todos los contenedores de esas etapas.

Al desconectar Redis en el laboratorio, se creó un mensaje privado y el contador de retornos a PostgreSQL aumentó de 0 a 1. Tras volver a conectarlo se creó otro mensaje y aumentó el contador de usos de Redis. El retorno funcionó, pero las mediciones de latencia no justificaron activar esos cinco controles adicionales en el servidor público.

## Comprobación de la versión activa

Las variantes B y C cambiaron dos de los 206 archivos de código y manifiestos cotejados. La variante D modificó tres y añadió un cliente Redis. En B y C se repitieron los 76 casos del almacén de llamadas y los contratos de publicaciones compartidas con PostgreSQL. El servicio recibió exactamente la imagen ensayada `sha256:00f564659e41c925b379b7bc2f3dbf00082efff0b3be0205790ff4c234a39a79`. Su comprobación de salud terminó en 19,9 s. Se verificaron las capas y la configuración al reconstruirla en su contexto permanente. La configuración anterior y la imagen de retorno siguen disponibles.

La comprobación pública repitió el mismo mensaje privado de diagnóstico y recibió el mismo identificador. En una llamada de prueba, una cuenta contestó en una sesión y rechazó en otra. La API mantuvo la llamada activa para ambos participantes y aceptó el cierre de su propietario. Las tres sesiones de prueba quedaron revocadas. Las otras doce instancias de Compose conservaron identidad y el monitor de lecturas terminó con cero fallos consecutivos. [Llamadas en dos dispositivos](324-llamadas-en-dos-dispositivos-y-publicaciones-compartidas-2026-12-02.md)

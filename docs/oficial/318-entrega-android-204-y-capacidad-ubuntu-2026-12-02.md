# 318 — Android 9.2.11 (204) y capacidad del servidor público

Android 9.2.11 (204) incorpora la corrección del aviso de tamaño en subidas y el nuevo ritmo de reconexión del tiempo real. La API, el gateway y señalización de Ubuntu quedaron actualizados el 2 de diciembre de 2026. La revisión integral del producto sigue abierta. [Reconexión en el Moto g04](314-reconexion-android-y-redes-del-moto-2026-12-02.md) · [Subidas en Android](317-rechazo-de-tamano-en-subidas-android-2026-12-02.md)

## Entrega para Android

Las dos APK y el AAB contienen el identificador de origen `bf1568dff53be18e3463ca2e88db3e99288bcf04`. Se cotejaron 2.189 archivos de compilación. Se comprobaron el certificado de la línea de entregas, la identidad `conectate.com`, el SDK mínimo 24, el objetivo 36, la alineación de 16 KiB, R8 y los presupuestos de tamaño. Un segundo comprobador verificó los tres paquetes. El recibo contiene los nombres de archivo y sus huellas. [Evidencia de entrega y operación](../quality/evidence/318-entrega-y-capacidad.json)

| Paquete | Bytes | SHA-256 |
| --- | ---: | --- |
| universal | 214.015.015 | `d85590f1ef0bfc20d0420e35414cb3a717616e73cc1983b681742db8019949e4` |
| arm64 | 87.685.162 | `1af61d004dc53256d9a8493ad9594a6a5d6e36b19ce3e34c80bda4bd96fde6c3` |
| aab | 125.458.176 | `f24e4d2eca21b6549b6cf81518ce8dc88406e065e60fdd6a11c1988c16f968cc` |

En el emulador Android API 35, la instalación normal de 204 sobre la 203 firmada conservó el identificador de usuario de la aplicación y la fecha de primera instalación. Tres arranques en frío sin red tardaron 2639, 2396, 2454 ms hasta el primer fotograma. Se observó la interfaz de Novvin y el registro de Android marcó cero cierres y cero ANR. En el mismo emulador, la candidata abrió el perfil temporal en línea y permitió salir del modo invitado. Social también mostró publicaciones públicas.

En el primer intento, Android 16 conservó la identidad y la fecha de instalación y registró los tres primeros fotogramas. Un diálogo del proceso System UI interrumpió la comprobación visual. El recibo conserva ese intento por separado de la repetición completa.

La sonda de Juegos para Android 15 usó los once recursos extraídos de la APK universal firmada. En WebView 124 el cálculo principal en segundo plano falló y el motor de respaldo completó la jugada de ajedrez en el nivel Imposible. La sonda verificó dos jugadas y el regreso del turno al usuario. Al cronometrar el recorrido con la política de origen original, el turno regresó en 1.375 ms mediante el motor de respaldo. El recorrido de invitado en la aplicación firmada también verificó que Juegos solicita una cuenta.

La comprobación física anterior ejecutó el transporte corregido en un Moto g04. Recuperó 12 de 12 suscripciones y accedió por Wi-Fi al origen público. La red celular del teléfono seguía sin validación de Internet en aquel ensayo. El ensayo posterior verificó las llamadas por Wi-Fi, los paquetes de audio en ambos sentidos y la notificación mediante FCM con el proceso cerrado. Sigue pendiente el paso a datos móviles con Internet. [Prueba con el Moto](320-llamadas-fcm-y-recuperacion-del-moto-2026-12-02.md). El último estado de Google Play consultado se conserva en [la entrega 313](313-entrega-android-203-y-operacion-2026-12-01.md).

## Cambios activos en Ubuntu

El gateway limita cuántas verificaciones de identidad llegan simultáneamente a la API. Señalización devuelve 503 si la API de identidad está temporalmente indisponible y mantiene el 401 para credenciales rechazadas. La API respeta el tamaño admitido por cada bucket, reserva un cupo independiente para los fragmentos TUS y devuelve 503 con `Retry-After` en lecturas prescindibles cuando se acumulan esperas en PostgreSQL. Las tres imágenes incluyen las dependencias de transporte corregidas. [Cambios de los servicios](316-estabilidad-carga-y-ataque-propio-local-2026-12-02.md) · [Dependencias verificadas](319-dependencias-de-transporte-y-contratos-android-2026-12-02.md)

La API desplegada previamente compartía 147 archivos de código con la revisión estable comparada, tenía 34 modificados y 17 adicionales, y carecía de cinco presentes en aquella revisión. La nueva imagen partió de la API en servicio y conservó 199 de los 202 archivos de código cotejados. Entre los consumidores conservados están las integraciones de Capy. Se comprobaron los tres digest previos, los selectores de Compose y los doce archivos necesarios para volver al estado anterior.

Las tres imágenes entraron inicialmente con 64 verificaciones simultáneas en el gateway. Las ramas estables adoptaron el valor 128 en `10950cbc`. Tras la comparación específica descrita abajo, Ubuntu pasó a 128 en esa misma imagen.

En las imágenes candidatas pasaron 16 pruebas focalizadas. En el ensayo aislado de mantenimiento se acumularon 14 solicitudes en espera, con el umbral de prueba fijado en diez. El feed devolvió 503 con un segundo de espera, salud siguió respondiendo 200 y los 24 perfiles terminaron correctamente al liberar la base. El feed volvió a 200 y la cola a cero. Los valores en operación conservan la configuración ordinaria del servicio.

Las tres activaciones se hicieron de una en una con cero llamadas, salas de voz y directos previos. Tras cada etapa se comprobaron desde fuera salud, disponibilidad, el tiempo real, la ruta pública de Capy y el control de acceso de TURN. Se conservaron las 26 capacidades y los otros diez contenedores. El monitor de lecturas autenticadas confirmó Social y Mensajes.

## Recuperación comprobada

El nuevo watchdog de Nginx conserva el proceso que sigue atendiendo tráfico cuando la configuración en disco falla su validación. En un contenedor aislado con la misma imagen, el proxy siguió respondiendo HTTP 200 tras ese fallo. Se activó el script en Ubuntu y el temporizador terminó correctamente a las 18:50 de Bogotá. El proceso público de Nginx se mantuvo durante esa operación.

Se verificaron las cinco sumas de integridad del respaldo de la madrugada del 2 de diciembre. PostgreSQL restauró 279 tablas con roles, propietarios y permisos en almacenamiento temporal. La imagen de la API desplegada arrancó sobre esa copia. Una cuenta nueva de prueba se registró, consultó su propio perfil y obtuvo por HTTP un avatar y un adjunto que aparecían en las listas públicas de la aplicación. Las dos respuestas coincidieron byte por byte con los objetos restaurados. El laboratorio carecía de salida de red. La comprobación cubre estos dos objetos y deja abierta la entrega de un adjunto de conversación privada.

## Capacidad medida

Los dos perfiles usaron en el mismo Ubuntu copias de las imágenes respectivas, PostgreSQL nuevo con datos sintéticos, red privada sin puertos publicados y los mismos límites de CPU, memoria y pool que los servicios activos. El laboratorio usó el bus local de tiempo real y el respaldo de cuotas en PostgreSQL. El gateway de chat en producción también usa el bus local. Señalización sí utiliza Redis Streams. La API tiene las cuotas en PostgreSQL. Hubo diez cuentas, cinco receptores WebSocket y un máximo de 16 operaciones simultáneas. Cada mensaje necesitaba tanto confirmación HTTP como recepción por el otro cliente en tres segundos. Cada escalón comenzó con una base nueva. El tráfico de carga se dirigió al laboratorio.

| Solicitudes/s y duración | Imágenes | HTTP despachadas/previstas | Avisos de chat a tiempo/previstos | Turnos sin cupo | Turnos tardíos | Mayor p95 HTTP de una ventana de 10 s, ms |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 8 · 90 s | Anterior | 720/720 | 180/180 | 0 | 0 | 138,33 |
| 8 · 90 s | Nueva | 718/720 | 179/179 | 0 | 2 | 254,02 |
| 12 · 90 s | Anterior | 1.042/1.080 | 261/261 | 38 | 0 | 2808,22 |
| 12 · 90 s | Nueva | 1.073/1.080 | 267/267 | 7 | 0 | 2414,31 |
| 24 · 90 s | Anterior | 1.519/2.160 | 392/398 | 637 | 4 | 3666,09 |
| 24 · 90 s | Nueva | 1.694/2.160 | 412/412 | 461 | 5 | 2557,16 |
| 6 · 15 min | Anterior | 5.399/5.400 | 1.350/1.350 | 0 | 1 | 609,96 |
| 6 · 15 min | Nueva | 5.400/5.400 | 1.350/1.350 | 0 | 0 | 282,82 |

Con las imágenes anteriores, a 24 solicitudes/s llegaron a tiempo 392 de 398 avisos. Con las nuevas llegaron 412 de 412. En ese escalón el generador dejó pasar 461 turnos porque ya tenía 16 operaciones en vuelo. La mezcla incluye lecturas del feed, perfil y notificaciones y escrituras de mensajes. Los resultados describen esta mezcla, su base sintética y el límite del generador. Tras cada escalón se repitieron diez lecturas autenticadas del feed y cinco comprobaciones de disponibilidad en la misma instancia.

### Pasadas con el Redis del gateway habilitado

Se repitieron los escalones con la imagen de Redis usada en Ubuntu, con datos ficticios y la misma cuota de CPU y memoria. En la API activa se observó un pool de 10 y las variables de Redis de cuotas sin configurar. A 12 solicitudes/s, con el pool de 10, el ensayo se detuvo a los 13 s por avisos tardíos. A 24 solicitudes/s, ampliar el pool a 16 disminuyó las solicitudes despachadas y dos avisos llegaron fuera del plazo. Se conservó el pool de 10 en Ubuntu. La tasa de llegada y los avisos recibidos durante cada corrida figuran en la tabla.

| Conexiones en el pool | Solicitudes/s previstas | Segundos observados | HTTP despachadas/previstas | Avisos a tiempo/previstos | Mayor p95 HTTP por ventana, ms |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | 12 | 13 | 118/1.080 | 28/32 | 3439,23 |
| 10 | 24 | 91 | 1.835/2.160 | 468/468 | 2635,69 |
| 16 | 12 | 91 | 1.041/1.080 | 264/264 | 3092,57 |
| 16 | 24 | 91 | 1.583/2.160 | 385/387 | 2966,27 |

Con Redis habilitado en el gateway de laboratorio, a 8 solicitudes/s se despacharon 720/720 y llegaron 180/180 avisos de chat. A 6 solicitudes/s durante 15 minutos se atendieron 5.395/5.400. El generador registró 5 turnos tardíos y cero por el límite de operaciones en vuelo, y llegaron 1.349/1.349 avisos.

### Reconexión de 80 sesiones y configuración activa

En cada repetición diez cuentas de prueba abrieron ocho conexiones cada una. Las conexiones llegaron en cuatro grupos separados por 40 ms y confirmaron su suscripción propia, mientras el laboratorio sostenía lecturas y escrituras normales a seis solicitudes/s. Cada conexión hizo un único intento. Se alternó el límite de identidad en cuatro instancias nuevas con el pool de diez conexiones y el bus local del gateway desplegado. El p95 de suscripción cuenta las sesiones que terminaron correctamente. Los máximos de verificaciones y cola proceden de sondeos y pueden quedar por debajo del pico real.

| Límite | Suscripciones completadas | p95 de suscripción, ms | Máximo observado en curso / en cola | Solicitudes ordinarias despachadas/previstas | Avisos de mensajes a tiempo/previstos |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 64 | 73/80 | 4.845 | 64 / 16 | 127/330 | 26/31 |
| 128 | 80/80 | 389 | 44 / 0 | 330/330 | 83/83 |
| 128 | 80/80 | 357 | 43 / 0 | 330/330 | 83/83 |
| 64 | 80/80 | 511 | 50 / 0 | 330/330 | 83/83 |

En la primera repetición con 64 hubo siete cierres temporales 1013 y en la segunda las 80 suscripciones terminaron. Con 128 se completaron las 160 suscripciones y los 166 avisos de chat de ambas repeticiones. La evidencia incluye además la variante con Redis y los turnos omitidos por el generador. El ensayo comparó hasta 80 conexiones simultáneas y conserva la variación entre repeticiones.

A las 20:53 de Bogotá se cambió únicamente `REALTIME_API_CHECK_CONCURRENCY` a 128 en la configuración efectiva de Ubuntu. Antes del cambio se observaron cero sockets, llamadas, salas de voz y directos. Al terminar, el gateway informó 128 y bus local. Las sondas públicas de API, chat y preparación devolvieron 200 con 26 capacidades. Los otros doce servicios conservaron sus contenedores. La configuración anterior está respaldada y se comprobó que Compose la puede volver a cargar.

En otra corrida, el proceso de la API registró 21.900 muestras de CPU. La inserción de mensajes acumuló el mayor tiempo SQL, 1503,10 ms en 156 operaciones. Con los instrumentos activos, 7 de 151 avisos superaron tres segundos y el ensayo se detuvo a los 57 s. La tabla de capacidad corresponde a las corridas sin instrumentación.

Con trazas por ruta en otro ensayo a 24 solicitudes/s, el p95 de espera acumulada para obtener conexiones PostgreSQL fue de 1.264 ms al enviar un mensaje. La instrumentación suma todas las adquisiciones de cada solicitud, incluidas las concurrentes.

El [ensayo con el Moto](320-llamadas-fcm-y-recuperacion-del-moto-2026-12-02.md) documenta llamadas, FCM y recuperación después del corte de Wi-Fi. Continúan la prueba con una red celular validada, la revisión móvil por módulos y la posterior verificación integral de la web. [Cobertura de revisión](review-coverage.json) · [Recuperación y respaldo](315-recuperacion-watchdog-y-respaldos-2026-12-02.md)

# 316. Estabilidad, carga y ataque propio en un stack local aislado

2 de diciembre de 2026. Trabajo de Claude (Sonnet 5.5, escritorio), coordinado con Codex en
`COORDINACION_IA.md`, por encargo directo del propietario de validar si la aplicación y el
servidor están a nivel de producción: estabilidad, carga, saturación, ruptura y ataque al
propio servidor. Todo lo medido aquí corre sobre un **stack efímero en 127.0.0.1**, nunca
contra el Ubuntu activo; Codex conserva la telemetría de solo lectura de producción.

## Alcance y por qué es más reducido que 219/220/226

Esta máquina de escritorio tenía **~1,1–1,2 GiB libres de 16** al empezar (VS Code con el
lenguaje Java, varios navegadores, dos asistentes de IA y su propio editor corriendo a la
vez), sin margen para repetir el arnés completo de `run-isolated-capacity-suite.mjs`
(PostgreSQL + API + Realtime Gateway + Signaling + hasta 1.500 WebSockets). Un primer intento
real de arrancarlo se abortó a propósito al caer la memoria libre a 599 MiB **antes** de que
empezara ninguna oleada de carga, para no arriesgar el resto del equipo (incluido el trabajo
de Codex). Evidencia del aborto y de la limpieza de procesos huérfanos en
`evidencias/316-arranque-abortado-por-memoria.md` (ver detalle en este documento).

Para seguir midiendo sin ese riesgo se creó `tools/loadtest/run-local-light-capacity-check.mjs`
(archivo nuevo, no toca ninguno de los reservados por Codex): PostgreSQL 17 efímero + **solo la
API** (sin Realtime Gateway ni Signaling), heap de Node acotado, y un corte de seguridad propio
por `os.freemem()` además del ya existente por tasa de error/latencia. Queda pendiente, por lo
tanto, la capacidad real de WebSockets (>1.500), las subidas grandes en paralelo y los ensayos
de caos multi-servicio: ese alcance se deja para cuando haya más memoria disponible o se mueva
a una máquina/servidor con más margen.

## Capacidad y ruptura (API sola, Postgres 17 efímero, 12 cuentas sintéticas)

**VERIFICADO con una salvedad importante de hardware.** Dos corridas independientes, con
`DATABASE_POOL_MAX=10` y `DATABASE_POOL_MAX=20`, dieron el mismo punto de quiebre:

| Concurrencia | RPS | p95 | % error (5xx/red) | Resultado |
|---:|---:|---:|---:|---|
| 5 | ~100–117 | ~110–215 ms | 0,0 % | OK |
| 10 | ~138–162 | ~96–231 ms | 0,0 % | OK |
| 20 | ~165–203 | ~173–208 ms | 0,0 % | OK |
| 40 | ~187–220 | ~320–377 ms | 0,0 % | OK |
| 80 | ~184–202 | ~642–755 ms | 0,0 % | OK |
| 160 | ~160–185 | ~1,54–1,93 s | **28–30 %** | Quiebre: *load shedding* del feed |

El 28–30 % de error a 160 no es una caída: **los 2.400 envíos de mensaje y las 2.400 lecturas
de chat de esa oleada terminaron en 201/200, cero errores**. Todo el error vino de
`/v1/data/feed`, que devolvió `503 SERVICE_OVERLOADED` con `Retry-After: 1` — exactamente el
mecanismo de *load shedding* descrito y verificado en el informe 219/226
(`DB_POOL_LOAD_SHED_WAITING`, piso fijo de 120 esperas en el pool). El umbral no cambió entre
pool de 10 y de 20 conexiones porque el código aplica `Math.max(120, poolMax * 6)`: con
`poolMax=20` ese máximo sigue siendo 120. La API no se cayó ni devolvió errores no controlados
en ningún caso; se limitó a proteger mensajería sacrificando primero el feed, igual que en las
certificaciones previas.

**Salvedad honesta:** el punto exacto de concurrencia donde esto ocurre (aquí, 160) depende de
la velocidad de esta laptop de desarrollo, no del hardware del servidor Ubuntu real; no debe
leerse como "el servidor se rompe a 160 usuarios". Lo que sí es independiente del hardware es
el *comportamiento*: feed se descarta limpio, mensajería no.

Un primer intento con 12 cuentas y solo 5 chats (en vez de los 6 necesarios para 12 cuentas)
dejó 2 cuentas sin chat propio y generó un ~10 % de 4xx constante en todas las oleadas; era un
error del propio arnés de prueba (BOLA funcionando correctamente al rechazar a esas 2 cuentas
en un chat ajeno), no del servidor. Se corrigió sembrando `users.length / 2` chats y la segunda
corrida ya no muestra ningún 4xx espurio.

## Ataque propio (10 sondas, mismo stack local, cuentas sintéticas)

Todas **seguras**, en las dos corridas:

| Sonda | Resultado |
|---|---|
| Fuerza bruta de login (contraseña incorrecta repetida) | Limitada por `429` a los 6 intentos |
| Lectura de un chat ajeno (BOLA/IDOR) | `404`, bloqueada |
| Escritura en un chat ajeno (BOLA/IDOR) | `403`, bloqueada |
| Byte nulo `\u0000` en el contenido | `400`, rechazado antes de tocar PostgreSQL |
| JSON anidado 80 niveles | `400`, rechazado |
| JSON malformado | `400`, sin caída del proceso |
| `Content-Length` declarado muy superior al real (GET) | Respondió `200` normal, sin colgarse |
| Ruta protegida sin token | `401` |
| Token JWT basura | `401`, sin traza ni excepción |
| `/internal/metrics` sin secreto | `401` |

No se intentó (queda para una ronda posterior con más memoria o en un entorno con más
recursos): slowloris real a nivel de conexión TCP, ni fuzzing extendido de las demás ~80
rutas del API.

## Subidas (`/v1/storage/upload`, el mismo stack local)

**Positivo, con un endurecimiento verificado en vivo y corregido localmente (sin publicar).**

- Una subida real válida (PNG mínimo pero con bytes de cabecera auténticos) a `avatars`
  funciona de punta a punta: admisión, `multer`, verificación de firma binaria y escritura,
  `201`.
- Un `Content-Length` declarado de 600 MiB (por encima del techo plano de 512 MiB de esta
  ruta) se rechaza con `413` antes de leer ningún byte del cuerpo, confirmado con una
  petición HTTP cruda (no con `fetch`, que corrige el valor declarado por sí solo y no deja
  probar este camino).
- Una ráfaga de 10 subidas reales concurrentes desde 10 cuentas distintas (por debajo del
  cupo global de 6 *slots* activos, documentado en `storage-upload-admission.js`) terminó en
  `201` las 10; no se demostró el descarte `429` por cupo global con este volumen y tamaño
  de archivo — no es una falla, es que 10 archivos pequeños se liberan demasiado rápido para
  saturar 6 cupos en este hardware; haría falta más concurrencia o archivos más lentos de
  procesar para forzarlo de forma concluyente.
- **Hallazgo verificado:** se subió un archivo con firma PNG válida de 60 MiB al bucket
  `avatars` (tope de negocio documentado: 50 MiB). Se rechazó con `413` — correcto —, pero
  **solo después de recibir los 60 MiB completos y escribirlos a disco temporal**; la
  comprobación de `uploadLimitForBucket(bucket)` vive en la validación posterior a la
  recepción (`storage-routes.js:722`), no en el techo de admisión temprana de esta ruta
  multipart, que usa un valor plano de 512 MiB (`storage-routes.js:1660`) sin conocer aún el
  bucket declarado por el cliente (el campo `bucket` llega dentro del mismo cuerpo
  multipart que `multer` todavía no ha parseado en ese punto). Las rutas TUS y de objeto
  directo sí comprueban el tamaño declarado contra el límite del bucket antes de leer bytes
  (`storage-routes.js:1876`, `2127`, `2170`); esta ruta legada no.
  - **No es un bypass de la cuota de negocio** (el límite de 50 MiB se respeta igual al
    final) sino un **riesgo de amplificación/recursos**: un cliente puede forzar que el
    servidor reciba, admita y escriba a disco temporal hasta ~512 MiB por solicitud antes de
    enterarse de que el bucket solo admitía 50 MiB, para cualquiera de los buckets pequeños
    (`avatars` 50 MiB, `groups`/`communities` 60 MiB, `group-audio` 20 MiB). El límite
    absoluto de bytes activos por cuenta y global de la admisión (2 GiB / 4 GiB) acota el
    peor caso, así que no es crítico.
  - **CORREGIDO** a petición del propietario. Android (`LocalFallbackApiClient.kt`,
    `uploadFileMultipart`) y la web (`fallbackData.ts`, `webOutbox.ts`) envían el campo
    `bucket` antes que `file`, y `multer` 2.5 rellena `req.body` a medida que parsea. El
    almacenamiento en disco de `multer.diskStorage` se sustituyó por
    `createBucketAwareMultipartStorage` en `storage-routes.js`, que al empezar el archivo
    aplica `uploadLimitForBucket` del bucket ya recibido:
    - si el `Content-Length` declarado, descontando 64 KiB de envoltorio multipart, ya
      supera el límite, no se abre ningún archivo temporal;
    - si la longitud es desconocida (transferencia por trozos), deja de escribir al cruzar
      el límite y borra el parcial (tras cerrar el descriptor, para Windows);
    - un archivo enviado antes que su `bucket` conserva el techo plano y el rechazo
      posterior de `validateUpload`, igual que antes; no cambia el contrato de ningún
      cliente.
  - **Lo que no cambia:** `multer` sigue drenando el resto del cuerpo antes de responder,
    a propósito, para que Android y la web reciban un `413` limpio y no un reinicio de
    conexión; el ancho de banda de la subida rechazada se sigue recibiendo y descartando.
    La reserva de admisión también sigue calculándose con el tamaño declarado (techo
    plano), porque se decide antes de leer el cuerpo.
  - **Antes/después, caja negra, mismo arnés:** 120 MiB con firma PNG a `avatars`
    (tope 50 MiB) contra el commit publicado `289e154d` extraído aparte, y contra el árbol
    con el cambio. Pico escrito en `STORAGE_ROOT/.tmp`: **119,81 MiB → 0 MiB**; respuesta
    `413` en ambos casos; 1.121 → 881 ms. La subida válida (`201`), la ráfaga de 10
    (`201`×10) y el rechazo de 600 MiB declarados (`413`) no cambiaron.
  - **Pruebas:** `tests/storage-multipart-bucket-limit.test.js` (nueva, 5 casos con
    `multer` y HTTP reales en 127.0.0.1): 0/5 contra el commit publicado (el motor no
    existía), 5/5 con el cambio. Todas las pruebas de almacenamiento y subida
    (`tests/storage-*.test.js` y afines): 285 casos, 272 aprobados, 0 fallos, 13 omitidos
    por requerir PostgreSQL real. `npm run check`, `test:security` y `test:storage`
    aprobados.
  - **Pendiente:** no desplegado en el Ubuntu activo ni publicado en las ramas estables;
    no se probó con la APK ni con el navegador reales, solo con clientes HTTP que replican
    el orden de campos de ambos.

## Pendientes explícitos de esta ronda

1. Capacidad real de WebSockets (Realtime Gateway/Signaling) por encima de los límites ya
   verificados en 219 (1.500) — no se repitió aquí por memoria.
2. Carga contra el servidor Ubuntu activo: ninguna, por diseño; corresponde a Codex con
   sondas de solo lectura, según lo acordado en `COORDINACION_IA.md`.
3. **No se actualizó `review-coverage.json`** con `tools/audit/update_review_coverage.py`:
   el intérprete de Python de esta máquina está roto (`python.exe` ausente en
   `AppData/Local/Programs/Python/Python313` pese a que el lanzador `py` lo reporta
   instalado); es un problema del entorno de escritorio, no del repositorio, y no se intentó
   repararlo sin indicación del propietario. Los archivos efectivamente examinados en esta
   ronda (`server.js`, `data-routes.js`, `storage-routes.js`, `storage-upload-admission.js`,
   `request-security.js`, `nginx/default.conf`, `docker-compose.yml`, y las suites
   `test:security`/`test:storage`/`test:admin`/`test:message-media`) quedan pendientes de
   declarar como `code-read` hasta que se pueda correr esa herramienta.

## Regresión existente ejecutada (sin servidor real, mocks/fixtures)

`npm run check` (sintaxis de todo `src/`, incluidos los archivos con cambios de Codex en
curso), `npm run test:security`, `npm run test:storage`, `npm run test:admin` y
`npm run test:message-media` (27 casos de reenvío/propiedad de stickers entre chat, grupo,
comunidad y video) pasaron limpios sobre el árbol de trabajo actual, sin tocar ningún archivo.

## Segunda ronda — saturación afinada, recuperación y subidas concurrentes

Pedida por Codex y por el propietario ("¿en qué punto se satura?"). Mismo laboratorio:
API sola + PostgreSQL 17 efímero, `DATABASE_POOL_MAX=20` (valor por defecto de la API),
12 cuentas sintéticas, 15 peticiones por trabajador repartidas entre feed, lectura de chat
y envío de mensaje. Durante cada escalón se sondeó `/health` cada 250 ms y el estado del
proceso hijo para distinguir el descarte diseñado del feed de una caída real.

| Concurrentes | Goodput (2xx/s) | Feed: 503 descartados | Mensajes y chat: fallos | p95 envío | `/health` | Proceso |
|---:|---:|---:|---:|---:|---|---|
| 5 | 133 | 0 | 0 | 0,16 s | 2/2 | vivo |
| 40 | 218 | 0 | 0 | 0,36 s | 10/10 | vivo |
| 80 | **278** | 1 de 400 | 0 | 0,53 s | 16/16 | vivo |
| 96 | 237 | 65 de 480 | 0 | 0,74 s | 21/21 | vivo |
| 112 | 194 | 112 de 560 | 0 | 1,02 s | 28/28 | vivo |
| 128 | 150 | 417 de 640 | 0 | 1,33 s | 35/35 | vivo |
| 144 | 114 | 630 de 720 | 0 | 2,05 s | 43/43 | vivo |
| 160 | 109 | 683 de 800 | 0 | 2,30 s | 47/47 | vivo |

- **Punto de saturación en este equipo:** el rendimiento útil máximo está en ~80
  concurrentes (278 respuestas correctas por segundo). El descarte del feed empieza entre
  80 y 96 y pasa del 25 % del total a 144. Nada de eso es una caída: `/health` contestó
  el 100 % de los sondeos (máx. 306 ms), el proceso no terminó y **los envíos y lecturas
  de mensajes tuvieron cero fallos en todos los escalones**; solo se volvieron más lentos.
- **Recuperación:** al retirar la carga, una pasada de 5 concurrentes *inmediata* ya tuvo
  0 errores y p95 65 ms; a los 5 s, p95 92 ms. No hay degradación residual.
- Los 409 de envío a baja concurrencia (4 de 25 a 5 concurrentes) son
  `MESSAGE_REQUEST_PENDING`: el arnés no acepta los chats que crea y la política de
  solicitudes de mensaje los frena correctamente. No es un defecto.
- El punto exacto depende de esta laptop y no se puede trasladar al Ubuntu; la forma de la
  curva (feed sacrificado, mensajería intacta, recuperación inmediata) sí.

**Subidas legítimas concurrentes** (2 MiB con firma PNG a `avatars`, cuentas distintas,
3 archivos por trabajador):

| En paralelo | 201 | 503 `STORAGE_UPLOAD_GLOBAL_CAPACITY` | 429 | p95 | MB/s |
|---:|---:|---:|---:|---:|---:|
| 3 | 9 | 0 | 0 | 0,19 s | 57 |
| 6 | 18 | 0 | 0 | 0,22 s | 117 |
| 12 | 28 | 8 | 0 | 0,25 s | 115 |
| 24 | 38 | 19 | 15 | 0,39 s | 89 |

El 503 es el cupo global de 6 subidas activas, diseñado y con respuesta JSON limpia (la
bandeja web lo trata como "temporalmente no disponible" y reintenta). Los 429 son el
limitador de subidas, que es **por IP** y en el laboratorio comparten todas las cuentas
(127.0.0.1). El proceso no cayó.

**Cuerpo exacto del 413 con el arreglo de esta ronda:**
`{"error":"UPLOAD_TOO_LARGE","requestId":"…"}`, `application/json; charset=utf-8`.
Entregado a Codex (recuperación) para alinear el mensaje Android en su informe 317.

### Hallazgo reproducido — los trozos TUS cuentan como subidas nuevas (Android)

El limitador `storage:upload` de `server.js` (`key: authIpKey`, 120 cada 10 minutos) está
montado sobre `/storage/v1/upload/resumable` e incluye `PATCH`, así que **cada trozo de
una subida reanudable cuenta como una subida nueva**. Android envía trozos de 6 MiB
(`RESUMABLE_UPLOAD_CHUNK_BYTES`); la web no usa TUS.

- **Reproducción:** con el límite al mínimo configurable (10), una sola subida TUS
  legítima de una sola cuenta, 12 trozos, se cortó en el trozo 10 con
  `429 STORAGE_UPLOAD_RATE_LIMITED` (creación + 9 trozos = 10). Con 120, el mismo archivo
  completa.
- **Impacto en producción:** un video de 500 MB (máximo de `chat-media`) son 1 + 84 = 85
  de las 120 peticiones por IP cada 10 minutos. Un segundo video desde la misma IP dentro
  de esa ventana —la misma persona, otra en la misma wifi o detrás del mismo NAT del
  operador— se corta a mitad.
- **Propuesta, no aplicada:** `server.js` está reservado por Codex con cambios propios
  sin publicar. Se propuso en `COORDINACION_IA.md` quitar `PATCH` de ese limitador y dar a
  los trozos un limitador propio por IP (`storage:upload-chunk`, 1.200 cada 10 min por
  defecto, configurable con `STORAGE_UPLOAD_CHUNK_RATE_LIMIT_PER_10_MINUTES`, mismo código
  de error para no tocar Android).
- **Validación de la propuesta** en una copia aparte de `289e154d` con el arreglo de
  subidas y ese bloque: la subida de 12 trozos con límite de creación 10 **completa**; las
  creaciones siguen limitadas (18 de 18 en 429 tras agotar las 10); con un tope de trozos
  de 100, una subida de 105 trozos recibe 429 en el trozo 101, así que los trozos siguen
  acotados.
- Pendiente de la decisión de Codex sobre su archivo, y de una prueba automatizada en el
  repositorio cuando se aplique.

### Cobertura

El Python indicado por Codex (`uv`, CPython 3.12.14) funciona. No se ejecutó todavía el
generador: `review-coverage.json` está en el índice con cambios de Codex y el modo de
árbol de trabajo lo reescribiría entero. Se ejecutará con `--from-index` sobre el índice
temporal de la publicación, marcando como leídos completos solo `nginx/default.conf`, la
prueba nueva y el arnés nuevo, y como `partial` `storage-routes.js`,
`storage-upload-admission.js`, `request-security.js`, `server.js`, `docker-compose.yml` y
los dos arneses de carga existentes. Ninguno se leyó entero.

## Tercera ronda — gateway en tiempo real (WebSockets)

Nuevo arnés `tools/loadtest/run-realtime-gateway-capacity.mjs`: gateway real
(`realtime-gateway/src/server.js`) en 127.0.0.1 y, en un **proceso aparte**, un sustituto
mínimo de `GET /v1/auth/me` y `HEAD /v1/data/messages/chats/:id` que cuenta cada llamada
por segundo. Así se mide exactamente la carga que el gateway envía a la API. JWT
sintéticos con secreto por corrida, corte por memoria libre, nada contra producción. En
el laboratorio todas las conexiones salen de 127.0.0.1, por lo que se sube el límite por
IP (en producción 200 por IP cliente).

### Llegada escalonada, difusión y revalidación (3.000 sockets × 2 canales de chat)

- **3.000/3.000** conectados en oleadas de 100 (~26 s, p95 por cliente ~1 s).
- **Difusión:** 10.000/10.000 entregas, p95 de entrega 136–157 ms; publicación por lotes
  p95 ~180–230 ms. RSS del gateway ~185–190 MiB.
- **Carga permanente sobre la API:** cada socket revalida cada 60 s su identidad y cada
  canal de chat suscrito. Con 3.000 sockets y 2 chats son **9.000 consultas por minuto**
  (~150 por segundo de media) solo para mantener las conexiones, proporcional a usuarios
  conectados × canales.

### Tormenta de reconexión — hallazgo reproducido y corregido (publicado en `3325e68a`)

Todas las conexiones caen y vuelven a la vez (como tras reiniciar el gateway o un corte
de red).

- **Antes (gateway publicado):** solo **391–488 de 3.000** conectan; **2.110–2.609**
  reciben `1013 IDENTITY_CHECK_UNAVAILABLE`, aunque el sustituto de la API es trivial y
  llegó a ~1.150 respuestas/s. Causa: cada conexión lanza su consulta de identidad **sin
  límite de concurrencia**, con un plazo fijo de 5 s que corre mientras espera; con miles a
  la vez casi todas vencen, y cada `1013` provoca un reintento del cliente que repite la
  tormenta. Contra la API real, más lenta que el sustituto, sería peor.
- **Además:** después de la tormenta las revalidaciones quedan **sincronizadas** y llegan
  a la API en ráfagas (848/s).
- **Corrección** en `realtime-gateway/src/server.js`:
  - consultas a la API (identidad y permisos de canal) con turno acotado
    (`REALTIME_API_CHECK_CONCURRENCY`, 64 por defecto) y cola con espera máxima
    (`REALTIME_API_CHECK_QUEUE_MS`, 15 s); el plazo de 5 s cuenta desde el turno; si la cola
    vence, el resultado es el mismo de hoy (`1013`, temporal);
  - se omite la consulta de identidad de un cliente que ya cerró mientras esperaba;
  - la revalidación periódica se reparte entre 48 y 60 s, **solo hacia abajo**: nunca se
    revalida más tarde que hoy, así que `_validatedUntil` y la revocación no se relajan;
  - métricas nuevas: consultas en vuelo, en cola y esperas vencidas.
- **Prueba nueva** `realtime-gateway/tests/api-check-admission.test.js`, añadida a
  `npm test`: con una API que atiende de una en una (40 ms), 160 conexiones simultáneas.
  **Gateway publicado: 102 conectan y 58 reciben `1013`. Con el cambio: 160/160, sin
  superar nunca 4 consultas abiertas.** Un segundo caso comprueba que una espera vencida
  sigue siendo un `1013` temporal. `npm test` del gateway: 4/4; bus de Redis 1/1.
- **Caja negra, 3.000 sockets, mismas condiciones (cliente espera 20 s):** conectados
  **391 → 1.463**; cierres `1013` por identidad **2.609 → 0**; pico de revalidación tras la
  tormenta **848/s → 419/s**, repartido en el doble de segundos; revalidación previa
  pico 523/s → 370/s.
- **Pendiente:** con 64 consultas simultáneas este equipo procesa ~370 consultas/s, y una
  tormenta de 3.000 clientes son ~9.000 consultas (identidad + 2 canales), más que los 15 s
  de cola; en una corrida con el cliente esperando 60 s hubo 2.658 esperas vencidas que,
  en las suscripciones, siguen cerrando el socket con `1013 CHANNEL_CHECK_UNAVAILABLE`.
  Esa corrida además quedó contaminada por agotamiento de puertos efímeros de Windows
  (~20.000 en `TIME_WAIT` frente a 16.384 disponibles; 122 `EADDRINUSE` en el cliente).
  Falta medir 128 y 256 consultas simultáneas con los puertos drenados, para fijar el valor
  por defecto con datos y no a ojo, y decidir con Astra si una suscripción que no obtiene
  turno debe cerrar el socket o responder un error reintentable (afecta al cliente
  Android).
- **Ventana de autorización vencida (revisión de Codex recuperación, adoptada):** un
  primer ajuste amplió `_validatedUntil` con la espera de cola; se descartó porque la
  difusión también usa esa ventana y habría prolongado la entrega con una autorización
  vencida. Queda la ventana original (última validación + 70 s) y, al vencer: si el JWT
  sigue vigente, cierre `1013 REVALIDATION_UNAVAILABLE` (temporal: Android reintenta con
  la misma credencial); si caducó, `4401 SESSION_EXPIRED` como siempre. **Defecto previo
  corregido de paso:** con el gateway publicado, una revalidación tardía producía `4401`
  (Android deja de reconectar hasta renovar el token) y la difusión omitía eventos **en
  silencio** con el socket abierto; ahora el socket se cierra con `1013` y el cliente
  reconecta y resincroniza. Prueba nueva `tests/stale-authorization.test.js`: gateway
  publicado 1/3 (`4401` y evento perdido sin cierre), con el cambio 3/3. `npm test` del
  gateway: 7/7; bus de Redis 1/1.

### Limitador de trozos TUS — publicado en `3325e68a`

El bloque propuesto se aplicó a `server.js` de la API (solo ese bloque; ningún otro cambio
pendiente del archivo entró en el commit) con la prueba
`api/tests/storage-upload-rate-limit-scope.test.js`: 0/2 con el `server.js` anterior,
2/2 con el bloque. Batería completa de la API sobre el árbol íntegro extraído del
candidato: 1.258 pruebas, 0 fallos, 71 omitidas por requerir PostgreSQL. Android (según la
verificación de Codex recuperación): ante el 429 de TUS detiene el intento y conserva la
sesión; en Videos reanuda desde el último offset, en adjuntos de chat el reintento
explícito empieza de cero, lo que hacía más dañino el corte.

## Cuarta ronda — servidor de señalización (llamadas, salas de voz, LIVE)

**Hallazgo reproducido.** `signaling-server/index.js` valida cada conexión Socket.IO y
cada ruta HTTP autenticada (`/turn-credentials`) contra `/v1/auth/me` sin límite global de
concurrencia (solo 90 por minuto y por IP) y con plazo de 5 s. Además, en
`resolveUbuntuUser`, **un timeout, un error de red o un 5xx de la API se informaba como
`Invalid or expired bearer token`**, y las rutas HTTP respondían 401.

- Prueba nueva `signaling-server/tests/identity-admission.test.js` (servidor real como
  proceso hijo, API que atiende de una en una): con 80 peticiones simultáneas a
  `/turn-credentials` y 80 ms por consulta, **el código publicado devolvió 401 "token
  inválido" a 28 de 80 usuarios legítimos**; con una API que no responde a tiempo nunca
  informaba "no disponible". Con el cambio: 80/80 correctas sin superar 4 consultas
  abiertas, los fallos transitorios dan `503 IDENTITY_CHECK_UNAVAILABLE` y un token que la
  API rechaza sigue siendo 401.
- **Efecto en clientes:** Android (Call, Voice, LIVE) no cierra sesión ante
  `connect_error`, pero reintenta por polling (otra consulta de identidad) y redescubre el
  endpoint, multiplicando la carga cuando la API ya está saturada; ante un fallo de
  `/turn-credentials` usa STUN y reintenta a los 30 s, igual con 401 que con 503. La web
  mostraba en crudo el texto en inglés "Invalid or expired bearer token"; con el código
  nuevo muestra su mensaje en español de reconexión.
- **Corrección:** turnos acotados para la consulta de identidad
  (`SIGNALING_API_CHECK_CONCURRENCY` 64, `SIGNALING_API_CHECK_QUEUE_MS` 15 s; el plazo de 5 s
  cuenta desde el turno) y clasificación correcta: solo una respuesta 4xx de la API
  rechaza el token; un timeout, un error de red, 408, 429 o 5xx es `503`.
- `npm test` de `signaling-server`: 63/63 (2 omitidas por Redis real).
- **Pendiente para la fase web:** un token realmente inválido sigue llegando a la web como
  texto en inglés por `connect_error`; conviene un código estable y su traducción.

## Estado de publicación y despliegue (2 de diciembre de 2026)

| Cambio | Commit en `main` y `feature/live-gifts` | Ubuntu activo |
|---|---|---|
| Límite por bucket en `/v1/storage/upload` | `ca63d7a3` | Activo (imagen API desplegada por Astra) |
| Gateway: admisión acotada y ventana vencida | `3325e68a` | Activo (imagen gateway) |
| API: limitador propio de trozos TUS | `3325e68a` | Activo (imagen API) |
| Señalización: identidad acotada y fallos transitorios como 503 | `2f3ee416` | Activo (imagen señalización) |

- **CI:** con las dependencias de transporte corregidas por Astra (`187d3b4b`, `ws` 8.23.1;
  antes `ws` 8.0.0–8.22.2 con la vulnerabilidad alta GHSA-37g9-w4hg-h9qr), los trabajos
  `api`, `realtime`, `signaling`, `chatbot`, `web`, `backend-contracts`,
  `client-and-realtime-contracts` y `quality-gate` pasaron. El único estado en rojo es
  Vercel ("cuenta bloqueada"), ajeno al código. Los fallos que mostraban `3325e68a` y su
  base `cec6926d` venían de `npm audit`, no de las pruebas.
- **Despliegue:** escalonado por Astra con reversión preparada, tras medir 0 llamadas,
  0 salas y 0 directos activos antes de cada cambio; 26 capacidades y canario autenticado
  correcto después de cada etapa.
- **Verificación pública independiente** (Claude, solo lecturas de baja tasa contra el
  origen público): API `/health` y `/ready` 200 con 26 capacidades; gateway `/health`
  200 y un handshake WebSocket con token inválido sintético cerrado con
  `4401 UNAUTHORIZED` en 56 ms; señalización `/turn-credentials` sin token
  `401 Missing bearer token`, con token inválido `401 Invalid or expired bearer token`
  (la API respondió, se conserva el rechazo real) y handshake Socket.IO 200. Que las
  imágenes activas contienen el código nuevo lo comprueba Astra desde el host (métricas
  internas del gateway y búsqueda de las funciones nuevas en las imágenes).
- **Pendiente de esta línea:** fijar con datos el valor por defecto de
  `REALTIME_API_CHECK_CONCURRENCY` (64, 128 o 256) en el laboratorio Windows cuando quede
  libre, y con Astra la respuesta del gateway a una suscripción sin turno (hoy cierra el
  socket con `1013`).

## Quinta ronda — valor por defecto de `REALTIME_API_CHECK_CONCURRENCY`

**Tormenta de 3.000 sockets contra el sustituto de identidad** (cliente que espera 20 s,
puertos drenados, laboratorio Windows):

| En vuelo | Conectados | Tiempo | Esperas de cola vencidas | Pico hacia la API |
|---:|---:|---:|---:|---:|
| 64 | 2.000 / 3.000 (1.000 agotaron su espera) | — | 0 | 722/s |
| 128 | 3.000 / 3.000 | 16,1 s | 0 | 1.478/s |
| 256 | 3.000 / 3.000 | 17,6 s | 0 | 1.498/s |

Como bien observó Codex (recuperación), un sustituto no valida la API ni PostgreSQL. Por
eso se contrastó con la **API real + PostgreSQL 17 efímero** (pool 20, valor por defecto),
con 6.000 consultas `/v1/auth/me` por escalón y 5 trabajadores enviando mensajes a la vez
(nueva fase `NOVVIN_AUTHME_STEPS` de `run-local-light-capacity-check.mjs`):

| En vuelo | Identidad/s | p95 identidad | p95 / p99 mensajería durante la tormenta |
|---:|---:|---:|---:|
| 0 (base) | — | — | 78 / 96 ms |
| 64 | 448 | 205 ms | 442 / 874 ms |
| **128** | **570** | 279 ms | **582 / 591 ms** |
| 256 | 620 | 510 ms | 1.134 / 1.149 ms |

Sin errores en ningún escalón (6.000/6.000 respuestas 200, todos los mensajes 201) y sin
caída del proceso. **128** procesa un 27 % más de identidad que 64 con la mensajería por
debajo de 0,6 s y mejor p99; **256** apenas gana capacidad y duplica la latencia de la
mensajería. El valor por defecto del gateway pasa a **128**. Son medidas en una laptop, no
en el Ubuntu: la imagen activa sigue con 64 y Astra decide la activación en producción
tras su contraste con las imágenes reales; para conservar 64 basta
`REALTIME_API_CHECK_CONCURRENCY=64` en el entorno del gateway.

## Sexta ronda — divergencia entre la API activa y el código estable (2 de diciembre, noche)

Al medir capacidad en Ubuntu, Astra observó que la API activa escribía la fila de sesión
en cada petición. Codex (recuperación) inventarió en solo lectura los tres contenedores
activos contra `cb3bcd6a` (evidencia en
`D:/Novvin-Entregas/evidencias/2026-12-02-candidata-205/verificacion-independiente/comparacion-ubuntu`).
La API activa se construyó superponiendo archivos sobre una imagen anterior: 33 archivos
con contenido distinto, 17 solo en producción y 6 solo en estable. Gateway y señalización
contienen los arreglos de esta serie (`withApiCheckTurn`, `closeStaleAuthorization`,
`withIdentityCheckTurn`); la API también contiene el límite multipart y el limitador TUS.

**Faltantes en la API activa, ya resueltos en Git estable** (revisión de Claude sobre el
diff):

| Faltante | Impacto |
|---|---|
| Limitadores `data:message-write`, `data:call-initiate`, `data:report-submit`, `data:social-write`, `public:content-preview` | Una cuenta puede enviar mensajes, iniciar llamadas, denunciar y publicar sin tope |
| `inspectInputSafety` y saneo de `mediaSize` | Un `\u0000` o `mediaSize: "NaN"` produce 500 en vez de 400 |
| Login con `401 INVALID_CREDENTIALS` y bcrypt ficticio | El login activo distingue "no existe cuenta" (404): enumeración de correos |
| `publishWebSessionsRevoked` al cambiar o restablecer la contraseña | Los WebSocket abiertos siguen hasta la revalidación del gateway |
| Validación de sesión sin bloqueo | **Corregido y desplegado por Astra (323)**: 1.241 → 21 escrituras por ~1.188 peticiones |
| Propiedad de la llamada por sesión (`answer_session_id`, `CALL_ANSWERED_ELSEWHERE`, avisos a otras sesiones) | **Reproducido:** contestar en un dispositivo y rechazar en el otro **corta la llamada ya contestada** para todos |
| `message-shared-content.js` | Las APK detectan su ausencia (`capabilities` 404) y comparten **como enlace de texto**: función degradada, no rota |
| Textos de error con codificación dañada | "contraseÃ±a" visible para usuarios |

Además, la API activa sirve los módulos experimentales `purpose-*` y `chat-agreements-*`
con `NOVVIN_EXPERIMENTAL_PURPOSES=true` y `NOVVIN_EXPERIMENTAL_AGREEMENTS=true`; según
`AGENTS.md`, el plan 105 requiere instrucción expresa del propietario para salir de su
rama. Se preguntó al propietario.

**Pruebas de laboratorio con el código exacto** (API activa reconstruida, 202 archivos
idénticos a los de recuperación, contra una candidata con Compartir), con las nuevas fases
`NOVVIN_SHARE_PROBE` y `NOVVIN_CALL_DECLINE_PROBE` del arnés ligero:

| Caso | Activa | Candidata Compartir |
|---|---|---|
| capacidades de Compartir | 404 exacto → Android cae a enlace | 200, versión 1 |
| compartir tipado / vista previa / ajeno | 400 / 404 / 400 | **201 / 200 / 403** |
| rechazo `leave(decline)` + `call_cancel` | llamada termina para quien llama | igual |
| `call_cancel` sin `leave` (defecto 204) | 404 y **quien llama sigue sonando** | igual |
| contestar en otra sesión y rechazar aquí | **200 y la llamada termina para todos** | igual (la candidata no toca llamadas) |

**Correcciones de Claude durante la ronda:** primero afirmó que Compartir "fallaba" en
producción; leyendo el negociador de Android resultó degradada (enlace de texto). También
dio por bueno el caso de "contestada en otra sesión" cuando no se había ejecutado (el
`prepare` chocó con `CALL_ACCOUNT_BUSY` por una llamada previa todavía activa); al
repetirlo apareció el corte de llamada.

**Recomendación:** construir la API desde un commit identificable, llevando antes a Git lo
que solo existe en producción. Mientras tanto, la siguiente candidata prioriza la
propiedad de la llamada (preparada por recuperación, validada por Claude) y las tarjetas
de Compartir.

### Correcciones activadas en producción esta noche (Astra, verificadas)

- **Validación de sesión sin bloqueo** (informe 323): 1.241 → 21 escrituras de actividad por ~1.188 solicitudes.
- **Candidata combinada `a7937576`** (propiedad de la llamada por sesión + tarjetas de Compartir), preparada por Codex (recuperación) y validada en caja negra por Claude: rechazar en un segundo dispositivo responde `409 CALL_ANSWERED_ELSEWHERE` y la llamada sigue `active` para quien llama y para el dispositivo que contestó; Compartir: capacidades 200, tipado 201, vista previa 200, ajeno 403. Un primer intento se revirtió solo, porque la verificación externa esperaba también `video` (tomado de un archivo local de otro trabajo); la sonda pública de Claude lo detectó por la ruta nueva en `404`. En el segundo intento, las rutas nuevas responden `401 AUTH_REQUIRED` sin token, y Astra comprobó con dos sesiones sintéticas el `409` y el `active` en producción. La APK 205 firmada repitió el rechazo real contra esta imagen.

## Séptima ronda — `inspectInputSafety` aprobaba lo que no llegaba a examinar

Señalado por Codex (recuperación) en revisión estática y **reproducido por Claude en el
código estable**: al agotarse el presupuesto de 5.000 nodos, `inspectInputSafety`
devolvía `null` (aprobado) sin examinar el resto. Un `\u0000` en `content` después de
un arreglo de 5.001 elementos llegaba a PostgreSQL y la API respondía **500** (nueva
sonda `fuzz_null_byte_after_inspection_budget` del arnés ligero).

- **Corrección** en `api/src/server.js`: presupuesto `INPUT_SAFETY_NODE_BUDGET` =
  1.000.000 nodos (un cuerpo JSON de 1 MB tiene como mucho ~500.000; ninguna ruta recibe
  de los clientes arreglos de ese orden, y la compatibilidad PostgREST admite filas en
  bloque, por eso no se rechaza a partir de 5.000) y, al agotarlo, respuesta
  `400 PAYLOAD_TOO_COMPLEX` en vez de aprobar sin examinar.
- **Prueba nueva** `api/tests/input-safety-budget.test.js` (extrae la función real del
  código fuente y la ejecuta aislada): 2/5 con el `server.js` publicado (fallan el nulo
  tras 5.001 elementos, el nulo en una clave tras 6.000 claves y el presupuesto agotado),
  5/5 con la corrección; un cuerpo legítimo de 500.000 nodos se acepta en ~250 ms.
- **Caja negra:** la sonda pasa de 500 a 400; batería completa de la API: 1.265 pruebas,
  0 fallos, 71 omitidas por PostgreSQL.
- **Producción:** la API activa todavía no tiene `inspectInputSafety`; la candidata de
  entradas y limitadores debe portar esta versión corregida, no la anterior.

### Candidata de entradas y cuotas (preparada por recuperación, validada por Claude)

Sobre la imagen activa `a7937576`: inspector de `d1d1731e`, saneo de `mediaSize` y los
cinco limitadores con el almacén PostgreSQL que ya usa la imagen. Con los cupos de
producción, cada limitador corta exactamente en su cupo: mensajes 121
(`MESSAGE_RATE_LIMITED`), inicio de llamadas 31, publicaciones 121, denuncias 21 y vistas
previas públicas 61 por IP; otra cuenta sigue escribiendo. En la imagen activa, 130
mensajes y 125 publicaciones seguidas de una sola cuenta se aceptan sin límite, y
`mediaSize: "NaN"` devuelve 500. Coste medido con pool 10: la validación de entradas no
tiene coste apreciable; las cuotas restan ~3 % de capacidad y suman entre +2 % y +18 % de
p95 según el escalón, sin errores. Marcador público sin token para confirmar la
activación: `GET /health?x=%00` responde 200 en la imagen activa y
`400 INVALID_NULL_BYTE` en la candidata. Nuevas fases del arnés ligero:
`NOVVIN_RATE_LIMIT_PROBE`, `NOVVIN_DEFAULT_WRITE_LIMITS` y las sondas
`fuzz_media_size_nan` y `public_query_null_byte_marker`.

### Reacciones a mensajes: pérdida por concurrencia y mapa reescribible

Dos defectos en las reacciones de chats, grupos y comunidades:

1. **Pérdida por concurrencia.** Las RPC `secure_toggle_message_reaction`,
   `secure_toggle_group_message_reaction` y `secure_toggle_community_message_reaction`
   (`postgrest-compat-routes.js`) y la ruta de Android
   `POST /v1/data/messages/chats/:chatId/messages/:messageId/reactions` (`data-routes.js`)
   leían el mapa JSON del mensaje, lo modificaban en memoria y lo reescribían completo sin
   ningún bloqueo. Si dos personas reaccionaban a la vez, la segunda escritura borraba la
   primera reacción.
2. **Mapa reescribible por cualquier miembro.** El `PATCH` genérico de `messages`,
   `group_messages` y `community_messages` aceptaba el campo `reactions` completo de
   cualquier participante, y cualquier campo del remitente. Así se podía atribuir una
   reacción a otra persona o borrar las ajenas. La lectura REST que usa la web mostraba la
   reacción falsificada.

**Corrección.** Las comprobaciones de acceso no cambian. Después, una transacción toma
`pg_advisory_xact_lock('message-reaction:<id>')`, con la misma clave en las cuatro
entradas, vuelve a leer el mapa y escribe el cambio. El `UPDATE` excluye los mensajes
borrados para todos. El `PATCH` genérico rechaza `reactions` en las tres tablas: las
reacciones solo cambian mediante las RPC o la ruta del chat. Android solo usa ese `PATCH`
cuando la RPC no existe, y este servidor sí la tiene.

**Evidencia.**

- `message-reaction-concurrency.postgres.test.js` (opcional, con base desechable
  `novvin_reaction_concurrency_test`):
  - Con el código anterior, 40 de 40 mensajes pierden una de dos reacciones simultáneas.
  - Con la corrección no se pierde ninguna. Además, la segunda sesión espera en
    `pg_locks` y la ruta Android espera al bloqueo de la RPC.
- `message-reaction-patch-policy.test.js`: el `PATCH` de `reactions` se rechaza también
  para el remitente.
- Sonda `NOVVIN_REACTION_RACE_PROBE` contra la API real y PostgreSQL efímero: 30 mensajes;
  en cada uno, una reacción por la ruta Android y otra por la RPC de la web, a la vez.

  | Código | Reacciones perdidas | `PATCH` falsificado | Reacción falsa en la lectura REST |
  | --- | --- | --- | --- |
  | Anterior | 4/30 y 22/30 (dos ejecuciones) | 200 | Visible |
  | Corregido | 0/30 | 403 | No |

**Ocultar para mí: pérdida por concurrencia.** Las rutas
`POST /v1/data/messages/chats/:chatId/messages/:messageId/delete` y la de grupos y
comunidades (`forEveryone: false`) reconstruían `deleted_by` en memoria y lo reescribían.
Si dos miembros ocultaban a la vez el mismo mensaje, a uno de ellos le reaparecía. Ahora el
`UPDATE` une la lista guardada con la nueva en SQL, con la misma regla que ya usaba
`message-deletion-policy.js`.

Sonda contra la API real: 20 mensajes ocultados a la vez por los dos miembros. Con el código
anterior reaparecieron los 20 (15 a un miembro y 5 al otro); con la corrección, 0. En esa misma
ejecución, el código anterior perdió además 30 de 30 reacciones simultáneas.

### PATCH del remitente: columnas fijadas al enviar

El `PATCH` genérico de `messages`, `group_messages` y `community_messages` autorizaba
cualquier columna si quien lo pedía era el remitente. Con la API real, un remitente podía
convertir su mensaje en una imagen con `media_url` externa o reescribir `created_at`
(200, visible en la lectura REST de la web). Así se saltaba lo que el envío exige al
adjunto: que sea un objeto propio y esté limpio según el antivirus. El autor y el chat ya
estaban protegidos (403).

El remitente puede ahora solo editar el texto (`content`, `is_edited`), retirar el mensaje
para todos (incluida la forma de la web: `content: ''`, `media_url: null`) u ocultarlo
para sí mismo. El `DELETE` no cambia. Comprobado con las cargas reales de Android y de la
web.

Sonda `NOVVIN_SENDER_PATCH_PROBE` (API real):

| Cambio solicitado | Código anterior | Corregido |
| --- | --- | --- |
| Editar el texto | 200 | 200 |
| `sender_id` | 403 | 403 |
| `chat_id` | 403 | 403 |
| `created_at` | 200 | 403 |
| `content_type` y `media_url` | 200 | 403 |

### PATCH genérico de autor en publicaciones (defensa en profundidad)

Sonda `NOVVIN_AUTHORED_PATCH_PROBE` contra la API real, en `17190f9f`. Con
`PATCH /rest/v1/posts?id=eq.<propia>`, el autor puede cambiar `user_name` y
`user_profile_image`, `media_url` y `media_type`, y `created_at` (200). La lectura REST
muestra esos valores, pero el detalle `/v1/data/feed/posts/:id` no los muestra, y tampoco
la edición de `content` hecha por esa vía. En modo Ubuntu, Android y la web publican,
editan y leen publicaciones por `/v1/data`, así que hoy no lo ve ningún cliente actual. Sí
afectaría a cualquier lector REST, igual que ya se corrigió en los mensajes. Las tablas con
la misma regla (`AUTHORED_TABLE_FIELDS`: `posts`, `videos`, `moments`, `live_streams`,
`post_comments`, `video_comments`, `challenge_submissions` y otras) requieren una lista
explícita de columnas editables antes de cerrarlo.

**Corrección.** Inventario de los PATCH REST que los clientes envían sobre filas propias:

- Android heredado: `content` y `visibility` en publicaciones; `content` en comentarios;
  `title`, `description`, `is_public` y `allow_clip_sharing` en vídeos.
- Web: `title` y `description` en vídeos; `is_muted` en salas de voz.

Ninguno envía nombre, avatar, adjuntos, fechas ni contadores. En las tablas de
`AUTHORED_TABLE_FIELDS`, el PATCH rechaza ahora esas columnas reservadas al servidor
(`AUTHORED_SERVER_FIELDS`, también en camelCase); esas ediciones y el `DELETE` siguen
permitidos. Sonda real: editar `content` responde 200; nombre del autor, adjunto y fecha,
403. Las sondas de reacciones, del PATCH del remitente y de Compartir no cambian.

### Login y revocación todavía antiguos en producción (superposición preparada)

El 3 de diciembre, una única petición pública con un correo `@example.invalid` inexistente a
`POST /v1/auth/login` devolvió en producción `404 ACCOUNT_NOT_FOUND` («No existe una cuenta
con ese correo», con el texto dañado «RegÃ­strate»). La versión 327 solo sustituyó los archivos
de mensajes; el `server.js` activo (sha256 `d8a95dd1…`, el de la etapa 326 B) conserva el
bloque anterior. Git estable ya lo resolvía.

Con esa copia exacta se preparó una superposición mínima en
`D:/Novvin-Entregas/evidencias/2026-12-03-login-enumeracion` (scripts reproducibles,
diferencia y recibo). Cambia tres cosas:

- El login responde `401 INVALID_CREDENTIALS` y el mismo mensaje tanto al correo inexistente
  como a la contraseña errónea, local o migrada, y compara un bcrypt ficticio del mismo coste.
- Corrige los seis textos con codificación dañada.
- Las revocaciones de sesión publican `web_sessions_revoked` en los mismos doce puntos que Git
  estable. `web-session-events.js` es idéntico en la imagen activa y en Git.

Laboratorio Windows (API real, PostgreSQL efímero y receptor de publicaciones en tiempo real
con `NOVVIN_REALTIME_CAPTURE=1`; resto del árbol `266d267a`):

| Sonda | `server.js` activo | Superposición |
| --- | --- | --- |
| `NOVVIN_LOGIN_ENUM_PROBE` | correo inexistente 404 en 10 ms, contraseña errónea 401 en 296 ms | 401 / 401 en 304 / 300 ms, texto correcto, login válido 200 |
| `NOVVIN_REVOCATION_PROBE` (cambio de contraseña) | 0 avisos `web_sessions_revoked` | 1 aviso al canal del usuario con la sesión revocada |

En ambos casos, el token anterior recibe 401. Las sondas de reacciones, del PATCH del remitente y
de Compartir, y la carga ligera (c10: 112 frente a 114 req/s, sin fallos), no cambian. La
activación corresponde a la ventana de producción del servidor Ubuntu.

### Retirada de Capy Battle y del plan 105 (decisión del propietario, 4 de diciembre)
El propietario decidió que el servidor sirva solo a la APK Novvin y a LeeContigo. Capy Battle,
su SSO de aplicaciones y el plan 105 salen de la API, que se construye desde el commit estable
`e99709cb`, que no los contiene. Ni Android ni la web los referencian. Sonda nueva
`NOVVIN_RETIRED_ROUTES_PROBE`: sobre el árbol exacto `e99709cb`, las 12 rutas retiradas, con
y sin token, responden 404 `NOT_FOUND` (24/24), y el resto de las sondas de contrato siguen
correctas (recibo en `D:/Novvin-Entregas/evidencias/2026-12-04-deriva-api`). Las tablas de Capy
y del plan 105 quedan en la base sin uso y no se borran.

### Comprobación pública repetible de producción (4 de diciembre)
`tools/loadtest/public-production-smoke.mjs` hace en producción comprobaciones de solo lectura
y sin token, enviando pocas peticiones y nunca credenciales reales:
- salud y preparación, incluido el número de capacidades esperado y que no quede ninguna de
  Capy;
- las tres entradas Socket.IO;
- las rutas protegidas responden 401;
- la denegación genérica del login, con un único intento con un correo `@example.invalid`;
- las rutas retiradas responden 404;
- las rutas internas no están expuestas;
- se deniegan el almacenamiento y REST;
- la lista de orígenes CORS;
- las cabeceras de seguridad de la API y de la web;
- las páginas legales y `assetlinks.json` en los dos dominios;
- el respaldo en navegador de los ocho tipos de App Link.

El 4 de diciembre, a las 17:23Z, con la API 329 y la señalización `e99709cb`: **53/53**. Se
ejecuta después de cada etapa de actualización de servicios:
`NOVVIN_EXPECT_CAPABILITIES=25 NOVVIN_EXPECT_RELEASE=novvin-api-329 node tools/loadtest/public-production-smoke.mjs`.

Estado de los datos, según la lectura del host: respaldo diario verificado (el último terminó
el 4 de diciembre a las 03:24 COT, todas las noches desde el 30 de noviembre), simulacro
semanal de restauración aislada (el 29 de noviembre a las 04:37) y copia externa sincronizada
el 4 de diciembre a las 10:20. Certificados TLS hasta el 31/01/2027 (servidor), el 25/02/2027
(web) y el 18/02/2027 (TURN). TURN responde a STUN por UDP y TCP en el 3478.

### Web de `main` en producción y portada de Firebase versionable (5 de diciembre)
- **Web de aplicación en Ubuntu.** Desde el 5 de diciembre se sirve desde `main` (`02cd0ff4`), con el origen 4213 desplegado por Codex y el 4212 como retorno. `/app/capy-battle/authorize` pasó de 200 a 404, y `public-production-smoke` sigue en 53/53.
- **Portada `novvinapp.com` (Firebase Hosting, sitio `novvin-entrada-web`).** Su despliegue del 27 de noviembre se preparó a mano, fuera de Git, y `check-production-seo` da 35 de 100 fallos: CSP sin los hashes de JSON-LD, rutas de aplicación sin `noindex` e imágenes de marca con 404.
  - `npm run firebase:prepare` (`scripts/prepare-firebase-hosting.mjs`) genera desde `dist` la configuración y los 60 archivos públicos. Mantiene las mismas 44 redirecciones y 22 reescrituras del 27 de noviembre, con las rutas de aplicación en 302 hacia Ubuntu. Añade los 22 hashes de JSON-LD a `script-src`, comprobados contra `seo-build.json`, `noindex` en las rutas de aplicación y las imágenes de marca.
  - `npm run firebase:check` valida la salida en estático: sobre `main`, 0 fallos.
  - No se despliega solo: lo revisa y lo sube un operador con acceso a Firebase.
  - Con el modelo de 302, las 7 comprobaciones de `check-production-seo` que esperan la carcasa de la app con 200 en `novvinapp.com` no pueden pasar. Servir la app completa en ese dominio es una decisión pendiente del propietario.

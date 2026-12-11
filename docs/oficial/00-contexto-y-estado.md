# 00 — Contexto y estado actual

Estado comprobado al **5 de diciembre de 2026**. Este documento solo recoge lo vigente. El
historial de informes y evidencias anteriores está archivado, con manifiesto de huellas, en
`D:/Novvin-Entregas/archivo-documentacion-2026-12-05/`, y sigue en el historial de Git.

## Qué es Novvin

Novvin es una red social con:

- mensajería privada, grupos y comunidades;
- feed social, vídeos y momentos;
- llamadas, salas de voz y directos (LIVE);
- juegos de mesa.

Tiene dos clientes: Android (Kotlin y Jetpack Compose) y web (React y Vite). Los dos usan un
servidor propio en Ubuntu.

## Estado por superficie

| Superficie | Estado comprobado | Pendiente |
| --- | --- | --- |
| Android en Google Play | La pista de producción publica **9.2.10 (203)**. | Enviar la candidata: la cuenta de servicio recibe HTTP 403 al validar, así que el envío requiere la sesión del propietario en Play Console. |
| Android, candidata | **9.2.18 (211)**, firmada con el certificado de referencia y compilada desde `c3faec2c` (`D:/Novvin-Entregas/evidencias/2026-12-06-candidata-211`, AAB SHA-256 `fd3996c7…b66e`). Lleva los informes 347–349. Pasan 199 pruebas de publicación y se actualiza sobre la 209 en el emulador sin cierres ni ANR. El código 210 ya está usado en Play. **9.2.19 (212)**, compilada desde `c3f23e4d` ([informe 352](352-candidata-212-2026-12-07.md)), añade los informes 350 y 351: 223 pruebas de publicación, actualización 211→212 y aviso de idioma comprobados en el emulador. **La 212 sustituye a la 211 para Play.** | Probar en un teléfono con una cuenta real. Enviar a Play (lo hace el propietario). Traducir al menos la bienvenida y el inicio de sesión. |
| Web | `novvinapp.com` sirve en Firebase Hosting la portada pública. Las rutas de la aplicación redirigen al origen de Ubuntu. | Revisar de punta a punta los flujos autenticados. |
| Servidor Ubuntu | **API 331** (`c3faec2c`), activa desde el 6 de diciembre con 25 capacidades: momentos de texto, menciones y destacados del informe 348. Rollout `331-sDPcssiM`, con retorno preparado a la 330; smoke público 53/53. Están activos PostgreSQL, Redis, Nginx, la pasarela de tiempo real, la señalización (`e99709cb`), los antivirus y la vista previa de documentos. LeeContigo sigue disponible. **Ferrenorte y Capy Battle están borrados**, con copia final en el disco de respaldo. Elara, los experimentos del plan 105 y `conectate-live` se conservan por decisión del propietario. | Desactivar `ferrenorte-sshd` (sigue activo) y borrar `/opt/ferrenorte-*`, ambos con sudo del propietario. Llevar a un secreto la contraseña de PostgreSQL del override. Revisar los parches del VPS de TURN. |
| TURN | VPS `turn.198-251-72-174.sslip.io`. Se comprobó el relé WebRTC por TURN/TLS en el puerto 443. | Probar una llamada de voz real sobre datos móviles. |
| CI | «Web and service quality» y «Android Quality Gate» pasan en `1f137081` (20 de 20 trabajos). | — |

## Rendimiento medido en preproducción (5 de diciembre)

Detalle en el [informe 340](340-preproduccion-capacidad-seguridad-y-documentacion-2026-12-05.md).

Réplica aislada solo en `127.0.0.1`: API, realtime y señalización de `521169d8` sobre un
PostgreSQL 17 efímero. Se usó `tools/loadtest/run-isolated-capacity-suite.mjs`. El equipo es
Windows con 16 núcleos y 15,8 GB. Las cifras no son de producción: sirven para comparar entre
versiones.

- **Con poca carga (10 clientes):** feed 48 ms, perfil 42 ms, notificaciones 27 ms, mensaje de
  grupo 61 ms y mensaje directo 92 ms (medianas).
- **Con 100 clientes simultáneos** o más, la API descarta con 503 y `Retry-After` las lecturas
  no críticas (feed, búsqueda, vídeos). Lo hace en cuanto la cola del pool de PostgreSQL supera
  su umbral, para mantener mensajes, llamadas y autenticación.
  - Todos los 5xx medidos fueron estos descartes deliberados.
  - El bucle de eventos se mantuvo en unos 32 ms (p95).
- **Envío de mensajes concentrado en pocos chats:** el coste está en el bloqueo por chat y en la
  actualización del último mensaje (`pg_stat_statements`).
- **Recuperación tras un pico:** 0,34 s.
- **Resistencia:** 60 s sin errores ni crecimiento de memoria.
- **Caída del realtime:** sin pérdida de mensajes.
- **Realtime:** 1500 WebSocket sin fallos.
- **Seguridad:** 10 de 10 comprobaciones (IDOR, escalada de privilegios, inyección, subidas
  falsificadas, abuso de llamadas, idempotencia, aceptación en varios dispositivos y sesión
  revocada).

No se han ejecutado pruebas de carga ni de ataque contra producción, por decisión del
propietario: se hacen sobre la réplica.

## Contrato entre la app y el servidor (5 de diciembre)

Detalle en el [informe 345](345-contrato-app-servidor-y-pruebas-de-punta-a-punta-2026-12-05.md).

- **Rutas:** las 539 llamadas HTTP distintas de la app Android tienen ruta en la API. 23 están
  revisadas a mano: ramas heredadas que no se ejecutan con Ubuntu, constantes y rutas
  registradas desde listas. Se comprueba con `tools/loadtest/run-android-route-contract-check.mjs`.
- **Tiempo real:** los 30 eventos que envía la app y los 54 que escucha existen en la
  señalización y en la pasarela.
- **Pruebas de punta a punta:** 34 de 34 guiones de la API aprueban sobre una réplica con la
  misma base, rol restringido y operaciones SQL que producción, más el servicio de IA. Se
  ejecutan con `tools/loadtest/run-api-e2e-suite.mjs`. Los guiones que dependen de Google Play,
  SMTP, LiveKit, ffmpeg o de un entorno con nombre fijo no se ejecutan, cada uno con su motivo.

## Riesgos de escalabilidad conocidos

- **Directos: sondeo por espectador (corregido en código, pendiente de candidata).** Android
  pedía cada 4 s cinco datos por espectador (unos 1,25 por segundo). Ahora se suscribe al canal
  `live-collaboration:<directo>` que el servidor ya publicaba, lee al recibir cada aviso y
  sondea cada 15–30 s mientras la suscripción está activa; si se pierde, vuelve a 4 s
  ([informe 347](347-directos-actualizados-por-tiempo-real-2026-12-05.md)). Estimación: unas
  300 peticiones por segundo para 1.000 espectadores en lugar de 1.250. No se ha probado con
  varios dispositivos reales.

## Revisión de código

La cobertura de lectura está en [review-coverage.json](review-coverage.json): un archivo es
`code-read` solo si se ha leído entero en esa versión. Quedan unos 3.330 archivos pendientes.
La revisión integral sigue abierta y ninguna prueba aprobada cierra los módulos sin revisar.

## Correcciones publicadas el 5 de diciembre

- **Comentarios y QR:** comentarios compactos que muestran a quién responden
  ([333](333-comentarios-compactos-y-respuesta-visible-2026-12-05.md)) y confirmación al vincular
  la web por QR ([334](334-confirmacion-al-vincular-web-por-qr-2026-12-05.md)).
- **CI y versión:** excepción revisada y con caducidad del aviso de `glob` en el CI
  ([335](335-excepcion-revisada-glob-en-ci-2026-12-05.md)); candidata 207
  ([336](336-candidata-207-comentarios-y-qr-2026-12-05.md)).
- **Fechas importadas:** las de grupos y comunidades se leen bien en Android 8–13
  ([337](337-fechas-importadas-en-grupos-y-comunidades-2026-12-05.md)).
- **Aprobación web:** ya no envía el token de renovación del teléfono
  ([338](338-token-de-renovacion-al-aprobar-web-y-repositorios-2026-12-05.md)).
- **Lote 339** ([339](339-insignias-suspension-subidas-y-concurrencia-2026-12-05.md)):
  - insignias desde el perfil;
  - suspensiones con fechas con desplazamiento;
  - falsos positivos de marca de agua que bloqueaban subidas;
  - cancelación de exportaciones y subidas;
  - concurrencia en vistas previas e indicador de escritura;
  - hashtags con tildes;
  - «No me interesa» con más de 50 reglas;
  - retirada de código muerto.
- **Anuncios:** el destino se valida en la app antes de subir imágenes
  ([344](344-destino-de-anuncios-validado-en-la-app-2026-12-05.md)).
- **Contrato app-servidor** ([345](345-contrato-app-servidor-y-pruebas-de-punta-a-punta-2026-12-05.md)):
  - la burbuja del directo ya no se pierde fuera de la pantalla;
  - las duraciones de llamada importadas se muestran bien;
  - se retiran consultas de hashtags que llamaban a funciones inexistentes.
- **Candidata 209** ([346](346-candidata-209-2026-12-05.md)): incluye las correcciones de 344 y 345.
- **Directos por tiempo real** ([347](347-directos-actualizados-por-tiempo-real-2026-12-05.md)): irá en la siguiente candidata.

## Cambios del 6 de diciembre

[Informe 348](348-momentos-de-texto-menciones-destacados-y-envio-de-medios-2026-12-06.md):

- **Momentos de texto:** se escriben sobre un fondo, con música y menciones, y se publican como
  imagen para que todo lo existente los muestre.
- **Menciones en momentos:** avisan solo a quien ya puede ver el momento.
- **Destacados:** conservan los momentos vencidos, nunca los borrados ni fuera de su audiencia.
- **Envío de medios:**
  - la detección de marca de agua y la miniatura corren mientras se sube el vídeo;
  - los vídeos pesados de chat se comprimen a 720p;
  - las fotos de chat pesan la mitad.
- **Revisión visual** ([349](349-revision-visual-invitados-enlaces-y-limpieza-2026-12-06.md)):
  - modo invitado rediseñado;
  - tarjeta de enlaces en chats sin visitar la página;
  - errores comprensibles;
  - mayúsculas coherentes;
  - 29 archivos sin uso retirados.
- Los informes 347–349 van en la candidata 211.
- **Primer vídeo** ([350](350-arranque-del-primer-video-2026-12-06.md)):
  - las lecturas ya no esperan a la renovación de sesión de arranque si el token sigue siendo
    válido;
  - el feed abre la caché y las conexiones del reproductor mientras carga la lista.
- **Idioma** ([351](351-espanol-por-defecto-y-aviso-de-idioma-2026-12-06.md)):
  - español por defecto hasta que la persona elija otro idioma;
  - fuera de países hispanohablantes, un aviso único en el idioma del teléfono ofrece
    cambiarlo.
- Los informes 350 y 351 van en la candidata 212 (9.2.19,
  [informe 352](352-candidata-212-2026-12-07.md)).

## Cambios del 11 de diciembre

[Informe 354](354-auditoria-integral-codigo-dependencias-y-competitividad-2026-12-11.md):
auditoría de tamaño, código muerto, dependencias y competitividad, y tres correcciones:

- **Puerta npm de la API:**
  - `protobufjs` 7.6.6;
  - `unzipper` 0.12.5 forzado para `exceljs`.
- **Cine de las salas:** Android y la señalización rechazan los enlaces DASH y Smooth Streaming,
  que la app no puede reproducir. El reproductor ya no deja escapar ese error.
- **Código muerto de Android:** se retiran unas 3.200 líneas netas, entre ellas las pantallas
  antiguas de directos.
- **Pruebas:** 3.741 pruebas JVM sin fallos.
- **Pendiente:**
  - desplegar la API y la señalización cuando vuelva el servidor;
  - la siguiente candidata.

## Reglas de trabajo vigentes

- **Publicación:** las correcciones se publican en `main` y `feature/live-gifts` con árboles
  iguales.
- **Ramas reservadas:** `correciones` pertenece a otro trabajo. Los experimentos del plan 105
  viven solo en `codex/experiencias-con-proposito`.
- **Coordinación:** los asistentes se coordinan por `COORDINACION_IA.md` antes de reservar
  Gradle, emuladores, índices o publicaciones.
- **Informes nuevos:** van en esta carpeta, numerados desde el 340. Se archivan cuando dejan de
  describir el estado vigente.

# 354 — Auditoría integral: código, dependencias y competitividad

11 de diciembre de 2026. Auditoría de solo lectura sobre `feature/live-gifts` en `fef056ea`, que
es también `main`. El árbol incluye los cambios preparados del otro asistente (compartir vídeos
tipados, informe 239), que no se tocaron. La revisión integral sigue abierta: este informe no
marca archivos como leídos en `review-coverage.json`, porque se basa en mediciones y búsquedas,
no en lectura completa.

Las tres primeras correcciones del plan (puerta npm de la API, enlaces DASH del cine y primer
lote de código muerto de Android) están en la [sección 9](#9-correcciones-aplicadas-11-de-diciembre).
Las secciones 1–8 describen el estado de `fef056ea`.

## Método

- **Tamaño:** se contaron las líneas de los 3.607 archivos de código versionados (585.950 líneas).
- **Huérfanos en Android:** para cada uno de los 1.157 archivos de `app/src/main/java` se buscó
  si otro archivo, el manifiesto o los recursos nombran alguna de sus declaraciones de primer
  nivel. Cada candidato se comprobó después con `git grep`.
- **Huérfanos en la web:** grafo de importaciones desde `src/main.tsx` y los dos workers.
- **Servidor:** grafo de `require` desde `api/src/server.js`.
- **Dependencias:** se contó qué archivos importan cada biblioteca declarada.
- **Duplicación:** porcentaje de bloques de seis líneas idénticos entre pares de archivos.
- **Ejecutado:** `tsc` y ESLint de la web, `npm audit` y la puerta de auditoría del CI
  (`tools/ci/npm-audit-gate.mjs`) en web, API, señalización y pasarela.
- **No ejecutado:** Gradle, pruebas de la API, dispositivos ni producción (ver el final).

## Resumen por prioridad

| Prioridad | Hallazgo | Sección |
| --- | --- | --- |
| P0 | Todo el servicio depende de un mini PC con una conexión doméstica. El 11 de diciembre el origen dejó de responder porque el proveedor suspendió la conexión. | 1.1 |
| P0 | La puerta de auditoría npm del CI falla hoy en la API: hay dos avisos nuevos sin excepción revisada. | 1.2 |
| P1 | Android acepta enlaces DASH (`.mpd`) en el cine de las salas, pero no incluye el módulo DASH. Por lectura de código, la excepción sale sin capturar de un `LaunchedEffect`. | 1.3 |
| P1 | Unos 2.156 textos de interfaz están escritos en el código Kotlin, frente a 163 lecturas de recursos. La app ofrece 8 idiomas, pero casi toda la interfaz sigue en español. | 5.4 |
| P1 | Los mensajes privados no tienen cifrado de extremo a extremo. | 6 |
| P1 | Hay 5 archivos de más de 5.000 líneas y 3 pantallas con una sola función de más de 2.000 líneas. | 2 |
| P2 | Grupos y comunidades duplican pantalla (63 %) y ViewModel (46 %). | 2.3 |
| P2 | El SDK de Supabase sigue en Android y en la web como fachada hacia Ubuntu, y su Realtime nunca se ejecuta. | 4.1 |
| P2 | Hay código muerto en Android (~3.450 líneas), en la web (~7.500 líneas en 30 módulos) y en la infraestructura (plantillas que nada usa). | 3 |
| P2 | El esquema de la base vive en dos sitios: 36 migraciones versionadas y 513 sentencias DDL que la API ejecuta al arrancar. | 5.2 |

---

## 1. Lo que está roto ahora

### 1.1 Punto único de fallo en producción (P0)

`COORDINACION_IA.md` (Codex, 11 de diciembre) registra lo siguiente:

- `/health` y `/ready` no responden y Ubuntu figura desconectado en Tailscale;
- la conexión del proveedor está suspendida;
- no se encontró un `postgres.dump` reciente en las ubicaciones locales comprobadas.

API, PostgreSQL, Redis, realtime, señalización y almacenamiento corren en un único equipo. R2 es
una réplica privada cuyo Worker pide autorización al origen, así que tampoco sirve contenido si
el origen cae. Una red social que compite con Instagram, TikTok o WhatsApp no puede depender de
la conexión de una casa: cada caída deja sin servicio a todos los usuarios a la vez. Las
acciones están en el plan, P0.

### 1.2 CI de la API en rojo en el próximo envío (P0)

`node tools/ci/npm-audit-gate.mjs --level=moderate` en `infrastructure/local-fallback/api`
termina con código 1:

| Paquete | Aviso | Gravedad | Llega por |
| --- | --- | --- | --- |
| `unzipper` (y `exceljs`) | GHSA-2756-j7rr-9464, Zip Slip | alta | `exceljs` → `unzipper` |
| `protobufjs` | GHSA-vr58-973w-rrxh | moderada | `firebase-admin` → `google-gax` |

- **Riesgo real del Zip Slip: bajo.** `exceljs` solo se usa en `src/surveys/exports.js` para
  *escribir* XLSX; `unzipper` interviene al *leer* archivos ZIP.
- **Bloqueo del CI:** el trabajo «Web and service quality» falla igualmente, porque la puerta
  exige una excepción revisada.
- **Arreglo:** `protobufjs` tiene corrección dentro de rango (`fixAvailable: true`). Para
  `unzipper` hace falta una excepción revisada y con caducidad, como la de `glob` (informe 335),
  o retirar `exceljs`.
- **Resto de árboles:** web, señalización y pasarela pasan la puerta.

### 1.3 Enlaces DASH en el cine de las salas (P1, sin reproducir)

- `CinemaSourcePolicy.kt:54` acepta `.mpd` y el mensaje de error promete «HLS o DASH».
- `app/build.gradle.kts` no declara `media3-exoplayer-dash`.
- `CinemaPlayer.kt:214` llama a `setMediaItem(MediaItem.fromUri(...))` con
  `DefaultMediaSourceFactory`. Sin el módulo DASH, Media3 lanza `IllegalStateException` («No
  suitable media source factory…») al crear la fuente.
- Esa llamada está dentro de un `LaunchedEffect` sin `try`, así que lo esperable es que la app se
  cierre en cada participante que abra la sala.
- **Arreglo:** añadir `media3-exoplayer-dash` o quitar `.mpd` de la política, y capturar el error.
  Falta reproducirlo en el emulador.

### 1.4 Configuración incoherente en la web

- **Dependencia de pruebas incompatible:** `@testing-library/react` 14.3.1 exige `react ^18`, y
  la web usa React 19.2.4. Por eso hacen falta `.npmrc` con `legacy-peer-deps=true` y
  `npm ci --legacy-peer-deps` en el CI. La versión 16 de la biblioteca admite React 19.
- **Exclusiones muertas en `tsconfig.app.json`:** excluye rutas que ya no existen
  (`src/components/advanced`, `src/pages/enterprise`, `src/pages/optimized`). También excluye
  módulos muertos que siguen en el repositorio: `src/ml`, `EnterpriseApiClient.ts` y otros.
- **Workflow que nunca corre:** `NoWing-web/.github/workflows/enterprise-ci-cd.yml` (376 líneas)
  está en una carpeta `.github` anidada, y GitHub solo ejecuta los workflows de la raíz.
- **Motores de Node contradictorios:** la raíz exige `node >=20 <23`, la API `>=20`, y el equipo
  local usa Node 26.

**Resultado de la web:** `tsc --noEmit` aprueba y ESLint da 0 errores y 9 avisos
(`react-hooks/exhaustive-deps`).

---

## 2. Archivos sobrecargados

Umbrales: más de 1.000 líneas, 79 archivos; más de 2.000, 30; más de 5.000, 5.

| Líneas | Archivo | Observación |
| ---: | --- | --- |
| 15.551 | `api/src/data-routes.js` | 133 rutas y 284 sentencias DDL en un solo módulo |
| 8.840 | `data/localfallback/LocalFallbackApiClient.kt` | 353 funciones: todo el cliente HTTP en una clase |
| 6.606 | `api/src/postgrest-compat-routes.js` | capa de compatibilidad PostgREST para el SDK de Supabase |
| 5.331 | `data/repository/MessageRepository.kt` | 149 funciones |
| 5.008 | `data/repository/LiveRepository.kt` | 167 funciones |
| 4.495 | `api/src/storage-routes.js` | |
| 4.477 | `api/src/server.js` | 47 rutas además del arranque |
| 3.971 | `presentation/social/SocialScreen.kt` | la función `SocialScreen` mide 2.051 líneas |
| 3.928 | `signaling-server/index.js` | toda la señalización en un archivo |
| 3.814 | `data/repository/VideoRepository.kt` | |
| 3.389 | `presentation/video/VideoFeedScreen.kt` | `VideoFeedScreen` mide 2.048 líneas y `VideoItem` 620 |
| 2.465 | `presentation/messages/ChatScreen.kt` | `ChatScreen` mide 2.369 líneas |
| 2.858 | `NoWing-web/src/features/messages/ChatDetailPage.tsx` | |

### 2.1 Por qué importa

- **Rendimiento de Compose:** una función `@Composable` de más de 2.000 líneas es un único ámbito
  de recomposición enorme, y Compose no puede saltarse sus partes estables. El chat, el feed y
  los vídeos son justo las pantallas donde las redes actuales se juzgan por su fluidez a 60/120 Hz.
- **Mantenimiento y concurrencia:** el historial de coordinación muestra que dos asistentes tienen
  que reservar el mismo archivo (`LocalFallbackApiClient.kt`, `data-routes.js`) para cambios no
  relacionados.

### 2.2 Proyecto Android de un solo módulo

`settings.gradle.kts` solo incluye `:app`, con 1.157 archivos de producción. El
`qualityGateDebug` tardó 24 minutos (coordinación, 14 de noviembre). Sin módulos no hay
compilación incremental por funcionalidad ni límites que impidan acoplar capas.

### 2.3 Duplicación

| Par | Bloques iguales |
| --- | --- |
| `GroupChatScreen.kt` ↔ `CommunityChatScreen.kt` | 63 % del menor |
| `GroupChatViewModel.kt` ↔ `CommunityChatViewModel.kt` | 46 % |
| `ChatScreen.kt` ↔ `GroupChatScreen.kt` | 16 % |
| `ChatDetailPage.tsx` ↔ `RoomChatPage.tsx` (web) | 23 % |

El informe 337 tuvo que corregir las mismas fechas importadas en grupos y en comunidades. Es el
tipo de defecto que se repite cuando la lógica está copiada.

---

## 3. Código muerto y módulos huérfanos

### 3.1 Android (~3.450 líneas)

Sin ninguna referencia fuera del propio archivo:

| Líneas | Archivo |
| ---: | --- |
| 687 | `ui/performance/UIPerformanceOptimizer.kt` (plantilla de mayo, sin uso) |
| 194 | `data/repository/SavedAccountsRepository.kt` (sustituido por `AccountSessionRepository`) |
| 108 | `data/repository/ConversationRepository.kt` |
| 105 | `util/PermissionHelper.kt` |
| 44 | `data/model/LinkPreview.kt` |
| 41 | `data/repository/FollowRepository.kt` |
| 35 | `data/repository/DeviceTokenRepository.kt` |
| 21 | `data/model/Story.kt` |
| 20 | `data/supabase/NoOpSessionManager.kt` |
| 19 | `data/service/BootReceiver.kt` (no está en el manifiesto y su `onReceive` solo escribe un log) |
| 7 | `core/features/FeatureAvailability.kt` |

Usados solo por pruebas:

| Líneas | Archivo |
| ---: | --- |
| 569 | `presentation/live/LiveViewerScreen.kt` (`LegacyLiveViewerScreen`; la pantalla real es `FigmaLiveViewerScreen`, que tiene su propia copia de la puerta de salida) |
| 240 | `data/algorithm/NaturalLanguageAlgorithmProposal.kt` |
| 51 | `presentation/messages/WorkspaceCalendarExport.kt` |
| 23 | `data/repository/ConversationPreviewOrdering.kt` |
| 19 | `presentation/messages/MultiAccountDestinationRoute.kt` |

Código muerto dentro de un archivo vivo:

- **`presentation/live/LiveSetupScreen.kt`** (1.692 líneas): solo se usa `LiveSetupViewModel`
  (líneas 125–420). Desde la línea 423, `LegacyLiveSetupScreen` y sus auxiliares (~1.270 líneas)
  no tienen llamadas.
- **Nombres invertidos:** `FigmaLiveSetupScreen.kt` define `LiveSetupScreen`, y
  `FigmaLiveHostScreen.kt` define `LiveHostScreen`.

**Advertencias:**

- **Comprobación pendiente:** el análisis es por nombres, así que el retiro debe confirmarse
  compilando.
- **Llamadas a Supabase que nunca se ejecutan:** hay 27 llamadas a `subscribeRealtimeChannel` en
  13 archivos. Siempre vuelven sin hacer nada, porque `shouldSkipRealtimeConnection` devuelve
  `true` cuando Ubuntu es el servidor principal, y Gradle exige `FALLBACK_API_URL` para compilar.

### 3.2 Web (~7.500 líneas en 30 módulos)

No se llega a ellos desde `main.tsx` ni desde los workers:

- **Interfaz y estilos:**
  - `styles/design-system.css` (821), `styles/enterprise.css` (784) y `styles/responsive.css` (609);
  - `components/EnterpriseLayout.tsx` (440) y `components/modern/*` (7 archivos, 851).
- **Capa «enterprise» y aprendizaje automático:**
  - `ml/enterprise/WebAIMLSystem.tsx` (806): importa 9 paquetes de TensorFlow que ni siquiera
    están declarados;
  - `core/api/EnterpriseApiClient.ts` (716).
- **Tiempo real, PWA y errores:**
  - `core/hooks/useWebRTC.ts` (530), `features/realtime/RealtimeManager.ts` (399);
  - `core/pwa/ServiceWorker.ts` (367);
  - `components/ErrorBoundary.tsx` (282) y `ErrorBoundarySimple.tsx` (278). La app usa
    `AppErrorBoundary`.
- **Páginas y utilidades:**
  - `pages/auth/PasswordResetPage.tsx` (238), solo usada desde pruebas;
  - `core/useCommentAudioRecorder.ts`, `components/CollectionQrReader.tsx`,
    `core/auth/recoverySession.ts`, `core/realtimeBridge.ts`, `core/sharePreview.ts`,
    `core/collectionInvitation.ts`;
  - `features/messages/{types.ts, GroupChatDetailPage.tsx, CommunityChatDetailPage.tsx}`,
    `core/utils/cn.ts` y `App.css`.

### 3.3 Servidor

- **Herramientas puntuales en `src/`:** 14 módulos no se cargan desde `server.js`. Son
  herramientas de migración y relleno que se lanzan a mano o desde `scripts/`:
  `import-supabase-storage.js`, `import-csv.js`, `rewrite-supabase-storage-urls.js`, etc.
  Deberían vivir en `scripts/` o `tools/` para no confundirse con código del servidor.
- **`bcrypt` y `bcryptjs` a la vez:** `voice-room-settings.js` hashea con `bcryptjs` (JavaScript
  puro, más lento) y el resto con `bcrypt` nativo. El nativo valida los hashes de `bcryptjs`
  (`tests/native-password-hashing.test.js`), así que se puede unificar.
- **`socket.io-client` mal clasificado:** es dependencia de producción, pero solo lo usan scripts.
  Debería ser `devDependency`.
- **Migraciones con número repetido:** `026_message_markers.sql` y
  `026_pending_friendship_allows_conversation.sql` comparten número. El orden depende del orden
  alfabético.

### 3.4 Infraestructura y repositorio

- **Sin ninguna referencia:**
  - `infrastructure/kubernetes/k8s-deployment.yaml`;
  - `infrastructure/service-mesh/{istio,linkerd}-config.yaml`;
  - `infrastructure/monitoring/prometheus-grafana.yml`;
  - `infrastructure/docker/Dockerfile.android`;
  - `code-quality/{detekt.yml, sonar-project.properties, static-analysis.yml}`: ningún workflow
    ejecuta Detekt ni Sonar;
  - `tests/e2e/{cypress,playwright}` (solo configuración, sin pruebas);
  - `scripts/mcp_mysql_demo.py`;
  - `NoWing-web/tmp/verify-signaling-e2e.mjs`;
  - `NoWing-web/public/vite.svg`.
- **Archivos heredados que sí se usan, aunque parezcan muertos:**
  - `supabase/functions/*`: lo revisa `tools/runtime_security_audit.py`;
  - `sql/` (251 scripts de la época de Supabase): lo usan el manifiesto del CI y las pruebas.
- **Binarios versionados:** `tools/bundletool/bundletool-all.jar` (31 MB) está en Git porque lo
  usan dos herramientas de verificación. Conviene descargarlo con huella en el CI.

---

## 4. Dependencias

### 4.1 Android

| Dependencia | Estado | Recomendación |
| --- | --- | --- |
| Supabase `realtime/gotrue/postgrest/storage` 2.0.4 y Ktor 2.3.13 | 24 archivos importan Supabase y 61 llamadas usan su DSL PostgREST contra la capa de compatibilidad del servidor (6.606 líneas). Su Realtime nunca llega a ejecutarse. | Migrar esas 61 llamadas a `LocalFallbackApiClient` y retirar el SDK. En el servidor, retirar después la capa de compatibilidad, cuando no queden consumidores. |
| `io.github.webrtc-sdk:android` 137 y `livekit-android` 2.27 | LiveKit trae su propio WebRTC con prefijo ([foro de LiveKit](https://community.livekit.io/t/slim-android-and-ios-sdk-only-for-voice/2141)), así que el APK lleva dos bibliotecas nativas de WebRTC. | Elegir un solo motor para llamadas, salas y directos, o medir el coste con `bundletool`. |
| `androidx.security:security-crypto` 1.1.0-alpha06 | Toda la biblioteca se declaró obsoleta en la 1.1.0-alpha07, de abril de 2025 ([notas de versión](https://developer.android.com/jetpack/androidx/releases/security)). Se usa en 7 archivos. | Pasar a Android Keystore directamente con DataStore, migrando las sesiones guardadas. |
| `androidx.compose.material` (M2) | Solo `SocialScreen.kt` la usa, para `pullRefresh`. | Usar `PullToRefreshBox` de Material 3 y retirar M2. |
| `com.google.android.material` (vistas) | Ningún import ni recurso la usa; el tema hereda de `Theme.AppCompat`. | Declarar `androidx.appcompat` y retirar Material de vistas. |
| `okhttp3` | 19 archivos lo importan sin declararlo; llega a través de Ktor y Media3. | Declararlo explícitamente. |
| `multiplatform-settings` | Restricción mantenida «mientras Supabase la use»; ningún import. | Retirarla con Supabase. |
| `media3-exoplayer-hls` | Sin imports, pero `DefaultMediaSourceFactory` la carga por reflexión para `.m3u8`. | **Mantener.** Falta su equivalente para DASH (sección 1.3). |
| Versiones declaradas de 2021–2023 | `core-ktx` 1.12.0, `lifecycle` 2.6.2, `activity-compose` 1.8.1, `navigation-compose` 2.7.5, `coroutines` 1.7.3, `kotlinx-serialization` 1.5.1, `datastore` 1.0.0, `work` 2.9.0, `coil` 2.5.0, `material` 1.11.0, `robolectric` 4.12.2. El BOM de Compose 2026.06 eleva varias por transitividad, así que el catálogo no dice lo que se compila. | Actualizar el catálogo y fijar las versiones resueltas, con `./gradlew :app:dependencies` como referencia. |

### 4.2 Web

| Dependencia | Estado |
| --- | --- |
| `@supabase/supabase-js` | 9 archivos de producción; `core/supabase.ts` crea un cliente real. Es la misma deuda que en Android. |
| `@testing-library/react` 14 | Incompatible con React 19 (sección 1.4). |
| `@vercel/functions`, `ws` | Solo los usan `middleware.ts` y `api/novvin-socket.js`, es decir, el despliegue en Vercel. La portada actual está en Firebase Hosting. Hay que decidir si Vercel sigue siendo una ruta de despliegue. |
| `@tanstack/react-query` | Un solo archivo de producción. El resto de la app no tiene caché de datos común. |
| `framer-motion`, `clsx`, `tailwind-merge` | Un archivo cada una. |

### 4.3 Vulnerabilidades

- **Web, señalización y pasarela:** 0 avisos con `npm audit`.
- **API:** 2 altos y 6 moderados (sección 1.2).

---

## 5. Arquitectura y calidad

### 5.1 Capa de compatibilidad Supabase

- **Dos pilas HTTP en Android:** el cliente propio y el SDK de Supabase.
- **Capa de compatibilidad en el servidor:** traduce la sintaxis PostgREST a SQL (6.606 líneas).
- **Coste:** es la parte más difícil de auditar en seguridad, porque convierte filtros genéricos
  del cliente en consultas.

### 5.2 Esquema en dos sitios

- **Migraciones versionadas:** 36, aplicadas con registro y huella
  (`apply-schema-migration.sql`).
- **DDL al arrancar:** la API ejecuta 513 sentencias `CREATE TABLE IF NOT EXISTS` o
  `ADD COLUMN IF NOT EXISTS` (284 en `data-routes.js` y 39 en `moments-routes.js`).
- **Consecuencias:**
  - no hay un único lugar donde leer el esquema;
  - el arranque depende de DDL;
  - el rol de ejecución necesita permisos que una API no debería tener.

### 5.3 Manejo de errores en Kotlin

- **Volumen:** 1.124 `catch (e: Exception/Throwable)` y 1.049 `runCatching` en producción.
- **Riesgo:** dentro de funciones `suspend`, `runCatching` también atrapa `CancellationException`
  y rompe la cancelación estructurada. El síntoma son tareas que siguen ejecutándose tras salir
  de la pantalla o cambiar de cuenta, justo la familia de defectos que ocupó los informes 139–141.
- **Arreglo:** una regla de Lint o Detekt que obligue a volver a lanzar la cancelación.

### 5.4 Idiomas y accesibilidad

- **Textos fijos en Android:** unas 2.156 llamadas `Text("…")` tienen el texto escrito en el
  código, frente a 163 `stringResource`/`getString`. `values/strings.xml` tiene 128 cadenas.
- **Trabajo en curso:** el informe 353, sin publicar y en `D:/red social - copia`, traslada 83
  textos de bienvenida, acceso y registro.
- **Desfase con el aviso de idioma:** el aviso del informe 351 ofrece cambiar de idioma cuando el
  resto de la app sigue en español.
- **Web:** no tiene biblioteca de idiomas.
- **Accesibilidad:** 102 archivos usan `contentDescription = null`. Es correcto en iconos
  decorativos, pero falta revisar los que son botones.

### 5.5 Tamaño del APK

- **Recursos de regalos:** `res/drawable-nodpi` ocupa 22,8 MB (hojas de animación y fondos) y
  `res/raw` 2,1 MB (`gift_celestial_dragon.mp4`). Viajan en cada instalación aunque la persona
  nunca abra un directo.
- **Bibliotecas nativas:** hay que sumar las dos de WebRTC.
- **Propuesta:** descargar los regalos bajo demanda (Play Asset Delivery o la CDN propia).

### 5.6 Lint

- **Último informe:** el de `release`, del 16 de noviembre, en `D:/red social - copia`: 342 avisos
  y 0 errores.
- **Contenido:** 267 son `UseKtx` (estilo), 27 `IntentFilterUniqueDataAttributes` y
  9 `UnusedResources`.
- **Sin informe más reciente:** no hay uno posterior en ninguno de los dos árboles.

---

## 6. Competitividad frente a las redes actuales

Comparación con lo que hoy ofrecen WhatsApp, Instagram, TikTok, Telegram y Discord. «Presente»
significa que hay código; no que esté validado en dispositivos.

| Capacidad | Novvin | Evidencia |
| --- | --- | --- |
| Chats, grupos, comunidades con canales, roles y eventos | Presente | repositorios y rutas `community-*` |
| Reacciones, encuestas, stickers, GIF, mensajes programados | Presente | `scheduled-message-jobs.js` y 99 archivos con reacciones |
| Momentos (historias), destacados y momentos de texto | Presente | informe 348 |
| Vídeos cortos con sonidos, remezclas, editor y capítulos | Presente | migraciones 021 y 028–033, `VideoEditor*` |
| Directos con regalos, batallas, puntos y repeticiones | Presente | `live-*-routes.js` |
| Salas de voz, llamadas WebRTC con TURN | Presente | informe 04, TURN en un VPS |
| Algoritmo de recomendación propio, búsqueda semántica | Presente | `algorithm-*.js`, `verify-semantic-search-e2e` |
| Moderación, antivirus de subidas, verificación en dos pasos (TOTP), multicuenta | Presente | `admin-moderation-routes.js`, migración 022, `AccountSessionRepository` |
| Pagos a creadores y monedas de Play | Presente | `creator-payout-routes.js`, Google Play RTDN |
| **Cifrado de extremo a extremo** | **Ausente** | No hay biblioteca de cifrado en el cliente y los mensajes se guardan en claro en PostgreSQL. WhatsApp, Signal y Messenger cifran de extremo a extremo por defecto. |
| **Infraestructura con redundancia y CDN** | **Ausente** | Un solo mini PC (sección 1.1). |
| **Vídeo adaptativo (HLS o DASH) en el feed** | **Ausente** | Los vídeos se sirven como MP4 progresivo. TikTok y Reels ajustan la calidad a la red móvil. |
| **Interfaz en varios idiomas** | **Parcial** | Sección 5.4. |
| Llaves de acceso (passkeys) o inicio con Google | Ausente | Ninguna referencia a `androidx.credentials` |
| Mensajes temporales | No encontrado | |
| Imagen en imagen para vídeo y llamadas | Ausente | Ninguna referencia a `PictureInPictureParams` |
| Notificaciones push en la web | Ausente | El único service worker es para medios; no se usa `PushManager` |
| Telemetría de errores en la web | Ausente | `componentDidCatch` solo llama a `console.error`, y Terser elimina las llamadas a `console` en producción (`drop_console: true`). Android sí tiene Crashlytics. |
| Perfil de arranque (Baseline Profile) | Ausente | Falta el módulo de perfil y `baseline-prof.txt`. El propietario notó que el primer vídeo tarda en empezar (informe 350). |

En **amplitud de funciones**, Novvin ya está al nivel de una red grande (mensajería, vídeo,
directos, salas, juegos y economía de creadores). Hoy pierde en:

- **fiabilidad:** un solo servidor;
- **privacidad de los mensajes:** no hay cifrado de extremo a extremo;
- **alcance internacional:** los textos están escritos en el código;
- **calidad de reproducción en datos móviles.**

Son esos cuatro puntos, más que nuevas funciones, los que deciden si puede competir.

---

## 7. Plan propuesto

**P0, esta semana**

1. **Recuperar el servicio y quitar el punto único de fallo:**
   - copia de PostgreSQL fuera del equipo, cifrada y probada con una restauración;
   - origen secundario en un VPS o en la nube, con el mismo contrato que espera la APK;
   - DNS con conmutación.
2. **Devolver a verde la puerta npm de la API:** actualizar `protobufjs` dentro de rango y
   decidir entre una excepción revisada o retirar `exceljs` por el aviso de `unzipper`.

**P1, próximas dos a cuatro semanas**

3. **DASH en el cine de las salas:** añadir el módulo o quitar `.mpd`, capturar el error al
   preparar el reproductor y probarlo en el emulador.
4. **Textos a recursos:** completar el traslado empezado en el informe 353, por pantallas de
   mayor uso (feed, chat, perfil, ajustes), con una regla de Lint que impida volver a escribir
   textos en el código.
5. **Partir las tres funciones de más de 2.000 líneas** (`ChatScreen`, `SocialScreen`,
   `VideoFeedScreen`) en componentes con estado estable, midiendo antes y después con
   Macrobenchmark.
6. **Diseñar el cifrado de extremo a extremo** de los chats privados con un protocolo probado
   (Signal o MLS), con plan de copias y multidispositivo.
7. **Sustituir `security-crypto`** por Keystore y DataStore, migrando las sesiones guardadas.

**P2, trimestre**

8. **Retirar el SDK de Supabase** de Android y de la web, y después la capa PostgREST del servidor.
9. **Unificar el chat de grupos y comunidades** en un solo componente y ViewModel con
   configuración.
10. **Pasar todo el esquema a migraciones versionadas** y quitar el DDL del arranque.
11. **Modularizar Android** (`:core`, `:data`, `:feature-*`) y partir `LocalFallbackApiClient` y
    `data-routes.js` por dominio.
12. **Retirar el código muerto** de la sección 3, compilando y ejecutando las pruebas en cada lote.
13. **Mejoras de producto y rendimiento:**
    - vídeo adaptativo HLS con CDN;
    - Baseline Profile;
    - regalos bajo demanda;
    - push en la web;
    - imagen en imagen;
    - inicio con Google o llaves de acceso;
    - telemetría de errores en la web.

## 8. Lo que no se comprobó

- **No ejecutado:** no se ejecutaron Gradle, las pruebas JVM ni las de la API. El CI verde más
  reciente registrado es el de `c3f23e4d`.
- **Árbol con cambios ajenos:** el árbol contiene cambios preparados de otro asistente en la API
  y en el chat Android; los resultados de `tsc` y ESLint de la web sí corresponden a `HEAD`.
- **Sin reproducir:** el cierre por enlaces DASH (1.3) se deduce de la lectura del código.
- **Estimaciones:** el peso de las dos bibliotecas WebRTC no se midió con `bundletool`, porque no
  hay un AAB local.
- **Archivo histórico inaccesible:** `D:/Novvin-Entregas` no existe en este equipo, así que no se
  pudo consultar el archivo histórico que citan `AGENTS.md` y el informe 00.
- **Python roto:** el lanzador apunta a `Python313`, que ya no está instalado. Las mediciones se
  hicieron con Node.
- **Cobertura sin actualizar:** no se actualizó `review-coverage.json`, porque ningún archivo se
  leyó entero en esta auditoría.

## 9. Correcciones aplicadas (11 de diciembre)

Se hicieron en un árbol propio (`D:/novvin-kiro-354`, desacoplado sobre `fef056ea`), sin los
cambios preparados de otros asistentes.

### 9.1 Puerta npm de la API en verde

- **`protobufjs`:** pasa de 7.6.5 a 7.6.6 dentro del rango que pide `firebase-admin`. Cierra
  GHSA-vr58-973w-rrxh.
- **`unzipper`:** `package.json` fuerza la 0.12.5 para `exceljs` (`overrides`). Cierra
  GHSA-2756-j7rr-9464, que afecta a 0.12.3 y anteriores. `exceljs` 4.4.0 pedía `^0.10.11`.
- **Lockfile:** solo cambian `protobufjs`, `unzipper` y sus dependencias. Salen `fstream`, su copia
  de `glob` 7 y `rimraf` 2, `binary`, `chainsaw`, `traverse` y otras; entran `fs-extra`,
  `jsonfile`, `universalify` y `node-int64`.
- **Compatibilidad:**
  - `exceljs` solo usa `unzipper.Parse({forceStream: true})` en su lector en streaming.
  - Se generó un XLSX, se reordenó como lo escribe Excel y se leyó con las dos versiones:
    mismas 16 entradas con los mismos tamaños y mismas filas.
  - El lector en streaming de `exceljs` no lee directamente los XLSX que escribe la propia
    `exceljs`, con ninguna de las dos versiones. La API no lee XLSX.
- **Pruebas:**
  - `npm-audit-gate.mjs --level=moderate` pasa: 0 hallazgos sin excepción y 5 aceptados por la
    excepción vigente de `glob`, uno menos que antes.
  - `survey-exports` aprueba 6 de 6.
  - `npm test` de la API: 1.276 pruebas, 1.203 aprobadas, 72 omitidas (necesitan PostgreSQL) y 1
    fallo de entorno. `production-config` arranca la señalización, que aún no tenía
    dependencias en el árbol nuevo; tras `npm ci` en `signaling-server` aprueba.
- **Despliegue pendiente:** la imagen activa en Ubuntu sigue con las versiones anteriores. El
  riesgo es bajo, porque la API nunca descomprime ZIP con `unzipper`. Se despliega cuando el
  servidor vuelva a estar en línea.

### 9.2 Enlaces DASH y Smooth Streaming en el cine de las salas

- **Reproducción sobre el código original:** `CinemaPlaybackSupportTest` comprueba que cada
  enlace aceptado por la política se pueda convertir en fuente de Media3 con los módulos de la
  app. Falló con tres enlaces aceptados que no se pueden preparar:
  - `…/manifest.mpd`;
  - `archive.org/…/manifest.mpd`;
  - `archive.org/…/movie.isml/manifest`.

  Los dos últimos entraban porque Archive.org es un proveedor de confianza. Se conserva el XML.
- **Corrección en Android:**
  - `CinemaSourcePolicy` deja de aceptar `.mpd` y rechaza manifiestos DASH y Smooth Streaming en
    cualquier servidor, también en Drive y Archive.org. El aviso ya no promete DASH.
  - `CinemaPlayer` captura el `IllegalStateException` de `setMediaItem` y muestra un error en
    lugar de dejarlo salir del `LaunchedEffect`.
- **Corrección en la señalización:** `resolver.js` aplica la misma regla en `resolve-link`, por
  donde pasa todo enlace manual. Una vez desplegada, protege también a las APK anteriores a esta
  corrección. El despliegue está pendiente, porque el servidor está caído.
- **Pruebas:**
  - selección Android: 6 de 6, entre ellas la prueba de contrato que antes fallaba;
  - señalización: 64 aprobadas y 2 omitidas;
  - el resolutor original aceptaba los tres enlaces y el nuevo los rechaza.
- **No probado en emulador:** las salas necesitan el servidor, que está caído.

### 9.3 Primer lote de código muerto en Android

Se retiraron 3.545 líneas y se añadieron 366, todas en `app/src/main`:

- **Archivos sin referencias, borrados:**
  - `UIPerformanceOptimizer.kt`, `SavedAccountsRepository.kt`, `ConversationRepository.kt`;
  - `PermissionHelper.kt`, `LinkPreview.kt`, `FollowRepository.kt`, `DeviceTokenRepository.kt`;
  - `Story.kt`, `NoOpSessionManager.kt`, `BootReceiver.kt`, `FeatureAvailability.kt`.
- **`LiveViewerScreen.kt` (568 líneas) borrado:** la puerta de salida que probaban los tests vive
  ahora en `LiveViewerExitGate.kt`, y la pantalla real (`FigmaLiveViewerScreen.kt`) la usa en
  lugar de su copia sin probar.
- **`LiveSetupScreen.kt` (1.692 líneas):** pasa a `LiveSetupViewModel.kt` (329 líneas). Conserva
  el ViewModel, `hasUsableNetwork` y solo los imports que usan (23 de 118). Sale
  `LegacyLiveSetupScreen`.
- **Manual 02:** retira `ConversationRepository.kt` de la lista de repositorios.

**Se conservan, pendientes de decisión del propietario:**
`NaturalLanguageAlgorithmProposal.kt`, `WorkspaceCalendarExport.kt`,
`ConversationPreviewOrdering.kt` y `MultiAccountDestinationRoute.kt`. Tienen pruebas pero
ninguna pantalla los usa. Parecen funciones preparadas, no código abandonado.

**Pruebas:**

- **Compilación:** `compileDebugKotlin` y las fuentes de prueba compilan sin errores.
- **Batería JVM completa:** se ejecutó por paquetes, porque en este equipo el ejecutor de
  pruebas de Gradle pierde la conexión con una tanda única («Connection reset by peer» tras
  28 min, sin fallos de prueba registrados). Resultado: **3.741 pruebas en 625 clases, 0 fallos,
  0 errores y 0 omitidas**.

### 9.4 Sin cambiar

- **`review-coverage.json`:** el Python de este equipo está roto. Al ejecutar
  `update_review_coverage.py`, las huellas de los archivos cambiados quedarán invalidadas
  automáticamente.
- **Ensayos en dispositivo y APK:** no hay ensayo en dispositivo ni APK nueva. La candidata 212 no
  contiene estas correcciones.

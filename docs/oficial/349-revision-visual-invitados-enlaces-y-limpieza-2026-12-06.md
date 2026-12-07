# Revisión visual: modo invitado, enlaces en chats y limpieza

6 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Cómo se revisó

- **Emulador:** se recorrió la candidata 209 en modo invitado, sin iniciar sesión con ninguna
  cuenta. Capturas en `D:/Novvin-Entregas/evidencias/2026-12-06-revision-visual/`.
- **Código:** se buscaron textos en inglés o técnicos, mayúsculas inconsistentes, pantallas sin
  uso y funciones a medio terminar.

## Mejoras

### Modo invitado

Es lo primero que ve quien prueba Novvin sin cuenta.

- **Defectos que tenía:**
  - las tarjetas de Videos y Social mostraban el autor como texto, sin foto;
  - la imagen era una franja estrecha centrada de 180 dp;
  - las acciones eran botones de texto («Compartir» bajaba a otra línea);
  - la pestaña Mensajes era un gran espacio vacío bajo el buscador;
  - los resultados de búsqueda usaban un icono genérico y un «@usuario» inventado cuando la
    persona no tiene nombre de usuario.
- **Ahora:**
  - las tarjetas muestran la foto del autor, la imagen a todo el ancho (con botón de
    reproducir en los vídeos y contador de fotos) y las acciones con iconos en una línea;
  - Mensajes muestra una tarjeta de bienvenida con accesos a Videos y Social y «Crear mi
    cuenta»;
  - la búsqueda y la ficha de perfil muestran foto y nombre, y el usuario solo si existe.

### Enlaces en chats

- Los mensajes con un enlace externo muestran una tarjeta con el sitio y la ruta, igual que
  Novvin Web.
- Se construye solo a partir de la dirección, **sin visitar la página**, así que ni quien envía
  ni quien recibe revela nada al sitio enlazado.
- Los enlaces a contenido de Novvin se excluyen, porque ya se abren dentro de la app.
- Lo resuelven `messageLinkSummary` en `ExpandableMessageText.kt` y `MessageLinkSummaryTest`.

### Mensajes de error comprensibles

- **Recortar un vídeo de momento:** el error mostraba el texto técnico del codificador en
  inglés. Ahora dice qué intentar.
- **Publicar un momento y salas de voz:** pasan por `toUserFacingMessage`, que traduce los
  errores técnicos y conserva los que ya están escritos para personas.

### Mayúsculas

Unos 30 títulos y botones pasan a mayúscula solo inicial, como el resto de la app:

- «Crear publicación», «Modo oscuro», «Mis reportes», «Panel de administración»,
  «Solicitudes de amistad», etc.;
- «Subir a admin» pasa a «Hacer administrador».

`ChatScreen.kt` se dejó sin tocar porque tiene cambios preparados por el otro asistente.

## Limpieza de código sin uso

Se retiraron **29 archivos (unas 7.400 líneas)** que ninguna pantalla usaba. Se comprobó una a
una que sus declaraciones solo se mencionaban en su propio archivo y en ninguna prueba.

- **Pantallas completas:**
  - `VideoPlayerScreen` (1.748 líneas);
  - `LiveHostScreen` heredada;
  - `LiveStreamsScreen`, `MessagesScreen`, `RankingScreen` duplicada en `social`;
  - `VoiceRoomsScreen` y `VoiceRoomSearchScreen`;
  - una `NotificationsScreen` con **datos de ejemplo inventados** («Notificación de Actividad
    0…14, hace 2 horas»).
- **Salas de voz:** la pantalla «Sección en Desarrollo» de acceso restringido nunca se mostraba
  (el acceso es siempre verdadero). Se retiran también su flujo de solicitud y tres funciones
  de `UserRepository`.
- **Componentes sin uso:**
  - vista previa de enlaces que descargaba la página desde el teléfono (`LinkPreviewRepository`
    y `LinkPreviewCard`);
  - insignias efímeras, cuadrícula de medios y selector de medios unificado;
  - comentarios en hilo y temporizador de retos, entre otros.

## Pendiente de decisión: idioma

En un teléfono en inglés, la pantalla de inicio de sesión mezcla idiomas: «Qué bueno verte»
encima de «Your account email», «Sign in», «Forgot your password?».

- **Causa:** la app ofrece ocho idiomas en Ajustes y sigue el idioma del teléfono, pero solo
  unos 125 textos están traducidos y el resto de la interfaz está escrita en español. Pasa lo
  mismo en portugués, francés, alemán, japonés y chino.
- **Opciones:**
  - mostrar la app en español mientras la persona no elija otro idioma;
  - traducir todos los textos (trabajo grande);
  - retirar idiomas.
- No se ha cambiado nada a la espera de la decisión del propietario.

## Pruebas

Pruebas JVM sobre el conjunto de cambios de los informes 348 y 349, en un árbol idéntico a Git
salvo esos cambios (`D:/Novvin-Entregas/evidencias/2026-12-05-fechas-importadas/src`):

- **`presentation`:** los 23 paquetes, uno a uno, sin fallos (unas 1.590 pruebas declaradas). Juntos
  en una sola ejecución, el proceso de pruebas de Gradle se cae en Windows sin llegar a informar
  ningún fallo; por eso se ejecutaron por separado.
- **`data.repository`, `data.model` y `util`:** 1.242 pruebas; fallan 10, las de caché de medios
  que ya fallaban en Windows (`StorageReadAdmittedCacheTest`, `PlaybackCacheAdmissionTest`,
  `VideoCacheResourceKeysTest`).
- **Resto de `data`** (incluido `localfallback`): sin fallos.
- **`core`, `domain`, `security`, `services` y `widgets`:** 349 pruebas; fallan 24 de
  `StorageReadDownloadsTest`, `StorageReadPolicyTest` y `StorageReadCoilOfflineTest`.
  - Fallan igual solas (47 pruebas, 24 fallos).
  - Su código y sus pruebas son idénticos a `d0625571`.
  - Pasan en el CI de Linux («Android Quality Gate» #894 sobre `d0625571`).
  - Este lote no toca `core/media`.
- **API:** `npm test`, 1.274 pruebas sin fallos.
- **Réplica:** contrato de rutas Android y 34/34 guiones e2e (informe 348).

## No verificado

- El nuevo modo invitado y la tarjeta de enlaces no se han visto todavía en un teléfono.
- Irán en la siguiente candidata.

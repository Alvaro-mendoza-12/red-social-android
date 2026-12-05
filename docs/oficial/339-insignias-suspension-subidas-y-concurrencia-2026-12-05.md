# Insignias, suspensión, subidas de vídeo y concurrencia

5 de diciembre de 2026. La revisión móvil integral sigue abierta. El propietario aprobó retirar
la RPC de insignias; el resto son correcciones de la revisión de `util`, `data/model` y
`data/repository`.

## Correcciones

1. **Insignias desde el perfil.**
   - **Defecto:**
     - `ChatViewModel` (dos veces al abrir un chat) y `ProfileViewModel` (en cada carga)
       llamaban a la RPC `get_user_badges`, que el servidor de Ubuntu no tiene.
     - En el chat, el fallo dejaba vacía `currentBadges`, que sustituía las insignias propias
       que ya traía el perfil.
   - **Corrección:**
     - Las insignias salen del propio perfil (`compat-profile-json`).
     - La recarga silenciosa usa las nuevas si el campo llega y conserva las anteriores si no.
     - Se eliminan `BadgeRepository` y `BadgeAssignment`, que quedaron sin uso.

2. **Suspensión con fecha de fin legible.**
   - **Defecto:**
     - `User.isSuspendedNow` añadía `Z` a cualquier fecha sin `+`. Así no podía leer
       `-05:00` en ninguna versión, ni el texto importado `…+00`, ni ningún desplazamiento en
       Android 8 a 13.
     - Como en esos casos devolvía «suspendido», una suspensión vencida seguía activa en la app.
   - **Corrección:**
     - Usa `parseMessageInstant`.
     - Una fecha ilegible sigue contando como suspensión activa.
     - `ForcedSuspensionAlertDialog` muestra la fecha con el mismo analizador.

3. **Falsos positivos que bloqueaban subidas de vídeo.**
   - **Defecto:** `VideoWatermarkDetector` buscaba las marcas como subcadenas, y una detección
     rechaza la subida.
     - Un nombre con hexadecimal (`…a7fb3c.mp4`, frecuente en UUID) se tomaba por Facebook.
     - «shorts» (una prenda, en español) se tomaba por YouTube.
   - **Corrección:**
     - Los tokens cortos («fb») solo cuentan como palabra completa.
     - Se quita «shorts» suelto.
     - Los nombres distintivos (TikTok, CapCut, etc.) siguen detectándose dentro de otros
       nombres.
     - Los fotogramas para el OCR se extraen a 1280 px como máximo, en lugar de 4K completo,
       y se reciclan junto con los recortes.

4. **Cancelación de la exportación con marca de agua.**
   - **Defecto:** si el usuario salía durante `VideoWatermarkExporter`:
     - el `Transformer` seguía codificando y escribiendo un archivo sin uso;
     - la cancelación se convertía en un error normal.
   - **Corrección:**
     - Ahora se cancela el `Transformer` y se borra el archivo parcial.
     - La cancelación se propaga.
     - El bitmap se recicla siempre.

5. **Cancelación al subir la evidencia de una denuncia.**
   - **Defecto:** `uploadReportEvidence` atrapaba `Throwable`, así que una cancelación se
     convertía en un error normal. Además, la limpieza del objeto ya subido se ejecutaba en un
     contexto cancelado y no llegaba a borrarlo.
   - **Corrección:** la limpieza se hace en `NonCancellable` y después se relanza la
     cancelación. El servidor ya trata `report-evidence` como bucket de lectura firmada.

6. **Vistas previas de enlaces seguras entre hilos.**
   - **Defecto:**
     - `LinkPreviewRepository` usaba un `LinkedHashMap` sin protección desde varias corrutinas
       de `Dispatchers.IO`.
     - Marcaba las URL «en carga» con una lectura y una escritura separadas, de modo que dos
       peticiones podían descargar la misma URL.
   - **Corrección:**
     - La caché se protege con un candado.
     - La URL se reserva con `getAndUpdate`.
     - La cancelación se propaga.

7. **Indicador «escribiendo…» con el reloj local.**
   - **Defecto:** `TypingRepository` caducaba el indicador a los 9 s usando la hora del
     teléfono que escribe.
     - Un emisor con el reloj atrasado más de 9 s no llegaba a mostrarse.
     - Uno adelantado se quedaba en pantalla demasiado tiempo.
   - **Corrección:**
     - Ahora cuenta desde la llegada del evento, en este dispositivo.
     - La lógica, que estaba duplicada entre Supabase y Ubuntu, pasa a funciones puras con
       pruebas.

8. **Hashtags en español.**
   - **Defecto:** `extractHashtagsFromText` usaba `#[a-zA-Z0-9_]+`, y estas etiquetas se envían
     como etiquetas del vídeo.
     - `#fútbol` quedaba en `#f`, que se descartaba por corto.
     - `#año` quedaba en `#a`, que también se descartaba.
     - `#canción` se guardaba como «canci».
   - **Corrección:**
     - Ahora se aceptan letras, marcas y números de cualquier escritura.
     - Cada etiqueta se normaliza a NFC y a minúsculas, para que las variantes cuenten como una
       sola.
     - El servidor ya admite Unicode (`cleanText(tag, 40)`).

9. **Destacados de momentos con IDs en mayúsculas.**
   - **Defecto:** `MomentHighlightRepository.saveMomentToHighlight` comprobaba la propiedad con
     `moment.userId != userId`, distinguiendo mayúsculas. Con un UUID importado en mayúsculas,
     el dueño no podía guardar su propio momento.
   - **Corrección:**
     - Ahora la comparación no distingue mayúsculas, como en el resto de la app.
     - Se eliminan seis funciones privadas sin uso del mismo repositorio.

10. **«No me interesa» dejaba de funcionar tras 50 preferencias.**
    - **Defecto:** `AlgorithmRepository.applyExplicitPreference` reenviaba todas las preferencias
      del perfil más la nueva.
      - El servidor admite como máximo 50 por petición (`MAX_PREFERENCES_PER_MUTATION`) y no
        limita cuántas acumula un perfil.
      - Con 50 guardadas, cada nueva petición llevaba 51 y recibía `PREFERENCES_BATCH_INVALID`.
      - Desde ese momento, «No me interesa» y las acciones parecidas fallaban para siempre en
        esa cuenta.
    - **Corrección:**
      - El `PUT` del servidor hace un *upsert* por preferencia bajo la comprobación de
        revisión, así que basta con enviar la preferencia nueva.
      - Deshacer ya enviaba solo la anterior, así que no hay pérdida de las demás.

11. **Código muerto.**
   - Se elimina `AgoraConfig`: el proyecto ya no depende de Agora, pero el archivo seguía
     publicando un App ID de terceros.
   - `Constants` se reduce a los tres estados de mensaje que se usan; el resto eran
     colecciones y rutas de Firebase.
   - Se eliminan `MonetizationRepository` y el modelo `Monetization`: la ruta de suscripciones
     Premium y anuncios no tenía ninguna llamada en la app. El servidor conserva sus rutas.

## Pruebas nuevas

- `VideoWatermarkBrandMatchTest`: nombres con UUID, palabras corrientes y marcas reales.
- `UserSuspensionTimestampTest`: fin con `-05:00`, `+00` importado, sin zona, futuro e
  ilegible.
- `TypingParticipantsTest`: caducidad desde la llegada, sustitución, nombre vacío y orden.
- `HashtagExtractionTest`: tildes y eñe, acentos descompuestos y límites.

## Revisado sin defectos

- **`util`:**
  - mensajes y notificaciones: `MentionNotificationPreview`, `CollectionMembershipNoticePolicy`,
    `DocumentMessageLabel`, `MessageNotificationPreview`, `RetiredNotificationPolicy`,
    `SocialNotificationCopy`, `QuotedMessagePreview`, `DeletedMessageIdentity`,
    `LocalNotificationHelper`;
  - fechas y conversaciones: `CommentDateLabel`, `DateUtils`, `TimeUtils`,
    `ConversationListSupport`, `ContactPayloadUtils`, `CallMessageUi`;
  - reproducción: `InteractiveAudioBuffer`, `CachedVideoPlayback`, `SoundPreviewPlayback`,
    `InteractiveMusicPreview`, `ChatSoundPlayer`, `ChatAudioPlaybackCache`,
    `MediaPlaybackDataSources`;
  - archivos y vídeo: `VideoDeliveryFormat`, `VideoUtils`, `MediaMimeResolver`.
- **`data/model`:**
  - políticas: `RegistrationAgePolicy`, `DisplayNamePolicy`, `UsernamePolicy`,
    `VideoChapterPolicy`, `DirectMessageRequestState`;
  - modelos: `SocialIdentity`, `MomentHighlight`, `Moment`, `WalletModels`.
- **`data/repository`:**
  - `LinkPreviewRepository`, aparte de la concurrencia;
  - `TypingRepository`, aparte del reloj;
  - `HashtagRepository`, aparte de la extracción.

## Observaciones sin corregir

- **`ChatAudioPlaybackCache`** guarda cada reproducción de un audio privado como un archivo
  nuevo que no se reutiliza. Quedan en la caché interna de la app, con un tope de 128 MB por
  directorio, y no se borran al cerrar sesión.
- **`UbuntuRealtimeClient`** guarda los canales en un `Set`, sin contador de referencias.
  Si dos observadores escuchan el mismo canal de escritura, el primero que se va lo cierra para
  los dos. Hoy solo lo usa `ChatViewModel`.
- **`CallMessageUi`** no reconoce «Duración» con mayúscula inicial en mensajes antiguos.
  Muestra el texto tal cual; la app actual escribe «Llamada completada • mm:ss».

## Estado de las pruebas

JVM en el árbol limpio `D:/Novvin-Entregas/evidencias/2026-12-05-fechas-importadas`, creado
desde `d70f0c25` con los cambios ya publicados (`81b4c461` y `1f137081`) y los de este informe.

- **Tanda principal:** `util`, `data.model`, `data.repository`, `presentation.common`,
  `presentation.messages` y `presentation.profile`.
  - Se ejecutaron **1784 pruebas**; pasan las 4 clases nuevas, con 10 casos.
  - La compilación incluye el grafo de Hilt sin `BadgeRepository` ni `MonetizationRepository`.
  - Fallan **10**, todas de la caché de medios (`StorageReadAdmittedCacheTest`,
    `PlaybackCacheAdmissionTest` y `VideoCacheResourceKeysTest`). Son las mismas que fallan en
    Windows con el código original de `d70f0c25` y que pasan en el CI de Linux
    ([informe 337](337-fechas-importadas-en-grupos-y-comunidades-2026-12-05.md)).
- **Verificación del cambio de `AlgorithmRepository`:** compilación y pruebas de
  `data.repository`, `presentation.algorithm` y `presentation.social`, con **1065 pruebas en
  147 clases, 0 fallos**.
- **No probado en dispositivo.**

## Pendiente

Irá en la próxima APK; la 207 no lo contiene.

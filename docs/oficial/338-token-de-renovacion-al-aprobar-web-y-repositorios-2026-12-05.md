# Token de renovación al aprobar Novvin Web y revisión de repositorios

5 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Corrección

Al aprobar una vinculación de Novvin Web, `WebLoginPairingRepository.approvePairing` enviaba
el `refreshToken` del teléfono en el cuerpo de la petición siempre que lo tuviera. El servidor
de Ubuntu no lo usa: autentica la aprobación con el token de acceso (`authenticatedUserFromRequest`)
y genera para el navegador una sesión propia.

Solo la función heredada de Supabase lo necesitaba. Ahora
`webPairingApprovalRefreshToken` lo incluye únicamente en ese modo
(`requiresRefreshTokenForApproval`). Así, la credencial más duradera del teléfono ya no sale
del dispositivo en producción.

## Pruebas

- **JVM:** `data.repository`, `presentation.auth` y `data.localfallback`.
  - Se ejecutaron en el árbol limpio de `D:/Novvin-Entregas/evidencias/2026-12-05-fechas-importadas`,
    creado desde `d70f0c25` con los cambios de `81b4c461` y los de este informe.
  - Resultado: **1159 pruebas en 155 clases, 0 fallos**.
  - Entra `WebPairingApprovalRefreshTokenTest`, con 2 casos: en Ubuntu nunca se envía; en el
    modo heredado se envía si existe.
- **No probado en dispositivo.** La aprobación por QR se ensayará junto con la del
  [informe 334](334-confirmacion-al-vincular-web-por-qr-2026-12-05.md).

## Revisado sin defectos en `data/repository`

- **Llamadas:**
  - `CallSignalingTransportPlan`, `CallSetupTiming` y `CallEndSignalTargets`;
  - `PreparedCallSignalingContext`;
  - `CallHistoryAccountStorage` y `CallHistoryRepository`.
- **Directos:**
  - `LiveGuestRequestError` y `LiveGuestCaptureProfile`;
  - `LiveSocketStartup` y `LiveStartupPolicy`;
  - `LiveGiftEventStore` y `LiveGuestMediaStartCoordinator`.
- **Stickers:** `StickerCatalogPolicy`, `StickerRefreshGate` y `StickerIdentity`.
- **Resto:**
  - `GlobalPostPage`, `PublicContentSearchPage`, `ProfileReadPolicy`, `MomentDeletionRollback`;
  - `CreatorAnalyticsRepository`, `CollectionMembershipRepository`, `DeviceTokenRepository`;
  - `FollowRepository`, `ConversationRepository`, `SocializationRepository`, `ShareRepository`;
  - `BadgeRepository` y `WebLoginPairingRepository`.

## Observaciones sin corregir

- **`ConversationPreviewOrdering.shouldReplaceConversationPreview` no tiene llamadas en la app.**
  Solo la usan sus pruebas. Además, lee con `Instant.parse` sin el analizador común de mensajes.
  No afecta a los usuarios mientras siga sin uso.
- **`MomentDeletionRollback` usa `Instant.parse`.** Hoy es seguro, porque el servidor
  normaliza las fechas de momentos a UTC con `Z` (`momentTimestamp`).
- **`BadgeRepository.getUserBadges` llama a la RPC `get_user_badges`, que el servidor de
  Ubuntu no implementa.**
  - `ChatViewModel` y `ProfileViewModel` toleran el fallo y conservan las insignias que ya
    trae el perfil (`compat-profile-json`).
  - Aun así, cada vez que se abre un chat salen dos peticiones que fallan.
  - Hay que decidir si se elimina esa lectura o se implementa la RPC.
  - Las funciones de administración de insignias de ese repositorio no tienen llamadas en la
    app.
- **`ShareRepository.isShared` y la ruta heredada de Supabase no tienen uso en producción.**

## Pendiente

Irá en la próxima APK; la 207 no lo contiene.

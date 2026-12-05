# Fechas importadas en grupos y comunidades

5 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Defecto

Los mensajes importados de grupos y comunidades conservan la fecha en el texto original de
PostgreSQL, por ejemplo `2025-03-01 12:00:00.123456+00`. La API los devuelve así porque
`parseCell` no convierte el texto de las filas importadas. La app interpretaba esas fechas con
`Instant.parse`, que solo acepta desplazamientos horarios a partir de JDK 12 (JDK-8166138).

`java.time` en Android 8 a 13, y la biblioteca de compatibilidad para Android 7, se basan en
versiones anteriores de OpenJDK. En esos teléfonos:

- **`CollectionHistoryAccess.allows` ocultaba todo mensaje importado.** La fecha no se podía
  leer y la comprobación fallaba cerrada antes de mirar `allHistory`. Ni el creador veía el
  historial anterior a la migración.
- **`resolveCachedCollectionHistory` no comparaba fechas de ingreso** importadas.
- **`GroupMessage.timestampMillis` y `CommunityMessage.timestampMillis`** ordenaban esos
  mensajes como «ahora». En cualquier versión, además, añadían `Z` a una fecha con
  desplazamiento negativo (`-05:00`), que tampoco se podía leer.
- **`CommunityChannel.isEffectivelyPaused`:** si `pausedUntil` llegaba con desplazamiento, el
  canal se veía pausado para siempre.

## Cambio

Los cuatro puntos usan ahora `parseMessageInstant`, el analizador común de mensajes:

- normaliza `+00` y `+0000`;
- recurre a `OffsetDateTime` cuando `Instant.parse` no basta;
- interpreta en UTC las fechas antiguas sin zona.

Las fechas vacías o ilegibles siguen fallando cerradas en el historial.

Archivos: `CollectionMembershipPolicy.kt`, `CollectionHistoryAccessStore.kt`,
`GroupMessage.kt` y `Community.kt`. La prueba nueva es `ImportedTimestampParsingTest`.

## Pruebas

- **JVM** (`data.localfallback`, `data.model`, `data.repository`, `util`, `core.messaging`) en
  un árbol limpio creado desde `d70f0c25` con los cinco archivos.
  - Se ejecutaron 1381 pruebas.
  - Pasaron las 6 nuevas y todas las de historial, formato, modelos y repositorios.
- **Fallos ajenos:** fallaron 11 pruebas de la caché de medios, en `util`:
  - `StorageReadAdmittedCacheTest`, `PlaybackCacheAdmissionTest`, `VideoCacheLocalPlaybackTest`
    y `VideoCacheResourceKeysTest`.
  - Con los archivos originales de `d70f0c25` fallan las mismas pruebas en Windows (10 de 18
    en esas clases).
  - Esas pruebas pasaron en el CI de Linux con `d70f0c25`, así que el fallo es previo y propio
    de este entorno. Queda anotado para revisarlo aparte.
- **El JVM de las pruebas (JDK 21) acepta desplazamientos en `Instant.parse`.** Por eso solo
  reproduce el fallo antiguo con desplazamiento negativo y con `+00` sin minutos. El
  comportamiento de Android 8–13 se deduce de la versión de `java.time` que traen esos
  sistemas; no se ensayó en un dispositivo con esas versiones.

## Revisado sin defectos

En `data/localfallback`:

- `RuntimeBackendEndpoint` y `GuestModeApi`;
- `EndpointRefreshGate`, `PublicFeedPaging` y `ProfileFollowCountMapping`;
- `CollectionInviteQuery` y `CollectionMembershipExit`;
- `MessageMarkers`, `MessageSendHttpException` y `PendingMessagePermissionPolicy`;
- las excepciones tipadas y los modelos de vídeo.

## Pendiente

Irá en la próxima APK; la 207 no lo contiene.

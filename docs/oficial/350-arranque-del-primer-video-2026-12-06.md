# Arranque del primer vídeo

6 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Problema

El propietario informó de que los vídeos tardan en empezar, sobre todo el primero.

## Mediciones

Peticiones ligeras, sin datos de usuario, desde un equipo de Colombia.

- **Ruta pública:** el Funnel se resolvió por DNS público, como hace la app, y no por la red
  Tailscale del equipo.
- **Servidor:** el servidor respondió en 1,4 ms (`server-timing`) y sirve 1 MiB de vídeo en unos
  30 ms en caliente, así que el tiempo se va en la red.

| Tramo | En frío | En caliente |
|---|---|---|
| Servidor por Funnel (`/ready`) | 1,06 s (TLS ~0,67 s) | 0,22 s |
| Worker de medios (Cloudflare, raíz) | 0,57 s | 0,18–0,20 s |
| Worker → servidor (lectura de almacenamiento) | 0,75–2,05 s | 0,37 s |

Cloudflare atiende el Worker desde Río de Janeiro (`CF-Ray …-GIG`).

## Causas en la app

### Las lecturas esperaban a la renovación de sesión de arranque

- Al abrir la app se lanza una renovación forzada de la sesión, que retiene
  `localSessionRefreshMutex` durante toda la petición.
- Mientras tanto, cada lectura de medios esperaba al candado (`readySnapshot` →
  `getAccessTokenAwait`), y también cada petición a la API, incluida la lista de vídeos.
- Esto pasaba aunque el token guardado siguiera siendo válido durante horas.
- El servidor no invalida el token anterior al renovar: mantiene la misma sesión y solo emite un
  JWT nuevo (`/v1/auth/refresh`). Por eso es seguro usar el token vigente mientras la renovación
  sigue en curso.

### Conexiones y caché en frío justo al reproducir

- El primer vídeo abría desde cero las conexiones del reproductor al Worker y al Funnel, después
  de recibir la lista.
- El índice de la caché de disco (`SimpleCache`) se cargaba en el hilo de carga de ese mismo
  vídeo.

## Corrección

- **`LocalSessionRefreshPolicy`:** con un token que no caduca en los próximos 10 minutos, la
  petición no espera si:
  - hay una renovación en curso;
  - o hubo una validación en las últimas 12 horas;
  - o hubo un intento en el último minuto.
  Si el token está por caducar, o la sesión nunca se validó y no hay renovación en marcha, se
  espera como antes. La renovación forzada de arranque sigue igual.
- **`MediaNetworkWarmup`:** al abrir el feed de vídeos, en paralelo con la lista:
  - abre la caché de disco;
  - envía un `HEAD` a la raíz del Worker y otro a `/ready` del servidor por el cliente del
    reproductor;
  - no envía token, cookies ni direcciones de medios, y el Worker no contacta con el servidor;
  - se repite como mucho cada 4 minutos, porque OkHttp cierra las conexiones inactivas a los 5.

Ahorro estimado en el primer vídeo tras abrir la app: una renovación (0,2–1 s), más el TLS al
Worker (~0,4 s) y al Funnel (~0,6 s) cuando el vídeo ya estaba en caché.

## Pendiente de decisión

- **Tramo Worker → servidor:** queda el tramo de 0,37 s por lectura, porque cada lectura comprueba
  los permisos en el servidor antes de servir desde R2.
- **Ubicación de Cloudflare:** Cloudflare atiende desde Río de Janeiro y no desde Bogotá.
  - Un dominio propio en Cloudflare podría acercarlo, pero es una decisión de plan y coste del
    propietario.
  - No se ha cambiado nada en Cloudflare.

## Pruebas

Pruebas JVM en el árbol de pruebas local, con los cambios de los informes 350 y 351:

- **Paquetes:** `util`, `data.supabase`, `presentation.video`, `data.local.prefs` y
  `presentation.settings`; 489 pruebas.
- **Nuevas:** `LocalSessionRefreshPolicyTest` y `MediaNetworkWarmupTest`, sin fallos. Cubren:
  - no esperar con un token válido mientras se renueva;
  - esperar si caduca o nunca se validó;
  - precalentar solo rutas sin medios ni credenciales.
- **Fallos ajenos:** fallan 18 pruebas de caché de medios: `StorageReadAdmittedCacheTest`,
  `PlaybackCacheAdmissionTest`, `VideoCacheResourceKeysTest`, `FeedPlaybackCacheAdmissionTest` y
  `StorageReadHttpDataSourceTest`.
  - Exigen que la dirección del servidor sea `https`, y este árbol está configurado con
    `http://10.0.2.2:3010`.
  - Solo pasan si una prueba anterior deja configurada una dirección `https`.
  - No dependen de estos cambios: prueban clases que no se modificaron.
  - En el informe 349 se atribuyeron a Windows; la causa real es esta configuración.
  - Pasan en el CI de Linux.

La comprobación en el emulador de la candidata 212 está en el [informe 352](352-candidata-212-2026-12-07.md).

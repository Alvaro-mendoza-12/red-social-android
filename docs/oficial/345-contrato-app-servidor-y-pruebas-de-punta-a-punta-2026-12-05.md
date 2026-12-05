# Contrato entre la app y el servidor, y pruebas de punta a punta

5 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Objetivo

Comprobar que todo lo que la app Android pide al servidor tiene quien lo atienda, y que las
funciones del servidor funcionan de principio a fin. Todo se hace sobre una réplica aislada en
`127.0.0.1`, nunca en producción.

## Herramientas nuevas

- **`tools/loadtest/isolated-replica.mjs`:** arranca una réplica con PostgreSQL 17 efímero,
  pasarela de tiempo real, API y señalización, en puertos libres y con secretos nuevos.
- **`tools/loadtest/run-android-route-contract-check.mjs`:**
  - extrae cada llamada `/v1/...` escrita en el código Android;
  - la envía a la réplica con una sesión válida;
  - falla si la API responde con su «ruta no encontrada» genérica, con `PGRST202` (función
    inexistente) o con una tabla compatible desconocida.
  - Las excepciones revisadas a mano, cada una con su motivo, están en
    `tools/loadtest/android-route-contract-exceptions.json`. Si una deja de hacer falta, se
    informa como obsoleta.
- **`tools/loadtest/run-api-e2e-suite.mjs`:** ejecuta sobre la réplica los guiones
  `verify-*.js` de la API. Omite, con su motivo, los que necesitan Google Play, SMTP, antivirus,
  Supabase o el host público.

## Resultados

### Rutas HTTP

- 539 llamadas distintas en la app: 516 con ruta comprobada al enviarlas y 23 revisadas a mano.
- De las 516, 13 se casan por patrón con las rutas del código del servidor. En ellas el
  parámetro es una palabra fija (`groups`, `presentation`) y la prueba con un identificador no
  basta.
- Las 23 revisadas son:
  - ramas heredadas de Supabase que no se ejecutan con el servidor Ubuntu: reacciones de momentos
    y votos de retos;
  - constantes de prefijo de almacenamiento que no son peticiones;
  - rutas que el servidor registra desde listas: membresía de grupos y comunidades, acciones de
    recuperación de cuentas y música del perfil.
- **Ninguna función que use la app con el servidor Ubuntu se queda sin ruta.**

### Eventos en tiempo real

- Llamadas, salas de voz y directos usan 30 eventos de envío y 54 de escucha.
- Todos existen en la señalización y en la pasarela de tiempo real.

### Pruebas de punta a punta

La réplica reproduce ahora la disposición de producción, comprobada en el servidor con consultas
de solo lectura:

- base `conectate_fallback`;
- la API entra con el rol restringido `novvin_api`;
- el administrador instala las operaciones 10, 15, 20, 22 y 16;
- arrancan también el servicio de IA propio y la señalización.

Antes la réplica usaba un superusuario sin la operación 16, y borrar la cuenta propia daba un
error 500 que en producción no ocurre: allí el esquema `novvin_import_mutation` existe, con sus
10 funciones.

Resultado: **34 de 34 guiones ejecutados aprueban**; 34 no se ejecutan, cada uno con su motivo
(ver abajo). Evidencia en `D:/Novvin-Entregas/evidencias/2026-12-05-contrato-app-servidor/`:
`e2e-report.json` y `route-contract-report.json`.

Cubren, entre otras cosas:

- registro, inicio y renovación de sesión;
- doble factor, códigos de recuperación y restablecimiento de contraseña;
- cuentas migradas, revocación de dispositivos web y borrado de cuentas por administración;
- comunidades (canales, roles, perfiles y eventos);
- salas de voz (escenario, subtítulos y código de sala) y voz en grupo;
- directos (audio, moderación y repeticiones);
- remezclas de publicaciones, búsqueda semántica y resúmenes de hilos con la IA;
- colecciones, historial, «Ver más tarde» y búsqueda de vídeos;
- botellas anónimas, avisos del sistema y algoritmo.

**Guiones corregidos** porque se habían quedado atrás respecto al servidor actual:

- **Nombres de prueba largos:** el servidor exige nombres de 2 a 20 caracteres; se acortan en
  siete guiones.
- **Errores de inicio de sesión:** el servidor responde siempre `INVALID_CREDENTIALS` para no
  revelar si un correo existe. Lo hace incluso con un hash ficticio de igual coste. Se adaptan
  los guiones de alta con foto y de cuentas migradas.
- **Token sin sesión:** el borrado por administración firmaba un token sin sesión (`sid`), que
  la API ya rechaza; ahora crea una sesión real.

**No ejecutados**, cada uno con su motivo en `run-api-e2e-suite.mjs`:

- **Servicios externos:** Google Play, SMTP, antivirus, Supabase, el host público, LiveKit y
  ffmpeg no están en este equipo.
- **Entornos con nombre fijo:** los que solo aceptan su propio entorno de auditoría. Esa guarda
  protege datos reales y no se salta.
- **Comprobaciones de servidor poblado:** las lecturas pensadas para producción.
- **Tres con una causa ya identificada:**
  - Los regalos: el guion escribe el saldo directamente y la API exige además lotes de monedas
    coherentes, así que responde `COIN_LEDGER_INCONSISTENT`.
  - Los cumpleaños: la API completa el aviso del día al arrancar, antes de que exista la cuenta
    de prueba.
  - La privacidad de medios: prueba las rutas sin el control de lectura. Producción tiene
    `STORAGE_READ_ENFORCE=true` y ese control tiene sus propias pruebas.

## Correcciones

- **Hashtags:** `HashtagRepository` tenía cuatro consultas, ninguna usada por una pantalla:
  - buscar etiquetas;
  - tendencias;
  - publicaciones por etiqueta;
  - vídeos por etiqueta.

  Las cuatro llamaban a funciones que el servidor no tiene. Se retiran, junto con el cliente
  HTTP, las conversiones JSON y dos dependencias del constructor. La búsqueda de la app usa la
  búsqueda semántica del servidor.
- **Mensajes de llamada:** el historial importado escribe «Duración: 01:05». La app solo
  reconocía la palabra en minúsculas, así que mostraba el texto tal cual en vez de «1 min 5 s».
  Ahora la reconoce sin distinguir mayúsculas ni tilde. Lo cubre `CallMessageUiTest`.
- **Burbuja del directo:** al arrastrarla fuera de la pantalla se perdía la forma de volver al
  directo o de cerrarlo. Ahora se queda siempre entera dentro de la ventana
  (`clampedLiveBubbleOffset`), también al girar el teléfono. Lo cubre `LiveBubbleOffsetTest`.

## Pruebas Android

Árbol limpio, Gradle sin conexión:

- `data.repository` y `presentation.live` completos: **1.013 pruebas, 0 fallos**. Incluyen
  `LiveBubbleOffsetTest` y `HashtagExtractionTest`.
- `CallMessageUiTest`: 3 pruebas, 0 fallos (compilado con el `HashtagRepository` reducido).

## Pendiente

- Estas correcciones irán en la siguiente candidata. La 208 no las contiene.
- No se ha hecho un ensayo en dispositivo de estos cambios.

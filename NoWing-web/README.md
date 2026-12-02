# Novvin Web (`NoWing-web`)

Cliente web adaptable de Novvin, conectado a la misma API Ubuntu y a los mismos canales de tiempo real que Android. La carpeta sustituye a `Conectate-web`; no se conserva esa carpeta eliminada.

## Desarrollo

Node 24, `npm ci --legacy-peer-deps`, `npm run dev`. Para compilar: `npm run build`; pruebas: `npm test -- --ci --runInBand`.

Variables públicas: `VITE_FALLBACK_API_URL` (origen HTTPS del servidor), `VITE_BACKEND_DISCOVERY_PUBLIC_KEY` (clave pública de descubrimiento). La web no debe recibir claves JWT, contraseñas de PostgreSQL ni claves administrativas. La autenticación funciona con contraseña o QR aprobado desde Android. Las cuentas y los permisos se comprueban en el servidor.

`/explore/videos` permite entrar como invitado para leer videos, publicaciones, momentos y perfiles públicos. Usa la identidad de invitado del servidor, con el token solo en memoria y archivos autorizados para esa identidad. No crea una cuenta ni permite enviar mensajes o modificar contenido; al iniciar sesión se descartan sus credenciales y sus recursos de multimedia.

## Entrada web y despliegue

El dominio [novvinapp.com](https://novvinapp.com/) sirve las páginas públicas. En la [comprobación 313](../docs/oficial/313-entrega-android-203-y-operacion-2026-12-01.md), `/videos`, `/privacidad` y `/eliminar-cuenta` devolvieron 200 en el dominio de marca. `/login` redirigió con 302 al origen HTTPS de Ubuntu. Comprueba el inicio de sesión real y la conservación del destino al validar el despliegue.

[La operación 257](../docs/oficial/257-auditoria-produccion-y-entrada-web-2026-11-27.md) documenta la preparación de Firebase Hosting y la resolución del ingreso público. La configuración de Vercel permanece en el repositorio para su entorno. Verifica el proveedor, el destino DNS y el origen efectivo antes de publicar. La opción `npm run deploy:production` publica en Vercel.

## Contenido público y búsqueda

Las páginas informativas se generan sin JavaScript de aplicación. Si cambias contenido público, ejecuta `npm run seo:config`, `npm run build` y `npm run test:node`. `npm run check:production-seo` comprueba el despliegue real. `node scripts/submit-indexnow.mjs /ruta --dry-run` prepara un aviso. `--submit` corresponde a una URL ya publicada y un envío autorizado.

El catálogo de Juegos de mesa comparte reglas y rival local con Android. Los archivos y recorridos verificados se registran en [la revisión 312](../docs/oficial/312-niveles-y-acceso-a-juegos-de-mesa-2026-11-30.md). Consulta el estado del servidor y prueba una sala autenticada para validar las partidas en línea.

## Momentos

Seleccionar una foto JPG, PNG o WEBP, o un video MP4, abre el editor sin publicarlo (hasta 35 MB, según la política del servidor). El botón «Publicar momento» confirma la descripción, audiencia, duración, texto y música. El catálogo de comunidad muestra pistas aprobadas y autorizadas para reutilización; se puede recorrer la canción completa para elegir el inicio del fragmento. También se puede usar audio del dispositivo. Las fotos duran seis segundos y los videos respetan su duración hasta veinticinco segundos.

El visor usa el fragmento compatible que devuelve el servidor, sincroniza la música y pausa el audio y el video al mantener pulsado, escribir una respuesta, pausar o cambiar de pestaña. Los videos con audio ya mezclado desde Android no reproducen una segunda pista. El navegador puede exigir tocar «Audio ON» o «Reproducir» para permitir sonido.

El editor permite texto y presentación musical de tarjeta, etiqueta o solo audio. La comparación completa con todas las herramientas creativas de Android sigue pendiente; no incluye un editor de letras sincronizadas ni composición avanzada de video. La publicación requiere conexión y conserva el borrador abierto si falla; no es una cola persistente de publicaciones.

## Verificación

La compilación y las pruebas de código no prueban por sí solas cada acción de la aplicación. El informe de este trabajo enumera por separado las pruebas de navegador, sincronización, archivos y llamadas. El navegador necesita HTTPS y permiso del usuario para cámara, micrófono y notificaciones. No se garantiza una latencia de cero ni ejecución de tareas con el navegador cerrado.

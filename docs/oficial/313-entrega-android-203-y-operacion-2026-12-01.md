# 313 — Entrega Android 203 y corrección del borrado administrativo

Comprobaciones del 30 de noviembre y 1 de diciembre de 2026, hora de Bogotá.

## Entrega Android

El AAB firmado **9.2.10 (203)** y sus dos APK se generaron a partir de `3044440ac2d972726fe63293429ec1b270627bc9`. Al publicarse, ese commit quedó en `main` y `feature/live-gifts`. El manifiesto compilado identifica `conectate.com`, `minSdk 24` y `targetSdk 36`. Se comprobaron la firma de carga, Bundletool, la alineación de 16 KiB, R8 y los presupuestos del AAB. Android 16 arrancó la APK firmada tres veces sin cierres ni ANR durante el ensayo. Los binarios se guardan en la entrega externa `2026-11-30-candidata-203-juegos`.

| Archivo | Bytes | SHA-256 |
| --- | ---: | --- |
| Novvin-9.2.10-203-3044440a.aab | 125463845 | `05d1b7bd0a1dea083de8cb0c6a096a728b5a568dba12430f22fc168082cc6550` |
| Novvin-9.2.10-203-3044440a-arm64-v8a.apk | 87685162 | `26fe07472410337993958c8a27861b9f314039de190d42a6b836c785d76a1148` |
| Novvin-9.2.10-203-3044440a-universal.apk | 214015015 | `940f043d6e9e7cecf35fa771e1abebd2b6931900a2144657a4db64fc80df7034` |

La entrega incluye [los tres niveles y el nuevo acceso a Juegos de mesa](312-niveles-y-acceso-a-juegos-de-mesa-2026-11-30.md), [la protección de las sesiones web al cambiar de cuenta](310-sesiones-web-y-cambio-de-cuenta-en-android-2026-11-30.md) y [los enlaces legales de marca en Android](311-enlaces-legales-en-el-dominio-de-novvin-2026-11-30.md). Pasaron 69 casos de motor, interfaz y salas de mesa. En Android WebView una jugada de ajedrez terminó en segundo plano y en otra ejecución se usó el cálculo de respaldo. El ensayo de WebView utilizó los mismos recursos y la misma política de contenido del paquete. Los recorridos autenticados en dispositivos físicos y la aceptación desde Play se siguen por separado.

## Google Play y rutas públicas

En la consulta del 1 de diciembre, Play Console mostraba **9.2.9 (202)** en producción y la 203 pendiente de envío. El rechazo previo de privacidad ya no aparecía. El enlace de privacidad guardado en la ficha apuntaba al dominio de Ubuntu y respondía 200. La 203 usa el dominio de marca para [privacidad](https://novvinapp.com/privacidad) y [solicitud de eliminación](https://novvinapp.com/eliminar-cuenta). Ambos enlaces públicos respondieron 200 sin sesión. Play Console requiere revisar la declaración de ubicación, con plazo mostrado del **28 de enero de 2027**. La 203 declara ubicación aproximada y precisa en primer plano para funciones como compartir ubicación y explorar por proximidad. [Permisos de ubicación de Google Play](https://support.google.com/googleplay/android-developer/answer/17033915)

`novvinapp.com` respondió 200 en la portada, `/videos` y `/.well-known/assetlinks.json`. `/login` respondió 302 y la página de destino en Ubuntu respondió 200. Ese GET verifica el acceso a la pantalla y su redirección. Las operaciones con una sesión real requieren su propia prueba.

## Incidente del borrado administrativo

Ubuntu registró cuatro ocurrencias de `HARD_DELETE_STORAGE_PATH_OUTSIDE_ROOT`. El módulo activo descartaba la ruta válida de un objeto escaneado porque esperaba la ruta del archivo legado. La corrección `d6a2e390`, presente en las ramas estables, usa la revisión almacenada para resolver la ruta exacta del objeto y conserva la comprobación de que esa ruta sea la esperada dentro de la raíz de almacenamiento.

La imagen activa anterior reprodujo el fallo en un contenedor aislado. La versión corregida completó las pruebas con cuentas y archivos ficticios, incluido el retorno de archivos al estado previo cuando se interrumpe la transacción. Se desplegó el ajuste de un módulo sobre la imagen que ya corría, conservando las demás integraciones. La nueva imagen `novvin-api:admin-delete-d6a2e390-20261201` quedó saludable y se mantuvieron las 26 capacidades de `/ready` y los contenedores de los demás servicios. La verificación no modificó cuentas reales. El arreglo ya beneficia a los clientes instalados.

El marcador compuesto de `/ready` sigue informando `novvin-api-review136`. Para identificar este ajuste se comprobó la imagen del contenedor y el SHA-256 `b1284ae35950bb9a7e29d019337ecc1f637e8408b59b20958cf44486c0712cd5` de `src/admin-moderation-routes.js`. Antes de activar se conservaron el selector de imagen y el archivo anterior del host. La recuperación operativa se describe en el [runbook de Ubuntu](06-operaciones-runbook.md#diagnosticar-borrado-de-cuentas-suspendidas).

La revisión integral, la restauración completa del host y la capacidad sostenida a gran escala siguen abiertas. Los controles públicos observados describen disponibilidad puntual.

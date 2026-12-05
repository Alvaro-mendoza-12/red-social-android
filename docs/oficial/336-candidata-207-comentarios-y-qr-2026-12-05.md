# Candidata 207 (9.2.14): comentarios y confirmación del QR

5 de diciembre de 2026. La revisión móvil integral sigue abierta. El propietario pidió preparar
esta candidata.

## Contenido

La 207 se compiló desde `b610f92c`. Respecto a la 206 (`e11dff4d`) solo añade dos cambios de
la app:

- **`f73fef9d`:** comentarios compactos, que muestran a quién responde cada respuesta.
  [Informe 333](333-comentarios-compactos-y-respuesta-visible-2026-12-05.md)
- **`98222381`:** confirmación obligatoria antes de vincular Novvin Web desde un QR.
  [Informe 334](334-confirmacion-al-vincular-web-por-qr-2026-12-05.md)

El commit de versión solo cambia `versionCode` a 207 y `versionName` a 9.2.14.

## Compilación y verificación

- **Fuente:** se cotejaron con Git los 2191 archivos de entrada de la extracción.
- **Compilación:** sin conexión, con el mismo procedimiento y la misma configuración local de
  firma que la 206.
- **Pruebas en la variante de publicación:**
  - suites: `conectate.com.presentation.auth.*` y `PostCommentWindowTest`;
  - resultado: **131 pruebas en 16 clases, 0 fallos**.
- **Firma:** las dos APK y el AAB llevan el certificado de referencia (SHA-256 `623CDB12…036D84D`).
- **Identidad:** `conectate.com`, versión 207 / 9.2.14, `targetSdk` 36 y `minSdk` 24.
- **Manifiesto:** sin depuración, sin modo de prueba y sin tráfico en claro.
- **Validación del AAB:** pasa `bundletool validate`.
- **Alineación:** ZIP y páginas de 16 KiB en las 14 bibliotecas nativas de 64 bits.
- **R8:** sin componentes renombrados ni clases críticas ausentes.
- **Presupuesto de rendimiento:**
  - AAB de 119,67 MiB, frente a un límite de 200 MiB;
  - descarga máxima por dispositivo de 56,76 MiB, frente a 100 MiB.

[Huellas y resultados](../quality/evidence/336-candidata-207.json)

| Paquete | MiB | SHA-256 |
|---|---:|---|
| `Novvin-9.2.14-207-b610f92c-universal.apk` | 204,1 | `2cba9f2d34bce03db703c6826f63d11a034fa95e077c87be9c01384b36905d06` |
| `Novvin-9.2.14-207-b610f92c-arm64-v8a.apk` | 83,6 | `33deec69c781ba04c137edd58faa29b2f5c936372ffc55d0cf5c01097aff48ce` |
| `Novvin-9.2.14-207-b610f92c.aab` | 119,7 | `1985c0c75a8c8c8b54fcb3536874c5c0e0b1a40db947859678073e9e1135ae86` |

Los paquetes están en `D:/Novvin-Entregas/evidencias/2026-12-05-candidata-207`.

## Ensayo en emulador

Se instaló la APK universal sobre la 206 en el mismo AVD Android en que la 206 se instaló
sobre la 205.

- Android conservó el identificador de la app y la fecha de primera instalación.
- Hubo tres arranques en frío, de 1759, 877 y 810 ms.
- No se registraron cierres ni ANR de Novvin.
- La portada se mostró correctamente.

## No verificado

- **El recorrido del QR en un dispositivo.** El emulador no tiene ninguna cuenta con sesión
  iniciada. Para probarlo hace falta una cuenta real de Novvin en el teléfono: abrir Novvin
  Web en un ordenador, escanear su QR y comprobar tres cosas:
  - que aparecen el dispositivo, el estado y la caducidad, con «Rechazar» y «Aprobar acceso»;
  - que el navegador solo entra después de pulsar «Aprobar acceso»;
  - que «Rechazar» deja el navegador sin sesión.
- **Comentarios con la versión de publicación.** Los comentarios compactos pasaron 7 de 7
  pruebas instrumentadas en una compilación de depuración, no en esta APK firmada.
- **Google Play:** sigue publicada la 203. La 206 no llegó a enviarse porque la cuenta de
  servicio recibe un 403 al validar. La 207 sustituye a la 206 como candidata, y su envío
  necesita una sesión de Play Console con permiso.

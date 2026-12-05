# Confirmación al vincular Novvin Web por QR

5 de diciembre de 2026. La revisión móvil integral sigue abierta. El propietario aprobó este
cambio de seguridad.

## Riesgo corregido

Al escanear desde la app el QR de Novvin Web, la vinculación se aprobaba sola. En
`WebLoginScannerScreen` el escaneo llamaba a `submitPayload(contents, linkAfterScan = true)`,
y `WebLoginScannerViewModel` ejecutaba `approvePairing()` en cuanto el servidor devolvía
`pending`. La app no mostraba qué navegador se vinculaba ni pedía confirmación. Así, un tercero
podía convencer a alguien de escanear su propio QR («escanea para recibir monedas») y dejar su
navegador con la sesión de esa cuenta (*QRLjacking*). El enlace profundo `conectate://web-login`
no tenía este problema: ya pedía un toque en «Aprobar acceso».

## Cambio

- **Nunca se aprueba sola.** Una vinculación `pending` muestra siempre la tarjeta con
  «Dispositivo», «Estado» y «Expira» y los botones «Rechazar» y «Aprobar acceso», también
  justo después de escanear. Sobre los botones aparece el aviso: «Aprueba solo si este
  navegador es tuyo y lo tienes delante. Si alguien te pidió escanear este QR, recházalo.»
- **Después de «Aprobar acceso»** se conserva el comportamiento anterior: la app espera a que
  el navegador termine de vincularse y vuelve atrás con «Dispositivo vinculado».
- **Al escanear una vinculación que esta cuenta ya había aprobado,** la app sigue esperando
  ese final sin pedir nada más.
- **Reglas en funciones puras** de `WebPairingApprovalPolicy.kt`:
  - `webPairingShowsApprovalChoice`;
  - `webPairingShowsStatusCard`;
  - `webPairingContinuesAfterScan`.

## Pruebas

- **JVM:** `./gradlew :app:testDebugUnitTest --tests "conectate.com.presentation.auth.*"` en un
  árbol limpio creado desde `main` (`f73fef9d`), con los archivos de prueba de la extracción
  de comentarios: **126 pruebas, 0 fallos**, en 15 clases.
  - Entran tres casos nuevos en `WebPairingApprovalPolicyTest`: una vinculación pendiente y
    escaneada espera al usuario; solo continúa sola una ya aprobada; las vinculaciones
    terminadas no ofrecen botones.
  - La compilación Kotlin de la app pasó dentro de la misma tarea.
- **No probado en dispositivo.** El recorrido real necesita una vinculación pendiente creada
  desde Novvin Web contra el servidor. Queda para el ensayo de la siguiente APK.

## Pendiente

Irá en la próxima APK; la 206 no lo contiene.

# Novvin

Red social con mensajería privada, grupos, comunidades, feed social, vídeos, momentos, llamadas,
salas de voz, directos y juegos de mesa.

- **Android (Google Play):** <https://play.google.com/store/apps/details?id=conectate.com>
- **Web:** <https://novvinapp.com>

El estado real, verificado y con lo pendiente, está en
**[docs/oficial/00-contexto-y-estado.md](docs/oficial/00-contexto-y-estado.md)**. El índice de la
documentación está en [docs/oficial/README.md](docs/oficial/README.md).

## Componentes

| Carpeta | Qué contiene |
| --- | --- |
| `app/` | App Android: Kotlin, Jetpack Compose, Hilt, Room y Media3. MVVM. |
| `NoWing-web/` | Cliente web: React y Vite. Portada en Firebase Hosting; la aplicación se sirve desde Ubuntu. |
| `infrastructure/local-fallback/` | Servidor propio en Ubuntu (Docker Compose): API Node.js (`api/`), PostgreSQL con PgBouncer, Redis, pasarela de tiempo real, antivirus de almacenamiento y encuestas, vista previa de Office, asistente y proxy `edge`. |
| `signaling-server/` | Señalización WebRTC para llamadas, salas de voz y directos. |
| `tools/` | CI, auditorías, pruebas de carga y verificación de entregas. |
| `docs/` | Documentación oficial (`docs/oficial`), requisitos de producto (`docs/product`) y gobierno de la empresa (`docs/empresa`). |

## Compilar y probar

Requisitos: Android Studio con AGP 8.13.2 y JDK 17–21 (JDK 22 o superior se rechaza a
propósito). Para el servidor, Ubuntu con Docker Compose.

```bash
./gradlew installDebug                 # instala la app de depuración
./gradlew :app:qualityGateDebug        # pruebas unitarias y lint, como en el CI
```

```powershell
.\tools\quality_gate.ps1               # puerta de calidad local
```

La app necesita un `secrets.properties` local (no se versiona) con el origen del servidor:

```properties
FALLBACK_API_URL=https://tu-servidor.example
```

### Servidor y capacidad

```bash
# Prueba pública de solo lectura contra producción
node tools/loadtest/public-production-smoke.mjs

# Réplica aislada en 127.0.0.1 con PostgreSQL efímero: carga, picos, resistencia, caos y seguridad.
# NOVVIN_PG_STAT_STATEMENTS=1 añade al informe las consultas más costosas.
node tools/loadtest/run-isolated-capacity-suite.mjs
```

Las pruebas de carga y de ataque se ejecutan solo sobre la réplica, nunca contra producción.

### Entrega Android

```bash
./gradlew :app:bundleRelease
python tools/verify_android_release.py app/build/outputs/bundle/release/app-release.aab --expected-cert-sha256 "$NOVVIN_UPLOAD_CERT_SHA256"
python tools/verify_android_page_size.py app/build/outputs/bundle/release/app-release.aab
python tools/performance_budget_check.py --artifacts app/build/outputs/bundle/release/app-release.aab --budgets tools/perf_budgets.json
```

## CI

- **`.github/workflows/android-ci.yml`:**
  - `qualityGateDebug`;
  - auditoría SQL de seguridad sobre `sql/release-manifest.txt`;
  - firma, alineación de 16 KiB y presupuestos de tamaño;
  - contratos de API y realtime.
- **`.github/workflows/service-ci.yml`:** pruebas de API, señalización, realtime, chatbot y web,
  y transacciones sobre PostgreSQL.
  - La auditoría de dependencias usa `tools/ci/npm-audit-gate.mjs`, que solo admite excepciones
    revisadas y con caducidad.
- **`.github/workflows/android-production-release.yml`:** publicación manual protegida con la
  clave de Play.

## Seguridad

- Sesiones con JWT firmado por el servidor; las sesiones web se revocan desde la app.
- La vinculación web por QR exige confirmación explícita en el teléfono.
- No se versionan `secrets.properties`, `.env` ni claves.

## Contacto

[administracion@novvinapp.com](mailto:administracion@novvinapp.com). Proyecto privado y
confidencial.

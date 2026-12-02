# Novvin — Red social móvil

Empieza por [la documentación oficial](docs/oficial/README.md) y [el estado por plataforma](docs/oficial/00-contexto-y-estado.md). La [entrega Android 9.2.10 (203)](docs/oficial/313-entrega-android-203-y-operacion-2026-12-01.md) identifica los binarios firmados, sus huellas y la versión observada en Google Play. La [revisión móvil](docs/oficial/101-mobile-inicio-cuentas-y-comentarios-2026-10-31.md) sigue abierta.

Novvin usa Kotlin y Jetpack Compose en Android, React y Vite en la web y un servidor propio Ubuntu para autenticación, PostgreSQL, almacenamiento, señalización y tiempo real. Consulta [arquitectura](docs/oficial/01-arquitectura.md) y el [runbook de Ubuntu](docs/oficial/06-operaciones-runbook.md). Los informes fechados conservan las comprobaciones de su versión.

Las correcciones estables se publican en `main` y `feature/live-gifts` con árboles iguales. La rama `correciones` pertenece al otro trabajo y los rediseños experimentales se rigen por los acuerdos del proyecto.

## Probar Novvin

- **Android (Google Play):** <https://play.google.com/store/apps/details?id=conectate.com>
- **Web:** <https://novvinapp.com>

Novvin está en beta pública. Las pruebas y comentarios honestos de usuarios reales ayudan a priorizar mejoras; no se solicitan pagos para empezar.

## 📱 Características

- ✅ **Acceso** con correo, cuentas guardadas, recuperación, 2FA y exploración como invitado
- 💬 **Mensajería en tiempo real** (texto, imágenes, videos, audio)
- 🎥 **Feed de videos** con likes y comentarios
- 👤 **Perfiles de usuario** personalizables
- 🎤 **Salas de voz y llamadas** (WebRTC y Socket.IO)
- 🎮 **Juegos de mesa** con partidas locales, con Novvin o en línea cuando hay acceso
- 🔔 **Notificaciones push** en tiempo real

## 🏗️ Arquitectura

- **Patrón**: MVVM (Model-View-ViewModel)
- **UI**: Jetpack Compose
- **Navegación**: Jetpack Navigation Compose
- **Inyección de Dependencias**: Hilt
- **Backend principal**: Ubuntu local/server (`infrastructure/local-fallback`) con Auth, Postgres, storage, realtime, signaling y proxy edge.
- **Compatibilidad de datos**: adaptadores para importar identidades y datos anteriores; no son otro backend de producción.
- **Comunicación de Voz**: WebRTC Native SDK + Custom Node.js Signaling

## 🚀 Configuración Inicial

### Prerequisites

1. **Android Studio** compatible con Android Gradle Plugin 8.13.2
2. **JDK 17–21** para ejecutar Gradle (el bytecode Java/Kotlin sigue dirigido a 17). JDK 22 o superior falla de forma explícita para evitar builds incompatibles.
3. **VM/servidor Ubuntu** con Docker y Docker Compose para backend principal.

### Paso 1: Clonar el Proyecto

Clona el repositorio y abre su carpeta en Android Studio. Los worktrees locales comparten el caché habitual de Gradle.

### Paso 2: Configurar Ubuntu como backend principal

1. Entra a la VM/servidor Ubuntu.
2. Copia `infrastructure/local-fallback`.
3. Configura `.env` con `POSTGRES_PASSWORD`, `JWT_SECRET`, `ADMIN_SYNC_TOKEN` y `PUBLIC_BASE_URL`.
4. Levanta servicios con Docker Compose.
5. En Android configura `secrets.properties`:

```properties
FALLBACK_API_URL=https://tu-servidor-ubuntu.example
```

Consulta el [runbook del servidor Ubuntu](docs/oficial/06-operaciones-runbook.md).

### Paso 3: Configurar la señalización de voz

El despliegue Ubuntu integra señalización, realtime y TURN. Android resuelve el origen mediante `RuntimeBackendEndpoint` y `SignalingConfig`; configura el backend y sus credenciales de TURN siguiendo el [runbook oficial](docs/oficial/06-operaciones-runbook.md). Las instrucciones históricas de levantar un servidor separado con un túnel temporal no describen el despliegue actual.

### Paso 4: Sync de Gradle

1. Abrir el proyecto en Android Studio
2. Esperar a que se sincronicen las dependencias de Gradle
3. Si hay errores, ejecutar `File > Invalidate Caches / Restart`

### Paso 5: Ejecutar la Aplicación

```bash
# Conectar un dispositivo Android o iniciar un emulador
# Luego ejecutar desde Android Studio o usar:
./gradlew installDebug
```

### CI en GitHub Actions

El proyecto incluye pipeline en `.github/workflows/android-ci.yml` con:

- `quality-gate`: ejecuta `:app:qualityGateDebug` (`testDebugUnitTest` + `lintDebug`)
- `quality-gate`: corre auditoría SQL de seguridad sobre `sql/release-manifest.txt` y publica reportes
- `release-smoke`: genera una clave efímera, valida `assembleRelease`/`bundleRelease` y comprueba criptográficamente la firma en cada push
- `release-smoke`: rechaza AAB sin alineación ZIP de 16 KiB o con bibliotecas ELF de 64 bits incompatibles
- `release-smoke`: calcula con `bundletool` la descarga máxima real por dispositivo y valida budgets de AAB/DEX/native comprimidos
- `android-production-release.yml`: workflow manual protegido que exige la clave original de Play, fija la huella del certificado y publica un candidato verificable
- Workflow adicional `.github/workflows/android-instrumented-smoke.yml`:
  - smoke test instrumentado en emulador (`connectedDebugAndroidTest`)
  - ejecución manual (`workflow_dispatch`) y semanal (lunes)

### Quality Gate local

```powershell
.\tools\quality_gate.ps1
```

```bash
./tools/quality_gate.sh
```

### Auditoría SQL de seguridad (local)

```bash
python tools/security_sql_audit.py --root . --manifest sql/release-manifest.txt --baseline tools/security_audit_baseline.json --report build/reports/security/sql_security_audit.md --json build/reports/security/sql_security_audit.json --fail-threshold HIGH
```

Inventario histórico opcional del árbol SQL completo:

```bash
python tools/security_sql_audit.py --root . --report build/reports/security/sql_security_inventory.md --json build/reports/security/sql_security_inventory.json --fail-threshold HIGH
```

### Performance budgets release (local)

```bash
./gradlew :app:bundleRelease
python tools/verify_android_release.py app/build/outputs/bundle/release/app-release.aab --expected-cert-sha256 "$NOVVIN_UPLOAD_CERT_SHA256"
python tools/verify_android_page_size.py app/build/outputs/bundle/release/app-release.aab
python tools/performance_budget_check.py --artifacts app/build/outputs/bundle/release/app-release.aab --budgets tools/perf_budgets.json --report build/reports/perf/performance_budget_report.md --json build/reports/perf/performance_budget_report.json
```

Documentación adicional:
- `docs/TEAM_HANDOFF_UBUNTU_2026.md`
- `docs/CONECTATE_UBUNTU_OFFICIAL_RUNBOOK_2026.md`
- `docs/UBUNTU_PRODUCTION_READINESS.md`
- `docs/SECURITY_AUDIT_CHECKLIST_2026.md`
- `docs/PERFORMANCE_BUDGETS_2026.md`

Para que funcione en tu repositorio remoto con Ubuntu primario, configura estos secretos/variables segun tu pipeline:

```
FALLBACK_API_URL
LOCAL_FALLBACK_API_URL
VITE_FALLBACK_API_URL
```

## 📁 Estructura del Proyecto

```
app/src/main/java/conectate/com/
├── SocialApp.kt                    # Aplicación Hilt
├── MainActivity.kt                 # Activity principal
├── di/                             # Módulos de inyección de dependencias
│   └── AppModule.kt
├── data/
│   ├── model/                      # Modelos de datos
│   │   ├── User.kt
│   │   ├── Message.kt
│   │   ├── Video.kt
│   │   └── ...
│   └── repository/                 # Repositorios
│       ├── AuthRepository.kt
│       ├── UserRepository.kt
│       ├── MessageRepository.kt
│       └── VideoRepository.kt
├── presentation/
│   ├── theme/                      # Tema de Compose
│   ├── navigation/                 # Navegación
│   ├── auth/                       # Pantallas de autenticación
│   ├── messages/                   # Pantallas de mensajería
│   ├── videos/                     # Pantallas de videos
│   ├── profile/                    # Pantallas de perfil
│   └── voicerooms/                 # Pantallas de salas de voz
├── service/
└── util/
    └── Constants.kt                # Constantes de la app
```

## 🔐 Seguridad (Ubuntu principal)

El contrato actual de seguridad se apoya en Ubuntu:

- JWT local firmado con `JWT_SECRET`.
- Login web por QR con pairings temporales.
- Sesiones web revocables desde la APK movil.
- Storage servido por Ubuntu y proxy `edge`.
- Supabase solo se habilita con `LEGACY_SUPABASE_IMPORT_ENABLED=true` durante migraciones puntuales.

No comitees `secrets.properties`, `.env` ni llaves de migracion.

### Storage (Ubuntu)

El storage de produccion se sirve desde `conectate-fallback-storage` y las rutas compatibles `/storage/v1/object/...`.

## Tecnologías

El [catálogo de versiones de Gradle](gradle/libs.versions.toml) y la [configuración de Android](app/build.gradle.kts) definen Kotlin, Compose, Hilt y los SDK. El [manifiesto de dependencias web](NoWing-web/package.json) define el cliente React y Vite. Las imágenes y servicios propios se configuran en [Docker Compose](infrastructure/local-fallback/docker-compose.yml).

## Estado y verificación

- [Estado vigente por plataforma](docs/oficial/00-contexto-y-estado.md)
- [Pruebas, publicación y traspaso](docs/oficial/08-pruebas-release-handoff.md)
- [Guía de estructura del repositorio](docs/REPO_STRUCTURE_GUIDE_2026.md)
- [Guía de datos y almacenamiento](docs/oficial/05-datos-storage-backups.md)

## 📧 Contacto

Para consultas de soporte o administración, escribe a [administracion@novvinapp.com](mailto:administracion@novvinapp.com).

## 📄 Licencia

Este proyecto es privado y confidencial.

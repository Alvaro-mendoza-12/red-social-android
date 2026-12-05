# Excepción revisada del aviso de glob en el CI

5 de diciembre de 2026. La revisión integral sigue abierta. El propietario aprobó este cambio
del control de dependencias del CI.

## Problema

El CI «Web and service quality» falla desde `68554e99` (5 de diciembre, 12:32 UTC). La causa
es un aviso de seguridad publicado el 4 de diciembre, no el código:
[GHSA-c6wh-w8c3-cv3g](https://github.com/advisories/GHSA-c6wh-w8c3-cv3g). Según el aviso,
`glob` deja de aplicar un patrón `ignore` absoluto cuando la ruta raíz contiene llaves.

- Solo está corregido en glob 14.0.6 o posterior.
- Las dependencias afectadas exigen glob 7 o 10, que no tienen versión corregida. Forzar
  glob 14 rompe su API.

**Rutas por las que llega:**

- **API:**
  - `exceljs` (a través de archiver, archiver-utils, zip-stream, unzipper, fstream y
    rimraf 2). Solo se usa para escribir el XLSX de encuestas a partir de búferes en memoria.
  - `firebase-admin` → `google-gax` → `rimraf 5`.
  - Ninguno de estos llama a glob con patrones `ignore` absolutos controlados por un usuario.
- **Web:** solo a través de Jest, una herramienta de desarrollo que no se publica.
- **Otros servicios:** señalización, pasarela de tiempo real y chatbot no tienen avisos.

El «Android Quality Gate» también habría fallado: audita la API con
`--omit=dev --audit-level=low`.

## Cambio

- **`tools/ci/npm-audit-gate.mjs`:**
  - Ejecuta `npm audit --json`, con el mismo umbral que `npm audit --audit-level` y
    `--omit=dev` si se pide.
  - Recorre cada hallazgo hasta su aviso raíz.
  - Falla salvo que el aviso tenga en `tools/ci/npm-audit-exceptions.json` una excepción
    vigente que nombre el paquete por el que llega.
  - Sigue fallando ante un aviso nuevo, otra ruta hacia el mismo aviso o una excepción
    caducada.
- **`tools/ci/npm-audit-exceptions.json`:**
  - Contiene una única excepción, la de `GHSA-c6wh-w8c3-cv3g`.
  - Revisada el 5 de diciembre de 2026; **caduca el 31 de enero de 2027**.
  - Limitada a los paquetes de las rutas anteriores.
- **Workflows:** solo cambian los tres pasos que fallaban:
  - `service-ci.yml`: la matriz de servicios y la web, con `--level=moderate`.
  - `android-ci.yml`: la API en `backend-contracts`, con `--level=low --omit-dev`.

  Los otros tres pasos de `android-ci.yml` (web, tiempo real y señalización con
  `--omit=dev`) ya pasaban y siguen usando `npm audit`.

## Pruebas

Ejecuté la puerta localmente con el mismo umbral que usará el CI en cada directorio:

| Directorio | Umbral | Resultado |
|---|---|---|
| API | moderate | 6 hallazgos aceptados, 0 fallos |
| API | low, `--omit-dev` | 6 hallazgos aceptados, 0 fallos |
| Web | moderate | 18 hallazgos aceptados, 0 fallos |
| Señalización, tiempo real y chatbot | moderate | sin hallazgos |

Casos negativos:

- Con la excepción caducada, la puerta sale con código 1.
- Con un paquete fuera de `allowedPackages`, también sale con código 1.

Los dos workflows se analizan como YAML válido (`js-yaml`). La confirmación final es la
siguiente ejecución del CI en GitHub.

## Pendiente

- Antes del 31 de enero de 2027, revisar si `exceljs`, `google-gax` y Jest ya dependen de un
  glob corregido.
  - Si es así, borrar la excepción.
  - Si no, renovarla con una nueva revisión.
- La alternativa de fondo en la API es sustituir `exceljs` por otra forma de generar el XLSX.
  Esto no elimina la ruta de `firebase-admin`.

# Novvin — Documentación oficial

Empieza por **[00 — Contexto y estado actual](00-contexto-y-estado.md)**: recoge lo vigente al día
y lo que falta.

## Manuales

| Documento | Contenido |
| --- | --- |
| [01 — Arquitectura](01-arquitectura.md) | Componentes, flujos y dependencias entre Android, web y servidor |
| [02 — Android](02-android.md) | Estructura de la app, compilación, firma y entrega |
| [03 — Backend Ubuntu](03-backend-mini-pc.md) | API, base de datos, servicios y despliegue en Ubuntu |
| [04 — WebRTC](04-webrtc-llamadas-salas.md) | Llamadas, salas de voz, cámara, pantalla y TURN |
| [05 — Datos y almacenamiento](05-datos-storage-backups.md) | PostgreSQL, objetos, antivirus y copias de seguridad |
| [06 — Operación](06-operaciones-runbook.md) | Runbook de producción |
| [07 — Seguridad y legal](07-seguridad-legal.md) | Controles, privacidad y requisitos de tiendas |
| [08 — Pruebas y entrega](08-pruebas-release-handoff.md) | Pruebas, CI y procedimiento de entrega |

Los manuales 01–08 conservan su contenido técnico. Las referencias a informes antiguos aparecen
como «(archivado)». Si un dato de un manual no coincide con el estado vigente, manda el 00.

## Informes

- **Ubicación:** los informes vigentes están en esta carpeta, numerados (333–339 son los del
  5 de diciembre de 2026). Los nuevos continúan desde el **340**.
- **Contenido:** cada informe describe un cambio concreto, cómo se comprobó y qué queda sin
  comprobar.
- **Informes antiguos:** el historial está archivado en
  `D:/Novvin-Entregas/archivo-documentacion-2026-12-05/`. Ahí están los informes 001–332, las
  evidencias y los documentos fechados, con un manifiesto de huellas Git que permite comprobar
  cada archivo.
  - También siguen en el historial del repositorio; por ejemplo:
    `git show 521169d8:docs/oficial/328-…md`.

## Cobertura de la revisión

[review-coverage.json](review-coverage.json) registra qué archivos se han leído completos en cada
versión. Se actualiza solo con `tools/audit/update_review_coverage.py`, declarando únicamente los
archivos examinados de verdad. Cualquier cambio posterior invalida la lectura de ese archivo.

## Fuentes de requisitos

`docs/product/` y `Novvin_Auditoria_Ecosistema/` contienen los requisitos y sus fuentes, cuya
huella comprueba el CI (`tools/audit/check_requirement_traceability.py`). No se editan sin
actualizar esa matriz.

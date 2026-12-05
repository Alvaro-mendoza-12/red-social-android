# Preproducción: capacidad, seguridad y documentación al día

5 de diciembre de 2026. El propietario decidió:

- que las pruebas de saturación y de ataque se hagan sobre una réplica de preproducción y no
  contra producción;
- que la documentación antigua se archive fuera del repositorio y se reescriba.

## Réplica de preproducción

`tools/loadtest/run-isolated-capacity-suite.mjs` levanta solo en `127.0.0.1`:

- PostgreSQL 17 efímero, que se destruye al acabar;
- la API, la pasarela de tiempo real y la señalización de `521169d8`;
- 24 cuentas sintéticas con chats, grupos y publicaciones.

Nunca toca producción y se detiene sola si los errores, la latencia o la memoria se disparan.

El equipo de prueba es Windows con 16 núcleos y 15,8 GB, y la API usa un pool de 25 conexiones.
Las cifras sirven para comparar versiones; no son las de producción.

Nueva opción `NOVVIN_PG_STAT_STATEMENTS=1`:

- carga `pg_stat_statements` en el clúster efímero;
- reinicia las estadísticas al empezar la carga, sin contar la siembra de datos;
- añade al informe las 40 consultas más costosas (`databaseHotspots`).

## Resultados

| Etapa | Clientes | Peticiones/s | 5xx | p95 |
| --- | ---: | ---: | ---: | ---: |
| `ramp_10` | 10 | 122 | 0 | 268 ms |
| `ramp_50` | 50 | 223 | 0 | 349 ms |
| `ramp_100` | 100 | 275 | 9 | 537 ms |
| `ramp_250` | 250 | 310 | 111 | 1300 ms |
| `ramp_500` | 500 | 344 | 228 | 1937 ms |

- **Mediana con 10 clientes:**

  | Operación | Mediana |
  | --- | ---: |
  | Feed | 48 ms |
  | Perfil | 42 ms |
  | Notificaciones | 27 ms |
  | Mensaje de grupo | 61 ms |
  | **Mensaje directo** | **92 ms** |

- **Origen de los 5xx:** todos son descartes deliberados (`loadShedTotal` coincide con
  `status5xx`).
  - Cuando la cola del pool de PostgreSQL supera su umbral, la API rechaza con 503 y
    `Retry-After: 1` las lecturas de feed, búsqueda, recomendaciones y vídeos.
  - Así protege mensajes, llamadas y autenticación.
  - No hubo caídas, y el bucle de eventos se mantuvo en unos 32 ms (p95).
- **Pico de 20 → 200 → 20 clientes:** vuelve a la normalidad en 0,34 s.
- **Resistencia (60 s):** sin 5xx y sin crecimiento de memoria (unos 294 MB de RSS en la API).
- **Caída de la pasarela de tiempo real:** los mensajes se siguen guardando (201) y no se
  pierde ninguno; se recupera en 0,54 s.
- **Tiempo real:** de 100 a 1500 WebSocket sin un fallo de conexión; la publicación por lotes
  tiene un p95 de 135 ms con 1500.
- **Seguridad, 10 de 10 superadas:**
  - IDOR en chats privados;
  - escalada a métricas internas y administración;
  - JSON mal formado, inyección SQL y recorrido de rutas sin 5xx;
  - SVG y EXE falsificado rechazados;
  - límite de llamadas por usuario sin afectar a otros;
  - mensajes idempotentes ante carreras;
  - una sola aceptación de llamada entre dispositivos;
  - sesión revocada con 401 inmediato;
  - métricas Prometheus solo con autenticación.

## Dónde está el coste

`pg_stat_statements` durante la carga muestra que el envío de mensajes directos se concentra en:

| Consulta | Llamadas | Media |
| --- | ---: | ---: |
| `UPDATE fallback_chats SET last_message…` | 920 | 12,0 ms |
| `INSERT INTO fallback_messages` | 921 | 9,4 ms |
| `pg_advisory_xact_lock(hashtextextended(chat_id))` | 926 | 6,1 ms |

Son sobre todo esperas de bloqueo: la prueba concentra cientos de envíos simultáneos en pocos
chats. Es el peor caso, propio de un grupo muy activo; en uso normal los envíos se reparten
entre muchos chats. Aun así, los 92 ms de mediana del mensaje directo sin carga son la primera
latencia que conviene reducir.

## Pendiente

- **Optimizar el envío de mensajes directos.** Hay que revisar las consultas secuenciales y los
  disparadores de `fallback_messages` y medir de nuevo con la misma suite.
- **Repetir la medición en Ubuntu.** La réplica corre en Windows; Ubuntu tiene otro sistema de
  archivos y otra configuración de PostgreSQL.
- **Validar flujos completos con cuentas de prueba en la réplica:** llamadas, directos, salas,
  subidas y búsqueda.

## Documentación

- **Qué se archivó:** 867 documentos salieron del repositorio. Están en
  `D:/Novvin-Entregas/archivo-documentacion-2026-12-05/`.
  - El archivo contiene 892 archivos, todos con su huella Git comprobada.
  - Incluye los informes 001–332, las evidencias, los documentos sueltos fechados de `docs/`,
    `audit/` y los documentos de la raíz.
- **Qué se queda:**
  - los manuales 00–08;
  - los informes vigentes 333–339;
  - `docs/product` y `Novvin_Auditoria_Ecosistema/`, porque el CI de trazabilidad comprueba su
    huella;
  - `docs/empresa`;
  - los runbooks de infraestructura.
- **Qué se reescribió:**
  - `README.md` y `docs/oficial/README.md`, cortos y al día;
  - `00-contexto-y-estado.md`, solo con el estado vigente;
  - `AGENTS.md`, que ahora apunta al estado vigente y conserva la regla de coordinación por
    `COORDINACION_IA.md`.
- **Enlaces:** los que apuntaban a documentos archivados aparecen como texto con «(archivado)»
  en 18 archivos. Los requisitos registrados de `docs/product` no se tocaron.
- **Comprobaciones:** la trazabilidad de requisitos pasa y las 14 pruebas de `tools/tests` pasan.

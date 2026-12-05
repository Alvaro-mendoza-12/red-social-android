# Envío de mensajes en chats heredados

5 de diciembre de 2026. Es una corrección de servidor. **Queda pendiente su despliegue** en
producción.

## Defecto

Cada mensaje directo pasa por el disparador `fallback_guard_introductory_message`. Este llama a
`fallback_direct_message_request_state` para decidir si la conversación está abierta.

En un chat sin registro en `fallback_message_requests` (los creados o importados antes de la
política de presentación), esa función:

- recorría **todo el historial** del chat en `fallback_messages` para contar remitentes;
- recorría también las filas de compatibilidad;
- recorría `supabase_import.messages` mediante `to_jsonb`, sin índice.

Como el resultado nunca se guardaba, el recorrido se repetía en **cada** mensaje. El coste de
enviar crecía con la longitud de la conversación y con el volumen importado.

## Medición

Se usa la herramienta nueva `tools/loadtest/run-legacy-chat-send-check.mjs`, siempre en
`127.0.0.1`:

- un PostgreSQL 17 efímero y la API;
- dos cuentas sintéticas y un chat con 20.000 mensajes de los dos, sin registro de solicitud;
- 200.000 mensajes importados de otros chats en `supabase_import.messages`;
- 30 envíos consecutivos.

| | Total (mediana) | Persistencia (mediana) | Registro de solicitud tras los envíos |
| --- | ---: | ---: | --- |
| Antes (`0c40768d`) | **874 ms** | 863 ms | ninguno |
| Después | **17–44 ms** | 6–9 ms | `accepted` |

- **Primer envío:** con la corrección sigue costando lo mismo (unos 0,7–1 s). Es el único que
  recorre el historial y deja la conversación registrada. Con `pg_stat_statements`, los dos
  recorridos aparecen una sola vez (`calls = 1`).
- **Picos de hasta 1,2 s en envíos seguidos:** se ven en este banco, que no levanta la pasarela
  de tiempo real ni FCM, y no corresponden a consultas de base de datos. Con 2,5 s entre envíos
  desaparecen: 17 ms de mediana y 32 ms como máximo. En la suite completa, que sí incluye la
  pasarela, el envío directo tiene un p95 de 250 ms. Queda pendiente aislar su causa.

## Corrección

En `infrastructure/local-fallback/api/src/direct-message-request-policy.js`, que es la
definición que la API aplica al arrancar:

- `fallback_direct_message_request_state` devuelve `{"status":"open","reason":"history"}` cuando
  la conversación está abierta porque ya escribieron los dos.
- El disparador, ante `reason = history`, inserta una sola vez la solicitud `accepted`
  (`ON CONFLICT DO NOTHING`). Los envíos siguientes salen por la vía rápida, que ya existía para
  las solicitudes aceptadas.

Se mantiene la regla vigente: una conversación aceptada sigue aceptada. Los bloqueos se siguen
comprobando antes y no cambian. Las migraciones históricas `025` y `026` tienen la huella fija y
no se modifican.

## Pruebas

- `tests/direct-message-request-policy.test.js`: 4 de 4, con una prueba nueva que comprueba la
  memorización.
- API completa (`npm test`): **1270 pruebas, 1198 superadas, 0 fallos y 72 omitidas** (son las
  que requieren un PostgreSQL configurado).

## Pendiente

- **Desplegar la API en Ubuntu con `deploy-stack-safely.sh`.** Requiere acceso SSH al servidor.
- Después, medir en producción el envío en un chat heredado real, sin generar carga.

# Directos actualizados por tiempo real en lugar de sondeo constante

5 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Problema

En Android, cada persona que ve un directo pedía al servidor cada 4 segundos cinco datos:
invitaciones, sala, batalla, apoyos y regalos. Son unas 1,25 peticiones por segundo por
espectador: un directo con 1.000 espectadores generaba unas 1.250 por segundo solo para
mantenerse al día. Estaba anotado como riesgo de escalabilidad en
[00-contexto-y-estado.md](00-contexto-y-estado.md).

El servidor ya publica cada cambio de invitados, batallas y puntuaciones de batalla en el canal
de tiempo real `live-collaboration:<directo>`. Novvin Web lo usa; la app Android no se
suscribía.

## Corrección

- **Suscripción:** `LiveRepository.observeLiveCollaborationChanges` se suscribe a ese canal
  mientras la pantalla del directo está abierta y se da de baja al salir.
- **Cada aviso del servidor** despierta en el momento la lectura de sala, batalla, apoyos y
  regalos (`pollLiveCollaboration`).
- **Ráfagas agrupadas:** varios avisos seguidos producen una sola lectura más. Entre lecturas
  provocadas por avisos hay al menos 1 segundo.
- **Sondeo de respaldo:** mientras la pasarela confirma la suscripción
  (`UbuntuRealtimeClient.isSubscriptionActive`), se lee cada 15 segundos en lugar de cada 4.
  Las invitaciones, que llegan por el canal privado del usuario, se leen cada 30 segundos.
- **Sin suscripción:** por desconexión, antes de confirmarse o con el modo heredado, el sondeo
  vuelve a 4 segundos en el siguiente control, como mucho 4 segundos después.

### Efecto esperado

Con la suscripción activa, cada espectador pasa de unas 1,25 a unas 0,3 peticiones por segundo
en reposo, más una lectura agrupada por cada cambio real. Un directo de 1.000 espectadores
quedaría en unas 300 peticiones por segundo en lugar de 1.250. Es una estimación por cálculo;
no se ha medido con 1.000 dispositivos.

## Pruebas

- **`LiveCollaborationPollingTest`** (7 pruebas):
  - las 3 que había: las capacidades lentas no retrasan invitaciones, las lecturas no se
    solapan y la cancelación detiene el sondeo;
  - 4 nuevas:
    - con suscripción activa, la sala se lee a los 0, 16, 32 y 48 s y las invitaciones a
      los 0 y 32 s;
    - sin suscripción se mantiene el ritmo de 4 s;
    - un aviso provoca una lectura inmediata, y 20 avisos seguidos solo una más, al cabo de 1 s;
    - al perder la suscripción se vuelve al ritmo rápido en menos de 4 s.
- **Árbol limpio:** `presentation.live`, las pruebas de tiempo real de `data.localfallback` y
  las de directos de `data.repository` suman **216 pruebas, 0 fallos**.
- **Réplica aislada** (sondeo de un solo uso con `tools/loadtest/isolated-replica.mjs`):
  - un espectador se suscribe a `live-collaboration:<id>` y la pasarela lo confirma;
  - otra cuenta pide unirse como invitada;
  - el espectador recibe el aviso `guest_request_created` sin los datos privados de la
    invitación.

## Pendiente

- **Ensayo real:** no se ha probado con varios dispositivos en un directo real.
- **Candidata:** irá en la siguiente; la 209 no lo contiene.

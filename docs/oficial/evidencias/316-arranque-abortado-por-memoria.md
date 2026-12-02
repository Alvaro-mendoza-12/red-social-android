# Evidencia — arranque abortado por memoria (316)

Intento con `tools/loadtest/run-isolated-capacity-suite.mjs` (el arnés completo de 4
servicios), 2 de diciembre de 2026, antes de escribir la variante ligera.

- Memoria libre antes de arrancar: ~1.138–1.229 MiB (de 16.384 MiB totales).
- Secuencia observada: PostgreSQL 17 efímero inicializado y listo en ~4 s; al arrancar
  Realtime Gateway + API + Signaling juntos, la memoria libre cayó a **599 MiB en los 8 s
  siguientes**, antes de que se registrara ningún usuario sintético ni empezara ninguna
  oleada de carga.
- Se abortó la corrida en ese punto (no se llegó a medir nada útil) para no arriesgar el
  resto del sistema: se identificaron por `CommandLine` (vía `Get-CimInstance Win32_Process`)
  los procesos propios de la corrida (orquestador `node`, sus tres hijos `node`, y el
  `postgres.exe` bajo `...\Temp\novvin-bench-*\pgdata`) y se detuvieron uno a uno,
  verificando después que no quedara ningún proceso con ese `workdir` en memoria y que el
  clúster PostgreSQL preexistente del equipo (24 procesos, ajeno a esta prueba) siguiera
  intacto.
- Memoria libre tras la limpieza: ~1.492 MiB, recuperada.
- Los procesos "java" de ~1,5 GiB observados en el equipo son del lenguaje Java de VS Code
  del propietario (extensión `redhat.java`), no de Gradle/AVD de Codex; no se tocaron.

Este episodio motivó `tools/loadtest/run-local-light-capacity-check.mjs`, descrito en el
informe 316, que arranca solo PostgreSQL + API (sin Realtime Gateway ni Signaling) y corta
automáticamente por `os.freemem()`.

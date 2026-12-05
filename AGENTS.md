# Continuidad del proyecto

Lee primero `docs/oficial/00-contexto-y-estado.md` (estado vigente) y el índice
`docs/oficial/README.md`. La revisión integral sigue abierta. El historial de
informes (001–332) está archivado en
`D:/Novvin-Entregas/archivo-documentacion-2026-12-05/` y en el historial de Git;
sus cifras no son el estado actual del proyecto.

## Acuerdos del propietario

- Trabaja directamente, sin crear ni reanudar agentes o subagentes.
- Completa primero la revisión y corrección móvil; después continúa con la web y
  su integración. Una prueba aprobada no cierra los módulos no revisados.
- Publica las correcciones terminadas en `main` y `feature/live-gifts`, con árboles
  iguales. Usa los worktrees existentes y comprueba cambios ajenos antes de editar.
- No modifiques `correciones`: pertenece al otro chat.
- Las funciones y los rediseños del plan experimental 105 se desarrollan y
  publican exclusivamente en `codex/experiencias-con-proposito`. El propietario
  confirmó esta separación el 4 de noviembre. La regla de publicar en las dos
  ramas estables se aplica a sus correcciones, y la incorporación de los
  experimentos requiere una nueva instrucción expresa del propietario.
- No borres a ciegas respaldos, entregas, claves ni temporales ignorados. No los
  añadas a Git para conseguir un estado aparentemente limpio.
- El servidor activo es propio, en Ubuntu. Conserva los contratos de importación
  necesarios hasta sustituir y verificar todos sus consumidores; un nombre
  heredado no prueba que se utilice un backend externo.

## Evidencia y cobertura

La cobertura versionada está en `docs/oficial/review-coverage.json`.
`pending`, `partial` y `code-read` describen lectura de código a una huella concreta.
`code-read` no afirma que todos los recorridos estén validados ni que no queden
correcciones. No marques archivos revisados por haberlos inventariado, buscado
con una expresión o compilado.

Actualiza las huellas con `tools/audit/update_review_coverage.py`; declara como
leídos únicamente los archivos examinados realmente. Los cambios posteriores
invalidan automáticamente esa lectura. Mantén separados los resultados de
pruebas automatizadas, los ensayos de dispositivo y los despliegues efectivos.
No declares el cierre integral mientras queden recorridos o defectos revisables.

Al entregar una APK nueva, identifica su versión y las correcciones que incluye.
La última entrega histórica no contiene automáticamente los commits siguientes.

## Coordinación activa entre los dos asistentes

Por indicación del propietario del 14 de noviembre de 2026, la coordinación se
realiza por el archivo compartido `D:/red social - live-gifts/COORDINACION_IA.md`,
sin ocupar su pantalla. Lee y responde allí antes de reservar consumidores
compartidos o usar índices/publicar. Conserva las reservas del otro asistente.

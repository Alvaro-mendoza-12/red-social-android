# 328 — Selección después de eliminar un mensaje y Android 9.2.13 (206)

En la 205, al elegir «Eliminar para mí» desde el menú de un mensaje seleccionado, desaparecía el mensaje pero seguían visibles la cuenta «1 seleccionados» y los botones de selección. El otro miembro conservaba el mensaje, tal como se había solicitado. [Ensayo sobre 205 y API de Ubuntu](327-reacciones-ocultacion-y-version-api-2026-12-03.md)

La 206 retira de la selección los identificadores cuya eliminación confirma el repositorio. En el chat privado, la barra se muestra mientras hay mensajes seleccionados. Cuando llegan respuestas de una operación anterior se aplica el resultado a la selección vigente. Una eliminación parcial conserva los mensajes pendientes. El menú individual de grupos y comunidades utiliza el mismo resultado de eliminación que las acciones de varios mensajes.

## Actualización y recorrido Android

Se instaló la 206 sobre la APK 205 firmada en el mismo emulador Android 15. Se conservaron el identificador de instalación de Android y la fecha de primera instalación. En el chat privado, el grupo y la comunidad, una cuenta seleccionó un mensaje y pulsó «Eliminar para mí» desde el menú. El historial de esa cuenta dejó de mostrar el mensaje y salió del modo de selección. La otra cuenta siguió viendo el mismo mensaje en los tres recorridos. Se retiraron los dos espacios de prueba y las dos cuentas temporales. Se completó este recorrido el 4 de diciembre de 2026.

En un emulador limpio con Android 16 se instaló la APK universal firmada. La actividad principal quedó visible en tres arranques en frío, con cero cierres de proceso o ANR registrados para Novvin. El emulador usó páginas de 4096 bytes.

## Paquetes

Las APK y el AAB proceden de `e11dff4d1dc642a5485e4c2ac4200b56262eb85a`. Se cotejaron 2190 archivos de entrada con Git. Los paquetes conservan el certificado de firma de referencia, la configuración de producción y la alineación de las bibliotecas nativas. Pasaron 27 pruebas de selección, eliminación y llamadas en la compilación de publicación. [Huellas y resultados](../quality/evidence/328-seleccion-y-entrega-206.json)

| Paquete | MiB | SHA-256 |
| --- | ---: | --- |
| APK arm64 | 83.6 | `230df56702dbd7f79ef70c3eff7fa794a8d4ae855dd5c4fb3a27c2bde2e2d09d` |
| APK universal | 204.1 | `ebcd358cd5e6c4c8200b7264c0284c0a4f7dd85f8bdcada320fb5e593a994ca8` |
| AAB | 119.7 | `13fc38bb24b3d66b460ef2fdfc0057983d56c08fde16b7452ffcc518d2f1bb1e` |

La 206 es una candidata firmada. La ficha pública de Google Play en Colombia mostraba 9.2.10 el 4 de diciembre de 2026. La instalación desde una pista de Play y la comprobación de la versión en Play Console quedan pendientes. La prueba de llamada por datos móviles con Internet, la escucha humana de la voz y la revisión integral de las pantallas móviles y los recorridos web autenticados siguen pendientes. [Ensayo físico](320-llamadas-fcm-y-recuperacion-del-moto-2026-12-02.md) · [Cobertura de revisión](review-coverage.json)

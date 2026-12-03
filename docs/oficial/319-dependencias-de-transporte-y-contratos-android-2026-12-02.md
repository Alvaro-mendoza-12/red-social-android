# 319 — Dependencias del transporte de Android y sus servicios

El 2 de diciembre de 2026, la verificación de integración de Android y la de servicios detectaron avisos publicados contra versiones instaladas en Novvin. Las comprobaciones de npm fallaron en la API, el gateway en tiempo real, señalización y el cliente web requerido por la CI Android. La lectura del árbol de paquetes dentro de los tres contenedores de Ubuntu confirmó las versiones afectadas en ejecución. [Verificación en GitHub Actions](https://github.com/Alvaro-mendoza-12/red-social-android/actions/runs/46987794564)

| Componente | Dependencias corregidas |
| --- | --- |
| API | `ws` 8.23.1, `websocket-driver` 0.8.3 y `fast-xml-parser` 5.12.1. El cliente Socket.IO pasa a 4.8.4. |
| Tiempo real | `ws` 8.23.1. |
| Señalización | `engine.io` 6.6.13, `socket.io-adapter` 2.5.9 y `ws` 8.23.1. |
| Cliente web de la CI Android | `ws` 8.23.1, la rama 7 de la herramienta de Chrome en 7.5.14, `cross-spawn` 7.1.2 y `terser` 5.51.3. |

El cliente Engine.IO 6.6.8 conserva un intervalo que seleccionaría la rama anterior de `ws`. La sustitución del paquete se limita a ese consumidor en la API y en el cliente web. Los cuatro archivos de bloqueo pasaron la auditoría de dependencias directas y transitivas con npm 11.20.0 el 2 de diciembre. El gateway de referencia pasó su instalación limpia y sus pruebas de transporte con `ws` 8.23.1. Las versiones, huellas de las imágenes observadas y diferencias del árbol npm están registradas en [la evidencia de dependencias](../quality/evidence/319-dependencias-de-transporte.json).

Las imágenes en ejecución al tomar la muestra incluían `ws` 8.21.3 en la API y 8.21.1 en tiempo real y señalización. Los resultados de instalación y auditoría de una rama requieren un despliegue verificable para aplicarse a los usuarios. [Aviso de ws](https://github.com/advisories/GHSA-37g9-w4hg-h9qr) · [Aviso de Engine.IO](https://github.com/advisories/GHSA-v775-f652-7rv6)

Las tres imágenes corregidas se activaron el 2 de diciembre tras las pruebas. Se conservaron sus variantes desplegadas y las comprobaciones externas pasaron después de cada cambio. [Activación y recibos](318-entrega-android-204-y-capacidad-ubuntu-2026-12-02.md)

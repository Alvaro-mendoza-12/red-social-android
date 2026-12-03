# 322 — Dependencias de Robolectric en la verificación de Android

En la revisión `979a0680`, una ejecución del control Android contó 3.670 pruebas y 917 fallos. En los 917 informes de fallo, el proceso de Robolectric había recibido HTTP 429 al solicitar un componente de Android a Maven Central. Las seis versiones afectadas corresponden a los niveles de Android que ejercita esta suite. [Ejecución de GitHub Actions](https://github.com/Alvaro-mendoza-12/red-social-android/actions/runs/47020538326)

El job de calidad prepara esos seis JAR antes de iniciar las pruebas. Comprueba la huella SHA-512 de cada archivo, reutiliza la caché Maven del ejecutor y, cuando falta un componente, lo descarga desde el repositorio de Apache con reintentos limitados. El archivo entra en la caché una vez comprobado. La clave de la caché de GitHub incorpora la lista de huellas. [Preparación de las dependencias](../../.github/gradle/prime-robolectric-sdks.sh) · [Huellas verificadas](../../.github/gradle/robolectric-sdks.sha512)

Se cotejaron las seis huellas con Maven Central. En una caché de ensayo con un JAR ausente se recuperó la copia esperada por HTTPS. Una segunda ejecución con la red deshabilitada en la herramienta de descarga reutilizó los seis archivos. Con un JAR alterado y la red deshabilitada, la preparación falló antes de lanzar pruebas y retiró el temporal incompleto.

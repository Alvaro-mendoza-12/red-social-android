# Recuperación de la vista de contenido de documentos Android

Cuando Android cierra el renderizador de la vista de contenido, el visor mantiene el documento abierto y ofrece volver a abrir esa vista. Al pulsar la acción se crea un WebView nuevo. Las pestañas de diseño y contenido siguen disponibles y el archivo original permanece intacto.

El primer ensayo de recuperación detectó que la regla de pruebas anterior de Compose ejecutaba el diseño desde un hilo de trabajo. Se adoptó la regla v2 que ya usa el repositorio. Con ella pasaron tres pruebas en Android 16. La primera envió una copia de texto editada, la segunda envió una copia DOCX con formato y la tercera terminó un renderizador real, reabrió el contenido y comprobó los bytes del archivo original.

Las pruebas se ejecutaron con una APK de depuración y en un emulador aislado. El paquete firmado con esta corrección sigue pendiente.

# Portapapeles de recuperación en Android

El panel administrativo marca como sensibles los códigos, los mensajes que los contienen y los datos de contacto al copiarlos. El formulario de acceso hace lo mismo con la referencia de recuperación. Android 13 o posterior puede ocultar ese contenido en su vista previa de copia. El texto se conserva al pegar y Android anterior conserva la acción de copiar. [Documentación del portapapeles de Android](https://developer.android.com/develop/ui/views/touch-and-input/copy-paste#sensitive-content)

En Android 16, una prueba pasó el contenido por el formato Parcel que utiliza el sistema para transportar el clip. Verificó el texto, su etiqueta, el tipo y la marca sensible tras reconstruirlo. En la misma compilación pasaron cinco casos de adjuntos y tres del panel administrativo. El código probado es cfd97fa53a0f320732810dc7c0d87480c253faef.

La revisión integral y los recorridos con cuentas reales siguen pendientes.

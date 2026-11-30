# Adjuntos de recuperación asistida en Android

La app abre cada archivo al escribir su parte del envío multipart. Conserva el límite de cinco adjuntos y 8 MiB por archivo. Valida los bytes reales, explica si el archivo está vacío, desapareció o superó el límite y cancela la lectura antes de abrir otro adjunto cuando el usuario sale del formulario.

En una JVM limitada a 48 MiB, la lógica anterior preparó tres adjuntos de 8 MiB y agotó la memoria durante el siguiente archivo. El envío por flujo entregó los cinco archivos completos al middleware local con Ktor y OkHttp en ese mismo límite. El servidor aceptó también el límite exacto en su prueba directa, rechazó un byte adicional y limpió los archivos temporales. Se usaron archivos ficticios y almacenamiento local aislado.

Los cinco casos de Android 16 confirmaron el proveedor `FileProvider` de la app, el límite exacto, el crecimiento del archivo tras seleccionarlo, el aviso de vacío o borrado y la cancelación entre lecturas. Pasaron 8 pruebas JVM de propiedad del formulario y cancelación. El recorrido con una cuenta real y la revisión integral siguen pendientes.

El código probado corresponde a `fed04d24b6429f77937f1fee62b05defae958153`. Para la entrega firmada se cotejará la revisión que lo contiene con los APK y el AAB.

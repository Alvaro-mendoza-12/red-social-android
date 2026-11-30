# Acceso y recuperación tras terminar el proceso Android

Se comprobó la APK universal firmada de Novvin 9.2.6 (199), construida desde `14eb9b46079455444c4a9f5ba93f17c06e6e0e19`. Se usó un emulador aislado de Android 16 con Wi-Fi y datos desactivados y valores ficticios.

En cada ensayo se envió Novvin a segundo plano, se terminó su proceso y se comprobó que el PID anterior ya no existía. Se volvió a abrir la app con un PID nuevo y Android conservó la misma tarea, número 8. Los tres ensayos terminaron sin ANR ni cierres registrados del proceso de Novvin.

| Recorrido | PID anterior y nuevo | Resultado |
| --- | --- | --- |
| Acceso | 3258 → 4161 | El correo volvió. El campo de contraseña volvió vacío y oculto. |
| Recuperación por correo antes de solicitar envío | 4161 → 4527 | Volvieron la pantalla de recuperación, el correo y el botón de solicitud. |
| Código de respaldo manual | 4527 → 4966 | El formulario volvió a mostrar el código ficticio antes de enviar ninguna solicitud. |

El último resultado reproduce que `LoginScreen` guarda el código manual en `rememberSaveable`. Android serializa ese estado para restaurarlo en otro proceso. La corrección del formulario se prepara y se comprueba en una compilación aparte. [Estado guardado en Android](https://developer.android.com/topic/libraries/architecture/saving-states)

El recibo `resultado.json` y los registros del emulador se conservaron en la evidencia local `2026-11-29-acceso-muerte-proceso`. Los dos primeros recorridos cubren el regreso a los formularios desde otro proceso. La entrega de correo, la aceptación de un código por el servidor y la validación física siguen pendientes.

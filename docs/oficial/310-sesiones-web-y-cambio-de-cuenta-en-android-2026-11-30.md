# Sesiones web y cambio de cuenta en Android

Ajustes vincula la lectura y el cierre de sesiones web a la sesión autenticada que inició la acción. Al cambiar de cuenta, se pueden solicitar los datos de la sesión actual. Los resultados anteriores no sustituyen esa lista ni cierran su indicador de carga. Antes de revocar, la acción comprueba que el token siga perteneciendo a la sesión que la inició.

En c12c14485ef375c5fbf571c2a1b8cb97f40eccef, dos casos observaron una lista tardía después de un cambio de cuenta y una revocación iniciada con el token de la sesión siguiente. En 9850fff95bcf84ebaeb423bfa0d7eafd56451c06 pasaron las siete pruebas Robolectric. También comprobaron la lectura y la revocación dentro de una sesión vigente, el contacto con Soporte y el mensaje preparado para solicitar la eliminación.

Esta verificación corresponde a Android y al transporte simulado. Quedan pendientes la interfaz con dos cuentas reales y la entrega firmada que incluya la corrección.

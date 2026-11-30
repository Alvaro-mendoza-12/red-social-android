# Contacto con soporte y salida de Ajustes en Android

Ajustes cancela la solicitud de contacto al salir de la pantalla o al elegir otro administrador. Una respuesta anterior ya no puede abrir la conversación ni mostrar un error tardío. Se conserva la selección del directorio oficial y el mensaje preparado para solicitar la eliminación de la cuenta.

Una prueba sobre el ViewModel anterior observó que la respuesta tardía del directorio intentaba abrir el contacto anterior. Dos pruebas Robolectric aprobaron el ajuste. En Android 16, una cuenta ficticia y una API local permitieron verificar tres acciones desde Ajustes. Se salió tras pedir el directorio, se eligió otro administrador mientras el primero respondía y se salió antes de confirmar el chat. La APK de depuración usó las dos fuentes de 622051e17cbc38804f822ad2f3f5d950b7c36d16.

Una tercera prueba JVM reprodujo otro fallo en esa primera corrección. Al pasar de una cuenta a otra y volver a la primera dentro del mismo ciclo de actualización, una respuesta anterior todavía llegaba al repositorio de chat. En 1464e056308e517889fe3df370bd76948c4bbfdc, la operación comprueba la visita autenticada antes de resolver, crear o abrir el chat. Pasaron las dos regresiones anteriores y la de cambio de sesión. Ese segundo ajuste se verificó en JVM.

Esta verificación cubre la navegación de soporte en Android. Queda pendiente observar el borrador de eliminación en el compositor. Los recorridos con cuentas reales, el ensayo físico y el paquete firmado que incluya la corrección siguen abiertos.

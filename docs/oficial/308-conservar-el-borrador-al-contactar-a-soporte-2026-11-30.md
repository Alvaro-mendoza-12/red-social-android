# Conservar el borrador al contactar a Soporte

El contacto ordinario abre el chat oficial sin inyectar un saludo en el compositor. Si ya había texto guardado en esa conversación, se recupera como al abrirla desde Mensajes. La acción explícita de solicitar la eliminación conserva su texto preparado para que el usuario pueda revisarlo.

En e3ea7cd81db70bae41dddbb72bfe42c216bbddf0, la regresión de la segunda selección comprobó que la ruta traía un saludo automático. En a75dd8f9d26ef693e18d8b36287643a59db57876, las cuatro pruebas Robolectric comprobaron la ruta ordinaria sin saludo, la solicitud explícita con su texto, la salida de Ajustes y la invalidación al cambiar de sesión. Quedan pendientes la repetición del compositor en el emulador y la entrega firmada.

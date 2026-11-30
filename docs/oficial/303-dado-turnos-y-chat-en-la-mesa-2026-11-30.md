# Dado, turnos y chat en la mesa

En Ludo, la tarjeta del jugador que lanzó el dado conserva el turno visible hasta que termina la animación. Después se muestra la tirada y se habilitan las fichas válidas o se indica el turno siguiente. Con movimiento reducido, el resultado se explica de inmediato. El botón del dado mantiene su posición y su ancho. Los avisos de conexión se muestran después de los controles.

El acceso a Chat de la mesa indica cuándo el rival escribió mientras estaba cerrado. La marca desaparece al abrirlo. Se muestra la conversación de la partida y se enfoca el campo para escribir. El perfil del rival sigue disponible desde su propio botón.

## Comprobaciones

- Las dos regresiones quedaron reproducidas en el código anterior. Pasaron 62 pruebas Node con la corrección.
- El tablero mantuvo posición y tamaño en 24 recorridos Chromium de siete juegos. Los 12 de Ludo usaron seis anchos entre 320 y 1.440 px con ambos ajustes de movimiento. Durante la espera de red, el botón del dado se desplazaba 44 px antes del cambio. Las mediciones con el ajuste dieron 0 px durante la tirada, la espera y el cambio de turno.
- Dos jugadores de prueba jugaron Ludo a 390 px sobre los endpoints reales en una API local con base aislada. Se confirmó el chat, su aviso de mensaje nuevo, la animación y una jugada. El chat abrió dentro de la mesa.
- Este registro acredita los recursos compartidos que usa Android. La instalación en dos teléfonos, el paquete firmado que incluya este cambio y la revisión integral de producción siguen pendientes.

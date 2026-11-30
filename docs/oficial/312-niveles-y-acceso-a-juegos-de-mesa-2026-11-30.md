# Niveles de Novvin y acceso a Juegos de mesa

Juegos de Android destaca el acceso al catálogo de mesa. Al elegir jugar contra Novvin, el selector presenta Fácil, Difícil e Imposible. La partida conserva el nivel en su título y anuncia explícitamente de quién es el turno.

El cambio a22b669f53723641a62805bef07ae5b52915587b usa las mismas reglas legales que las partidas locales. Los niveles superiores evalúan las respuestas posibles en ajedrez, damas, Cuatro en línea, Gomoku y Reversi. Tres en raya explora todas las respuestas en Imposible. Ludo conserva el azar de los dados y distingue las decisiones por progreso, capturas, seguridad y riesgo. Imposible designa el nivel más fuerte en cada juego.

Pasaron 69 casos de motor, interfaz y salas. En Tres en raya se recorrieron todas las respuestas legales del jugador contra Imposible y se obtuvieron empates o victorias de Novvin. Se verificaron una trampa de Cuatro en línea a mayor profundidad, amenazas inmediatas de Gomoku, mate y una pérdida de dama evitable, capturas encadenadas en damas, una esquina de Reversi y dos decisiones de Ludo. Chromium ejecutó el cálculo en segundo plano, confirmó la selección de dificultad a 320, 390 y 768 px y pasó 24 recorridos de turnos, dado, chat y movimiento reducido con salas simuladas. Compilaron las dos fuentes modificadas de Compose con la configuración de Kotlin de la versión Android.

Quedan pendientes en esta revisión la prueba del paquete firmado en Android y la publicación en las tiendas. El ensayo de Chromium usa las páginas locales de Games, con la API de la sala simulada. No implica un despliegue web.

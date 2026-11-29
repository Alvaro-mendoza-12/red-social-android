# Reloj de Rondas en el controlador Android

La pantalla y las acciones de Rondas consultan ahora un solo cálculo de tiempo restante. Se retiró una función sin consumidores en la tarjeta y se movieron sus comprobaciones al cálculo que usan el reloj, el editor y el voto. El último milisegundo muestra un segundo. Al vencer el plazo, el reloj devuelve cero. Votación usa su propio plazo cuando está disponible.

El cálculo limita el resultado a `Int.MAX_VALUE` cuando una fecha extrema desborda una diferencia de milisegundos. La regresión ejecutada contra las clases del APK de depuración 296 devolvió cero para un plazo válido. Con el controlador corregido, Kotlin 2.2.10 compiló directamente el archivo y los casos dirigidos. JUnit aprobó 29 casos sin fallos, cuatro del reloj y 25 del controlador. El entorno de esa comprobación reutilizó las clases de aplicación sin cambios del build 296. El ensayo mide el cálculo y las transiciones del controlador. Quedan pendientes el build completo y el recorrido con esta corrección en Android.

Pasaron 19 pruebas Node locales del contrato de Rondas. Un control de fronteras comprobó 14 minutos y 24 segundos de participación, 30 segundos de votación y seis de podio por ciclo en el código actual. Sigue pendiente comprobar en producción el ciclo completo con cuentas y dispositivos de prueba.

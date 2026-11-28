# Audio web mediante TURN en Ubuntu

El 28 de noviembre de 2026 se verificó la compilación web final del [informe 285](285-voz-y-llamadas-validacion.md) con dos cuentas ficticias en Chromium. La señalización emitió credenciales efímeras para un Coturn de laboratorio basado en la imagen que ejecutaba el servicio activo (`coturn/coturn:4.6.3-r3`, `sha256:71c3c990283385567f11794ee692e3a47b66fd9b0bb39e42afbe776e331dd888`). La API candidata, PostgreSQL, Redis y Coturn usaron una red interna en Ubuntu y un túnel TCP local de prueba.

Cada navegador usó la política ICE `relay`. En ambos extremos se verificó que el par seleccionado y nominado tuviera dos candidatos de relé, que el cliente llegara al relé por TCP y que aumentaran los paquetes RTP y la energía del audio al recibir un tono sintético. Tras interrumpir la conexión de uno de los navegadores, se confirmó la reincorporación a la sala, la creación de conexiones nuevas y la recepción de audio nuevo por TURN en ambas. También se comprobó el botón de reconexión a 320, 390 y 1024 px.

Un intento preliminar agotó 13 segundos esperando la negociación inicial. Con hasta 35 segundos de muestreo por extremo, el recorrido aprobó dos veces consecutivas en laboratorios nuevos. Estas observaciones corresponden al laboratorio y no establecen un tiempo máximo de recuperación en producción.

El laboratorio se eliminó al terminar. No se cambió el relé público ni se desplegó la web. Faltan las pruebas de TURN por UDP o TLS en redes reales y la llamada entre teléfonos. La API activa mantuvo HTTP 503 en `/ready` por la antigüedad de las firmas de ClamAV durante la verificación.

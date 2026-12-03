# 325 — Un monitor con cuenta propia y capacidad de la API de Ubuntu

El monitor público de Social y Mensajes ahora usa siempre un perfil privado de Novvin. La selección previa dependía del último inicio de sesión y una cuenta con la bandeja vacía generó una falsa alarma. El monitor conserva un mensaje de prueba en un chat privado entre dos cuentas de servicio. Ninguna de las dos necesita abrir sesión desde un teléfono. [Resultados](../quality/evidence/325-monitor-y-capacidad.json)

El proceso que emite la sesión diagnóstica la revoca al terminar las lecturas, también si falla una de ellas. Un fallo al revocar queda identificado en el estado del monitor. El identificador configurado llega al proceso que emite la sesión. El temporizador y los criterios de alerta conservan su configuración.

Se probaron cuatro casos en Linux, incluida una lectura de Mensajes fallida con revocación posterior y un fallo de la propia revocación. Con el monitor instalado pasaron siete comprobaciones de Social y diez de Mensajes. Una ejecución posterior del temporizador confirmó cero fallos consecutivos y cero sesiones diagnósticas nuevas pendientes. Los trece contenedores del proyecto conservaron sus identificadores. Las dos sesiones usadas para crear los perfiles privados también se revocaron.

## Capacidad en una copia aislada de la imagen desplegada

Se usaron la imagen de API del informe 324, el gateway y PostgreSQL de Ubuntu en un laboratorio sin puertos públicos. Diez cuentas alternaron lecturas y envíos privados, con cinco suscriptores WebSocket y hasta dieciséis solicitudes en vuelo. El generador mide un aviso como entregado a tiempo si llega en tres segundos. El p95 de la tabla corresponde a la peor ventana de diez segundos de cada escalón. [Imagen y despliegue](324-llamadas-en-dos-dispositivos-y-publicaciones-compartidas-2026-12-02.md)

| Ritmo previsto | Duración observada | Solicitudes 2xx / turnos previstos | Avisos a tiempo | Peor p95 HTTP |
| ---: | ---: | ---: | ---: | ---: |
| 8/s | 180 s | 1.440 / 1.440 | 360 / 360 | 577,5 ms |
| 10/s | 180 s | 1.799 / 1.800 | 450 / 450 | 546,34 ms |
| 12/s | 180 s | 2.138 / 2.160 | 535 / 535 | 2.733,53 ms |

A 10/s quedaron turnos sin despachar (1 por retraso del generador). A 12/s quedaron turnos sin despachar (4 por retraso del generador, 18 por concurrencia ocupada). Después de cada escalón pasaron diez lecturas autenticadas del feed y cinco de preparación. El servicio siguió respondiendo y se retiraron todos los contenedores del laboratorio. El perfil de tráfico y su duración importan al estimar usuarios simultáneos. La medición anterior y la prueba sostenida aportan puntos de comparación. [Ensayos anteriores](321-rechazo-en-cuenta-guardada-y-entrega-205-2026-12-02.md) · [Prueba de quince minutos](318-entrega-android-204-y-capacidad-ubuntu-2026-12-02.md)

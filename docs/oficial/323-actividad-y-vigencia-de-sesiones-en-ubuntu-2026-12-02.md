# 323 — Actividad y vigencia de sesiones en Ubuntu

La API de Ubuntu consultaba la vigencia de la sesión y actualizaba su fila en PostgreSQL en cada petición autenticada. A las 22:35 de Bogotá se activó la comprobación por lectura de la rama estable y se espaciaron las escrituras de actividad. Cada petición sigue comprobando que la sesión pertenece a la cuenta, que su plazo sigue vigente y que continúa habilitada. La fecha de actividad se escribe como máximo una vez por minuto en la instancia probada. [Evidencia de operación y pruebas](../quality/evidence/323-actividad-sesiones-ubuntu.json)

## Efecto medido

Tres bases de laboratorio nuevas recibieron la misma mezcla de feed, perfiles, mensajes y notificaciones durante unos 100 s. Se alternaron la candidata, la imagen anterior y la candidata. Se ofrecieron 12 solicitudes por segundo y un máximo de 16 en vuelo. El gateway, su bus local y el pool de diez conexiones se configuraron como en producción.

| Variante | Solicitudes 2xx de 1.200 previstas | Escrituras en filas de sesión móvil | Avisos en 3 s |
| --- | ---: | ---: | ---: |
| Candidata, primera pasada | 1.188 | 21 | 296/296 |
| Imagen anterior | 1.189 | 1.241 | 298/298 |
| Candidata, segunda pasada | 1.187 | 21 | 296/296 |

La frecuencia de escritura por solicitud bajó aproximadamente un 98 %. Los tres ensayos procesaron una cantidad similar de peticiones y todos omitieron algunos turnos del generador. El beneficio demostrado es la reducción de escrituras. El máximo de usuarios simultáneos que admite la aplicación sigue sin establecerse. Tras cada tanda respondieron las diez lecturas de feed y las cinco sondas de preparación.

## Vigencia y memoria

En una copia aislada, se iniciaron dos sesiones móviles y una web para una cuenta de prueba. La actividad se actualizó en móvil y web. Al cerrar cada sesión, su siguiente lectura devolvió 401 mientras la otra sesión móvil siguió recibiendo 200. También devolvió 401 una sesión móvil cuya fecha de vencimiento había pasado en la base de prueba. El laboratorio se retiró al terminar.

En la implementación estable, consultar marcas recientes de 50.001 sesiones distintas añadía 50.001 entradas al mapa local. El ajuste conserva en memoria sólo las escrituras programadas. La misma secuencia de lecturas dejó el mapa vacío. Con 50.001 escrituras programadas se conservaron 50.000 entradas y se omitió una repetición inmediata.

## Activación y procedencia

La imagen candidata se construyó sobre la API que ya atendía Novvin. Se cotejaron 204 archivos de código y manifiestos. El cambio se limita al bloque de actividad en `src/server.js`. La diferencia se reaplicó sobre la fuente de la imagen base con `git apply --unidiff-zero` y se comprobó la huella resultante. La imagen conserva los contratos de Capy y los módulos existentes en Ubuntu. [Diferencia aplicable a la imagen base](../quality/evidence/323-actividad-sesiones-ubuntu.patch) · [Identificadores y huellas](../quality/evidence/323-actividad-sesiones-ubuntu.json)

Tres observaciones consecutivas registraron ausencia de solicitudes de usuario en vuelo, conexiones de PostgreSQL libres y cero llamadas, salas de voz y directos. Había un socket abierto en el gateway independiente. Únicamente se recreó la API. Los otros doce contenedores conservaron su identidad. Tras la activación, salud, chat, Capy y preparación respondieron 200 con 26 capacidades. La ruta de TURN conservó el 401 para clientes sin sesión. A las 22:42 pasó el monitor de lecturas autenticadas. Se cotejó la copia anterior del código y Docker Compose resolvió su configuración de retorno con la imagen anterior disponible.

La comparación de fuentes previa a esta intervención encontró 33 archivos de API con contenido diferente entre la imagen y el commit estable, 17 exclusivos de la imagen y seis exclusivos de Git. También se encontraron diferencias en cuatro archivos de señalización. Entre los contratos por conciliar están los compartidos en Mensajes y la recuperación de directos. Su verificación requiere ensayos específicos. Los experimentos del plan 105 conservan su rama propia. [Estado de la entrega y configuración de Ubuntu](318-entrega-android-204-y-capacidad-ubuntu-2026-12-02.md)

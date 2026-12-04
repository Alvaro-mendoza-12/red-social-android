# Novvin — Documentación oficial del proyecto

Esta es la entrada para desarrollo, operación y traspaso técnico. Actualización documental del 4 de diciembre de 2026.

## Estado vigente

La candidata Android 9.2.13 (206) retira de la selección los mensajes cuya eliminación se confirmó. Se comprobó la actualización sobre la 205 y el recorrido en chat, grupo y comunidad. Ubuntu conserva las reacciones simultáneas y la ocultación individual. [Entrega 328](328-seleccion-tras-eliminar-y-entrega-206-2026-12-03.md) · [Mensajes y capacidad de Ubuntu](327-reacciones-ocultacion-y-version-api-2026-12-03.md) · [Estado por plataforma](00-contexto-y-estado.md) · [Revisión móvil 101](101-mobile-inicio-cuentas-y-comentarios-2026-10-31.md) · [Consulta previa de Play Console](313-entrega-android-203-y-operacion-2026-12-01.md)

## Continuaciones y evidencia histórica

La [continuación 296](296-borradores-independientes-live-2026-11-28.md) conserva los borradores de encuestas y preguntas y limpia cada formulario tras su propia confirmación. Pasaron siete casos de LIVE en Android 16 y 70 pruebas JVM. Quedan pendientes los recorridos autenticados en dos teléfonos y la entrega firmada con estas correcciones.

La [continuación 297](297-reloj-de-rondas-en-el-controlador-2026-11-28.md) pasa las pruebas al reloj real de Rondas y corrige un desbordamiento de fechas extremas. El caso falló con la referencia y pasaron 29 casos Kotlin/JUnit con el ajuste. Pasaron también 19 casos Node del contrato del ciclo. Quedan pendientes el build completo de Android y el recorrido autenticado de la ronda.

La [continuación 295](295-reloj-torneo-en-android-2026-11-28.md) valida en Android 16 el reloj visible del torneo, el ranking y el podio después de jugar ajedrez local y en línea con transporte de prueba. También pasan dos casos de multimedia de invitado. El ensayo usa paquetes de depuración precompilados con ART.

La [continuación 294](294-live-participacion-ventanas-estrechas-2026-11-28.md) adapta las encuestas y preguntas de LIVE a ventanas estrechas. Pasaron seis casos de LIVE y tres de administración en Android 16 con precompilación ART. El arranque en frío y el recorrido completo de adjuntos quedan pendientes. Los endpoints públicos de salud y preparación devolvieron HTTP 200 en esta revisión.

La [continuación 293](293-aviso-playstore-y-ciclo-de-vida-2026-11-28.md) simplifica el registro del observador del aviso de Google Play. Pasaron sus cinco pruebas JVM. El lint anterior al cambio registró cero errores y 354 advertencias. La validación desde Google Play y la entrega firmada siguen pendientes.

La [continuación 292](292-feed-cache-lru-bounded-2026-11-28.md) limita a 512 entradas la caché temporal para deduplicar impresiones del feed; SQLite sigue conservando el historial completo. Pasaron las 10 pruebas de `FeedSeenHistoryTest`. No se generó APK/AAB firmada ni se completó la revisión integral.

La [continuación 291](291-respaldo-portable-y-avisos-android-2026-11-28.md) evita restaurar en otro teléfono las marcas locales que controlan si se vuelven a explicar permisos de notificaciones y llamadas. La allowlist ahora contiene solo preferencias portables; pasaron 2 pruebas JVM de respaldo. El ensayo de restauración físico, la APK firmada y la revisión Android completa siguen pendientes.

La [continuación 290](290-chat-web-subidas-indisponibles.md) explica el HTTP 503 al subir adjuntos en el chat web, conserva el mismo archivo tras recargar y mantiene el reintento manual. En un laboratorio con cuentas ficticias comprobó dos respuestas 503 y la entrega independiente de texto; pasaron 27 pruebas dirigidas, 1.363 pruebas web, ESLint y el build. En ese ensayo el API de Ubuntu respondió `/ready 503` por ClamAV. Esto no valida la APK ni cierra la revisión integral.

La [continuación 161 retomada](161-stickers-visibilidad-y-recuperacion-2026-11-15.md) corrige callbacks de visibilidad obsoletos y añade recuperación acotada de fallos transitorios de medios, conservando identidad, permisos y capacidades de un uso. Aprueba 1.304 pruebas web, build y selector con 24/24 imágenes en tres anchos con datos ficticios. Despliegue y sesión real del propietario, un rechazo de catálogo, APK actualizada y revisión integral siguen pendientes.

La [continuación 163](163-albumes-y-cambio-local-de-dia-2026-11-15.md) impide agrupar fotos de días locales distintos y conserva la primera fila del álbum nuevo, usando el mismo cálculo de día que el separador. Reproduce cuatro fallos en ocho casos distintos mediante referencia JVM directa y aprueba 51 casos Gradle en seis clases. APK, dispositivo, integración visual de álbumes, stickers de 161 y revisión integral siguen pendientes.

La [continuación 162](162-fechas-locales-y-separadores-del-chat-2026-11-15.md) unifica el día local del separador con la hora de los mensajes, evita cortes inventados por formatos distintos o fechas ausentes y conserva la detección del cambio real de día en chats, grupos y comunidades. Reproduce ocho fallos en doce casos y aprueba 27 casos JVM en cuatro clases. La captura concreta no aporta timestamps originales; dispositivo, APK nueva, álbumes que cruzan medianoche, stickers de 161 y revisión integral siguen pendientes.

La [continuación 157](157-recuperacion-confirmada-y-limpieza-local-2026-11-15.md) distingue el cambio de contraseña confirmado del borrado local fallido y ofrece reintentar solo la limpieza o continuar con aviso. Protege las acciones retenidas y mantiene el acceso en verificación cuando falta segundo factor. Reproduce ocho fallos en diez casos distintos y aprueba 90 casos JVM en nueve clases; nueve controles se añadieron después del parche. Conserva Juegos158/159 como base independiente. Los fallos intermedios de servicio/repositorio tras ACK, reinicio/Keystore/SMTP/navegación físicos, otros módulos y APK157 siguen pendientes.

La [continuación 156](156-recuperacion-compartida-y-escrituras-tardias-2026-11-15.md) protege el borrador compartido entre pantallas de recuperación, conserva el reemplazo válido frente a limpiezas anteriores y restaura el predecesor ante un commit fallido. Reproduce seis fallos en diez casos distintos y aprueba 71 casos JVM en ocho clases, incluidos tres controles añadidos después del parche. El error local anterior al envío identifica el almacenamiento. Keystore/SMTP/proceso/navegación físicos, la limpieza fallida tras contraseña confirmada, otros recorridos y la APK nueva siguen pendientes.

La [continuación 155](155-recuperacion-correo-persistencia-y-salida-2026-11-15.md) protege la recuperación por correo frente a restauraciones, limpiezas y respuestas de E/S anteriores. Confirma el borrado antes de salir, conserva el borrador si falla y muestra errores de persistencia. Reproduce catorce fallos en veinticuatro casos distintos y aprueba cincuenta y ocho casos JVM en siete clases después del parche. La entrega real del correo, Keystore, proceso/navegación físicos, otros recorridos de acceso y la APK nueva siguen pendientes.

La [continuación 152 retomada](152-cuentas-guardadas-y-salida-de-ajustes-2026-11-15.md) vincula el guardado y la preparación de cuentas a su visita de sesión y de Ajustes, cancela respuestas antiguas y libera el progreso interrumpido. Reproduce siete fallos de aserción antes del parche y aprueba treinta y cuatro casos JVM en seis clases después. A08, los recorridos físicos, los demás casos de acceso y la APK nueva siguen pendientes; la QA145 no incluye esta corrección.

La [continuación 154](154-plan-host-vigente-tras-api153-2026-11-15.md) renueva el plan de mantenimiento tras la activación independiente de API153. Conserva la herramienta y las nueve versiones de 149, con dieciocho pruebas Linux y preflight aprobados contra la imagen vigente. El comando anterior es histórico; la instalación sigue pendiente de autenticación administrativa. La corrección móvil152 permanece en validación separada y la revisión integral continúa abierta.

La [continuación 145 retomada](145-medicion-movil-avatares-y-rutas-de-video-2026-11-15.md) repara la ABI de instrumentación QA optimizada y aprueba cinco casos en el Moto g04, además de tres casos de avatares en emulador. La APK de laboratorio 9.1.40/180 incluye el código Android de 148; la instalación principal quedó igual. El primer cuadro tarda 3.054, 1.417 y 894 ms, sin acreditar reproducción continua ni desplazamiento. La caché autenticada, el acceso/ayuda, los demás módulos y la APK final siguen pendientes.

La [continuación 149](149-host-respaldo-y-mantenimiento-acotado-2026-11-15.md) comprueba el estado de Ubuntu y restaura 265 tablas del respaldo actual en aislamiento. Prepara el mantenimiento acotado de nueve paquetes con dieciocho pruebas Linux y preflight aprobado. La instalación del host requiere autenticación administrativa real y sigue pendiente; el ensayo no restaura propietarios/ACL ni cierra los recorridos móviles.

La [continuación 148](148-acceso-recuperacion-y-validacion-por-modulo-2026-11-15.md) corrige el bloqueo de recuperación asistida al cancelar una operación en cola y protege su estado frente a respuestas anteriores. Reproduce tres fallos del ViewModel y aprueba veinte casos JVM en cinco clases después del parche. Organiza la validación de acceso, ayuda y Mensajes por recorrido; el módulo completo, el ensayo físico, la entrega de correo y la APK nueva siguen pendientes.

La [continuación 147](147-carga-multimedia-cache-y-servidor-2026-11-15.md) retiene los bytes autorizados de la primera reproducción Android, prioriza stickers del chat y reduce sus vistas estáticas a 160 px en web. Aprueba 26 pruebas JVM focalizadas y 1.271 pruebas web. Compara Ubuntu/R2 y activa dependencias de API con cero avisos npm de producción. Los doce paquetes actualizables del host y los ensayos físicos de esta caché siguen pendientes. La [continuación 146](146-conectividad-rondas-y-asistente-2026-11-14.md) ya estaba publicada en ambas ramas y desplegada en novvinapp.com, con sus 26 pruebas Android pendientes posteriormente aprobadas. La revisión integral continúa abierta.

La [continuación 144](144-qa-medios-y-sincronizacion-2026-11-14.md) corrige la subida de mapas de Crashlytics en QA y comprueba el empaquetado optimizado separado. Registra una sincronización IDE aprobada, un build posterior fallido por recursos y las demoras de la ruta pública de avatares. Distingue las APK de laboratorio de los ensayos físicos y de la entrega final; la revisión móvil integral permanece abierta.

La [continuación 141 retomada](141-cuentas-motor-y-pantallas-live-2026-11-14.md) corrige la propiedad de cuenta/motor/pantalla LIVE, los controles retenidos, el replay de estado, la adopción del minimizado y las salidas por entrada. Aprueba 54 pruebas focalizadas y 2927 pruebas JVM en 538 clases; Lint registra cero errores y 343 advertencias. Siguen abiertos los RPC asíncronos restantes, la barrera física global de medios, el hardware, la seguridad integral y la APK final. Su numeración precede a las urgencias 142–143, pero este resultado es posterior.

La [continuación 143](143-velocidad-servidor-y-entorno-android-2026-11-14.md) mide enlace Ethernet de 100 Mbps y una transferencia de 19,218/16,579 Mbps, distingue la latencia pública de la carga de Ubuntu y comprueba sincronización, compilación e inicio Android en emulador. Corrige una verificación web repetida, con 1.268 pruebas aprobadas; la mejora general de tiempo sigue inconclusa. Conserva 141 sin publicar, RLS y demás recorridos abiertos; la APK ensayada es de laboratorio y no representa una entrega final.

La [continuación 142](142-ide-conectividad-stickers-y-seguridad-2026-11-14.md) repara la instalación incompleta de Android Studio, aísla el fallo de salida IPv4 local y corrige recuperación de medios y módulos web. Registra 1.264 pruebas web antes del último ajuste de botones, 29 pruebas relacionadas repetidas después y ensayos con datos ficticios en tres anchos. Los veinte controles de seguridad siguen abiertos con alcance explícito; PostgreSQL no tiene RLS. La continuación móvil 141 permanece local, sin publicar; no se entrega una APK ni se cierra la revisión integral.

La [continuación 140](140-notificaciones-visitas-llamadas-2026-11-14.md) integra las acciones de notificación por visita de llamada, con identidad propia y comprobación al ejecutar Colgar o Silenciar. Registra cuatro fallos reproducidos, 37 pruebas focalizadas, 2879 pruebas JVM en 534 clases y Lint con cero errores y 342 advertencias. La propiedad global de medios/cuentas, los ensayos físicos y la APK final siguen pendientes; no cierra la revisión integral.

La [continuación 139](139-visitas-notificacion-y-cierre-live-2026-11-14.md) corrige la identidad de notificaciones y cierres de una instancia LIVE, conserva los avisos nuevos frente a órdenes antiguas y separa los resultados del coordinador por propietario. Registra dos fallos reproducidos, 23 pruebas focalizadas y 2850 pruebas JVM en 531 clases. La propiedad completa de cuenta y medios, los consumidores de pantalla retenidos, las pruebas físicas y la APK final siguen pendientes.

La [continuación 138](138-tonos-android-y-web-desplegada-2026-11-14.md) integra la corrección Android de cancelación de tonos entregada por el asistente de escritorio, revisa sus cuatro archivos y repite ocho pruebas focalizadas. Confirma el despliegue Git de la web 137 en novvinapp.com, los recorridos con datos sintéticos y 97 controles HTTP. Las llamadas físicas, los historiales vacíos, LIVE y la APK final siguen pendientes; no cierra la revisión integral.

La [continuación 137](137-seguidores-social-asistente-y-menu-web-2026-11-14.md) corrige la lista web de seguidores con avatares e identidad, organiza Social para escritorio y móvil, estructura las respuestas del asistente Novvin y reduce el menú del chat a seis entradas principales y los stickers a 136 píxeles. Registra 1.249 pruebas web y los recorridos de navegador con datos ficticios. La revisión móvil se coordina con el otro asistente; los historiales vacíos, la actualización de tarjetas externas y la APK final siguen pendientes.

La [continuación 136](136-integracion-api-compartidos-y-mandato-word-2026-11-14.md) confirma la API integrada en Ubuntu, los recorridos HTTP de compartidos e invitaciones y las comprobaciones del sitio efectivo. Vercel ya servía el código web de 134 desde main; se conserva ese despliegue y se rectifica la interpretación anterior del paquete local. Se contrasta el mandato Word con Markdown. La revisión móvil, los historiales vacíos, los tonos y la APK final siguen pendientes.

La [continuación 135](135-api-bandeja-y-candidata-web-2026-11-14.md) confirma la activación de la corrección de bandeja en Ubuntu, su respaldo, una reversión del ensayo y la comprobación final por HTTPS. La candidata web está compilada sin asignación del dominio: faltan los contratos de API de compartidos y su integración. El diagnóstico de chats vacíos y los demás recorridos siguen abiertos; no entrega una APK ni cierra la revisión integral.

La [continuación 134](134-ultimo-mensaje-y-diagnostico-de-historial-2026-11-13.md) corrige el resumen de stickers, la autoría «Tú:» y la precisión temporal de la bandeja. Registra el contraste de solo lectura de chats vacíos, la regresión de crecimiento todavía abierta y las comprobaciones de navegador. El parche de API está preparado y probado sobre su imagen vigente; su activación y las demás correcciones solicitadas siguen pendientes. No entrega una APK ni cierra la revisión integral.

La [continuación 133](133-formularios-de-herramientas-live-2026-11-13.md) separa los borradores y las acciones de juego y puntos por visita de cuenta, protege la lectura del saldo y conserva la recompensa hasta confirmar su creación. Identifica las pruebas de interfaz y los límites del bloque. La propiedad global del motor y del servicio LIVE, otros formularios, las pruebas físicas y la APK final siguen pendientes; no cierra la revisión integral.

La [continuación 132](132-cuentas-juego-y-canjes-live-2026-11-13.md) corrige las visitas de cuenta del juego y de puntos LIVE, conserva los canjes ante confirmaciones perdidas y rechaza reintentos de otra cuenta o recompensa. Documenta 2817 pruebas JVM aprobadas, las transacciones PostgreSQL y los resultados instrumentales del bloque. Sustituye el pendiente local 128; no representa una APK final ni un despliegue productivo y mantiene abierta la revisión integral.

Las continuaciones [130](130-web-compacta-asistente-y-portada-2026-11-13.md) y [131](131-compartidos-publicos-por-contenido-2026-11-13.md) compactan la navegación y el chat, renombran el asistente a Novvin, simplifican la portada con capturas reales y corrigen las vistas previas públicas por objeto. Identifican sus ensayos locales, la paridad parcial del menú y los despliegues pendientes. El bloque móvil 128 sigue sin publicar; no se entrega una APK nueva ni se cierra la revisión integral.

La [continuación 129](129-web-menu-plegable-e-invitaciones-de-llamada-2026-11-13.md) incorpora el menú lateral web plegable y la invitación autorizada de una tercera persona durante una llamada, sin reiniciar los medios existentes. La prioridad web concreta fue indicada por el propietario; el bloque móvil 128 sigue local, sin publicar ni validar. Identifica los ensayos locales y mantiene pendientes la integración física, el despliegue de API y la revisión integral.

La [continuación 127](127-android-participacion-pausa-y-trazabilidad-2026-11-13.md) corrige la pausa y los borradores de participación LIVE en Android. Añade sesenta líneas omitidas a la trazabilidad, que conserva 357 entradas, y un control de correspondencia de fuentes en CI. Identifica sus pruebas y límites; la revisión móvil integral, los recorridos físicos y la APK final siguen pendientes.

La [continuación 125](125-live-participacion-y-recuperacion-2026-11-13.md) incorpora encuestas y preguntas de LIVE en Android, web y API, corrige el acceso de invitados privados y la recuperación de suscripciones Android y confirma inicio/salida en la web. Supera 2 777 pruebas JVM y doce controles de emulador. Son cambios y ensayos locales, con integración física y despliegue pendientes. La [trazabilidad de requisitos](../product/REQUIREMENT_TRACEABILITY.csv) conserva también las fases todavía abiertas.

La [revisión nocturna 124](../../Novvin_Auditoria_Ecosistema/INFORME_AVANCE_CODEX.md) corrige mensajería colectiva en tiempo real, documentos, stickers, llamadas y el vencimiento de rondas. El [estado de salida](../operations/PRODUCTION_READINESS.md) corresponde al candidato local de las dos ramas estables. Los ensayos completos de red física, R2 externo y recuperación operativa siguen abiertos.

La [revisión 123](123-rediseno-web-navegacion-y-controles-2026-11-12.md) documenta la portada, la navegación web y las acciones de conversación, publicación y perfil. `administracion@novvinapp.com` es el contacto directo. Los códigos de verificación y recuperación conservan su remitente habitual por decisión del propietario.

La [revisión 122](122-stickers-monedero-imagenes-y-dominio-2026-11-12.md) documenta las correcciones de stickers y monedero, las imágenes de Momentos y los enlaces y códigos QR de perfil con el dominio novvinapp.com. El sitio y la API de Ubuntu ya sirven las invitaciones públicas. El contacto oficial es administracion@novvinapp.com. El proveedor rechazó su autenticación SMTP y el remitente activo anterior autenticó por TLS. La revisión integral continúa abierta.

La [continuación 121](121-dominio-live-y-prompt-auditoria-2026-11-12.md) añade enlaces LIVE del dominio oficial y su lectura Android, corrige el compartido web del directo minimizado y conserva los enlaces propios en moderación. Incluye el encargo detallado de auditoría independiente para Gemini. Separa el código de una nueva APK y de la actualización de índices de buscadores.

La [continuación 120](120-contadores-bandeja-e-iconos-2026-11-12.md) conecta los contadores de los filtros privados en Android y web y corrige iconos de la bandeja. Distingue pruebas automatizadas, publicación y entrega instalada; no representa una APK nueva ni el cierre integral.

La [continuación 119](119-dominio-y-recuperacion-bandeja-2026-11-12.md) corrige la recuperación de conversaciones entrantes y su ocultación después de mensajes nuevos. Vincula `novvinapp.com` a Vercel, prepara Android y autoriza sus orígenes en Ubuntu con respaldo. DNS y HTTPS están activos; la migración de enlaces y la indexación se documentan con sus comprobaciones. El SMTP corporativo está pendiente por rechazo del proveedor; se restauró el remitente anterior con autenticación TLS verificada. No representa una APK nueva ni el cierre de la revisión integral.

La [matriz 118](118-veinte-criterios-web-y-android-2026-11-12.md) contrasta los veinte criterios solicitados con web y Android, añade privacidad y cookies públicas, reduce sin pérdida las imágenes de las guías y mantiene una acción principal por página. Separa los datos legales y la analítica aún no configurados de las comprobaciones técnicas aprobadas.

La [continuación 117](117-cambio-de-cuenta-y-web-publica-2026-11-12.md) corrige el seguimiento de ActivityScenario del ensayo de cambio de cuenta, refuerza A → B → A y verifica el alojamiento público web con 90 controles HTTP y navegador. Distingue el fallo del ensayo de la lógica de cuentas de producción.

La [operación 116](116-ubuntu-tiempo-real-y-diseno-web-2026-11-12.md) instala en Ubuntu las correcciones de tiempo real y amistades con respaldo y restauración comprobados, conserva las funciones ya activas y corrige iconos y controles de la web. Separa las pruebas con datos ficticios del despliegue productivo y mantiene abierta la revisión integral.

La [continuación 115](115-tiempo-real-y-cancelacion-amistades-2026-11-12.md) corrige los bloques de tiempo real y cancelación de amistades diferidos por 114, con pruebas de recepción y concurrencia PostgreSQL. Distingue el código publicado del servidor Ubuntu activo y mantiene abierta la revisión integral.

La [selección de correcciones 114](114-comparacion-correcciones-dot-2026-11-12.md) compara `correcciones-dot` con las dos ramas estables e identifica las mejoras incorporadas, sus pruebas y los bloques diferidos. No cierra la revisión integral ni representa una APK nueva o un despliegue del servidor.

La [revisión de arranque de Videos 113](113-arranque-y-desplazamiento-de-videos.md) separa la medición de rangos de R2/Ubuntu de la experiencia en pantalla y registra los ajustes de reproducción y precarga de Android.

La [revisión móvil 101](101-mobile-inicio-cuentas-y-comentarios-2026-10-31.md) mantiene el estado actual, las correcciones comprobadas y sus límites. **La revisión integral de Android sigue abierta.** Primero se completa el móvil y después se revisa la web. Una batería de pruebas aprobada no certifica todos los recorridos ni sustituye la cobertura de código pendiente.

La [matriz de cobertura por archivo](review-coverage.json) registra las lecturas a una huella concreta de todos los archivos versionados. Incluye código, pruebas, recursos y documentos; los respaldos y temporales ignorados quedan fuera. `code-read` significa lectura del archivo, no certificación de producción. Los cambios posteriores invalidan automáticamente esa lectura.

La [revisión de rendimiento 103](103-rendimiento-social-y-videos.md) comprobó la resolución acotada del dominio R2, la carga progresiva de Social y los ajustes de Videos. La versión con presupuesto TCP multimedia de cinco segundos aprobó **2.673 pruebas JVM en 506 clases**, **15 pruebas de emulador** y la comparación de lectura y permisos R2/Ubuntu. El mismo video público dio medianas de primer cuadro de **1.581 ms con Wi-Fi** y **1.520 ms con datos móviles sin limitación artificial**, desde R2. La referencia Wi-Fi daba 11.711 ms. La simulación limitada sigue fallando y se conserva como pendiente, junto con el recorrido completo del feed autenticado y las medidas físicas de fluidez. La compilación local posterior sí se completó. Los fallos de preparación de CI siguen descritos en 103. Las correcciones posteriores de proporción de fotos, cámara y reacciones tienen su evidencia en la revisión 104.

La [revisión de cámara y reacciones 104](104-camara-y-reacciones-android.md) registra el achatamiento de fotos por orientación EXIF y las reacciones guardadas que algunas lecturas no reconocían. Su corrección de servidor se instaló inicialmente en `novvin-api:likes104-20261103_84ae4912`, con controles de salud y disponibilidad aprobados. El AAB firmado **9.1.39 / 179** está entregado en ambos proyectos. La tanda Android aprobó 2.689 pruebas JVM, 22 pruebas de interfaz y una lectura nativa R2/Ubuntu. El documento identifica por separado sus commits y el de la entrega firmada. Lint final terminó con cero errores y 318 avisos.

La [revisión 110](110-contadores-social-y-avatares.md) corrige la omisión de likes y comentarios en las recomendaciones y la repetición de avatares de video. Su corrección de API se instaló en `novvin-api:engagement110-20261104_a0dbcc2d_p2`; la [operación 112](112-pruebas-android-studio-y-api-experimental.md) registra la imagen activa posterior, el respaldo y la comprobación de que conserva esos contadores. Pasaron nueve pruebas HTTP/PostgreSQL aisladas, 388 pruebas JVM seleccionadas y 23 pruebas de emulador, además de la comparación nativa R2/Ubuntu.

El AAB firmado más reciente es **9.1.40 / 180**, descrito en la [revisión 110](110-contadores-social-y-avatares.md). Incluye las correcciones estables y pasó firma, R8, alineación de 16 KiB y sus cuatro presupuestos de tamaño. Las dos copias entregadas tienen la misma huella. Lint K1 terminó con cero errores y 318 avisos. La APK histórica entregada sigue siendo **9.1.35 / 175**, descrita en la [entrega 100](100-compartidos-completos-documentos-y-candidato-175-2026-10-31.md). La validación física y la subida del AAB a Google Play están a cargo del propietario. `main` y `feature/live-gifts` deben contener las mismas correcciones. La rama `correciones` queda para el otro chat.

El backend activo es el servidor propio Ubuntu. Empieza por [arquitectura](01-arquitectura.md), [backend](03-backend-mini-pc.md) y [operación](06-operaciones-runbook.md); contrasta cualquier cambio de infraestructura con su estado real. Los nombres de contratos o tablas de importación no son evidencia de que otro servicio esté en producción.

La [operación R2 102](102-r2-replica-y-entrega-multimedia.md) registra la réplica activa desde Ubuntu a un bucket privado, la entrega mediante Worker, la preparación de avatares y la reducción medida de la consulta previa web. Distingue despliegues, pruebas automatizadas, recuperación del JPEG antiguo y entregas Android. El chat de voz usa contenido temporal con vencimiento de una hora.

La revisión web de compartidos está en la [entrega 100](100-compartidos-completos-documentos-y-candidato-175-2026-10-31.md); el historial de personas y grupos y el envío de documentos se revalidarán después del móvil. La operación 102 registra las correcciones y los ensayos posteriores de multimedia. El proveedor de retiros sigue pendiente; las preferencias de compra están en [91](91-presupuesto-30m-correo-y-opcion-dlocal-2026-10-29.md).

## Cómo interpretar el historial

Los informes numerados y fechados registran lo que se comprobó en esa versión. Una mención de «cierre», una cifra de pruebas, un paquete o un despliegue antiguo no constituye el estado actual. Para continuar el trabajo usa el apartado **Estado vigente** de la revisión 101, y después el documento operativo correspondiente. La limpieza local de carpetas de [93](93-limpieza-local-y-git-2026-10-30.md) es evidencia fechada, no una autorización para borrar nuevos respaldos o temporales ignorados.

## Índice recomendado de lectura

1. [Contexto y estado actual](00-contexto-y-estado.md)
2. [Arquitectura general](01-arquitectura.md)
3. [Aplicación Android](02-android.md)
4. [Backend Ubuntu / servidor mini PC](03-backend-mini-pc.md)
5. [WebRTC: llamadas, salas de voz, cámara y pantalla](04-webrtc-llamadas-salas.md)
6. [Datos, storage y backups](05-datos-storage-backups.md)
7. [Operación en producción / runbook](06-operaciones-runbook.md)
8. [Seguridad y legal](07-seguridad-legal.md)
9. [Pruebas, release y handoff](08-pruebas-release-handoff.md)
10. [IA propia de Conectate (Novvin)](09-ia-conectate.md)
11. [Experiencia Novvin LIVE](10-live-experience-reference.md)
12. [Auditoría y validación de Novvin LIVE](11-live-validation-audit.md)
13. [Auditoría de preparación para producción](12-production-readiness-audit.md)
14. [Música comunitaria, audio de Momentos y batallas Cross-LIVE](13-musica-comunitaria-y-batallas-cross-live.md)
15. [Sistema musical legal para Momentos](14-sistema-musical-legal.md)
16. [Auditoría extrema de producción 2026-08-24](15-auditoria-extrema-2026-08-24.md)
17. [Auditoría técnica y plan priorizado 2026-08-25](../AUDITORIA_TECNICA_2026-08-25.md)
18. [Runbook: Cloudflare Tunnel nombrado](../NAMED_CLOUDFLARE_TUNNEL_RUNBOOK_2026.md)
19. [Modelo operativo de NoWi por áreas](../empresa/README.md)
20. [Roles y capacidades administrativas](../empresa/06-roles-y-capacidades-administrativas.md)
21. [Recuperación de túnel, feed y mezcla de momentos — 2026-09-09](16-recuperacion-tunel-y-feed-2026-09-09.md)
22. [Borrado durable por cuenta — 2026-09-09](17-borrado-durable-por-cuenta-2026-09-09.md)
23. [Timeout de mensajes programados y aislamiento del chat — 2026-09-09](18-mensajes-programados-timeout-2026-09-09.md)
24. [Visibilidad de la bandeja por cuenta — 2026-09-10](19-visibilidad-bandeja-2026-09-10.md)
25. [Integridad de los reintentos de mensajes — 2026-09-10](20-integridad-reintentos-mensajes-2026-09-10.md)
26. [Videos, Social y conectividad pública — 2026-09-10](21-videos-social-conectividad-2026-09-10.md)
27. [Social, LIVE, regalos y validación de servicios — 2026-09-12](22-live-regalos-y-validacion-2026-09-12.md)
28. [Multimedia sin conexión y restauración aislada — 2026-09-13](23-multimedia-offline-y-restauracion-2026-09-13.md)
29. [Música, permisos de multimedia y plan Gamer Hub — 2026-09-13](24-musica-privacidad-y-plan-gamer-hub-2026-09-13.md)
30. [Prueba física, cabecera de Momentos y filtros PlayMatch — 2026-09-14](25-prueba-fisica-momentos-y-playmatch-2026-09-14.md)
31. [Firma AAB desde Android Studio — 2026-09-14](26-firma-aab-android-studio-2026-09-14.md)
32. [Música completa, portadas y aviso de Windows — 2026-09-14](27-musica-completa-y-watchdog-2026-09-14.md)
33. [Fragmentos musicales en video — 2026-09-16](28-fragmentos-musicales-en-video-2026-09-16.md)
34. [Catálogo musical: concurrencia y recuperación — 2026-09-16](29-catalogo-musical-concurrencia-2026-09-16.md)
35. [Identidades sin conexión y retención por cuenta — 2026-09-17](30-identidades-offline-por-cuenta-2026-09-17.md)
36. [Destacados del perfil y plan de diferenciales — 2026-09-17](31-perfil-destacados-y-diferenciales-2026-09-17.md)
37. [Permisos de stickers y cierre de destacados — 2026-09-18](32-permisos-stickers-y-cierre-destacados-2026-09-18.md)
38. [Fluidez y auditoría por módulos — 2026-09-30](33-fluidez-y-auditoria-modulos-2026-09-30.md)
39. [Cadencia de LIVE, salas, llamadas y PK — 2026-10-01](34-cadencia-live-salas-2026-10-01.md)
40. [Arranque, invitaciones LIVE y recuperación por correo — 2026-10-01](35-arranque-invitaciones-y-recuperacion-correo-2026-10-01.md)
41. [Mensajería, recomendaciones y avisos — 2026-10-01](36-mensajeria-recomendaciones-avisos-2026-10-01.md)
42. [SSD autorizado, llamadas y multimedia — 2026-10-01](37-ssd-llamadas-multimedia-2026-10-01.md)
43. [Web publicada: autenticación y avisos — 2026-10-01](38-web-autenticacion-avisos-2026-10-01.md)
44. [Móvil: cancelación de llamadas y adjuntos simultáneos — 2026-10-01](39-movil-llamadas-y-adjuntos-2026-10-01.md)
45. [Móvil: mensajes físicos, notas de voz y galería — 2026-10-01](40-movil-pruebas-fisicas-mensajes-2026-10-01.md)
46. [Móvil: lectura inmediata y archivos entre redes — 2026-10-02](41-movil-confirmaciones-y-archivos-2026-10-02.md)
47. [Móvil: citas y reintentos de documentos — 2026-10-02](42-movil-citas-y-reintentos-2026-10-02.md)
48. [Móvil: negociación de llamadas y documentos internos — 2026-10-02](43-movil-arranque-llamadas-y-documentos-2026-10-02.md)
49. [Móvil: preparación de red y llamada con la tablet bloqueada — 2026-10-02](44-movil-preparacion-red-y-llamada-bloqueada-2026-10-02.md)
50. [Móvil: señalización durante el timbre y cancelación física — 2026-10-02](45-movil-senalizacion-durante-timbre-2026-10-02.md)
51. [Móvil: capacidad compartida y fallback de llamadas — 2026-10-02](46-movil-capacidad-fallback-llamadas-2026-10-02.md)
52. [Móvil: TURN por sesión y tiempos nativos de llamadas — 2026-10-02](47-movil-turn-sesion-y-tiempos-2026-10-02.md)
53. [Emulador: stickers y recuperación de la cola — 2026-10-02](48-emulador-stickers-y-cola-2026-10-02.md)
54. [Emulador: respuestas a multimedia y sincronización — 2026-10-02](49-emulador-mensajes-respuestas-y-sync-2026-10-02.md)
55. [Emulador: envío fuera del hilo de la pantalla y documentos — 2026-10-02](50-emulador-envio-background-y-documentos-2026-10-02.md)
56. [Creación de grupos y comunidades: propiedad y reintentos — 2026-10-02](51-creacion-grupos-propiedad-2026-10-02.md)
57. [Enlaces de chat — 2026-10-02](52-enlaces-chat-2026-10-02.md)
58. [Transporte de llamadas, salas y LIVE — 2026-10-02](53-transporte-llamadas-salas-live-2026-10-02.md)
59. [Permisos al contestar llamadas — 2026-10-02](54-permisos-al-contestar-llamadas-2026-10-02.md)
60. [Salas privadas y media entre emuladores — 2026-10-03](55-salas-privadas-y-media-emuladores-2026-10-03.md)
61. [Entrada a salas sin peticiones repetidas — 2026-10-03](56-admision-salas-sin-peticiones-repetidas-2026-10-03.md)
62. [LIVE: controles e invitados — 2026-10-03](57-live-controles-e-invitados-2026-10-03.md)
63. [Encuestas: transacción y actualizaciones — 2026-10-03](58-encuestas-transaccion-y-actualizaciones-2026-10-03.md)
64. [Registro de visitas autenticadas — 2026-10-03](59-registro-de-visitas-autenticadas-2026-10-03.md)
65. [Encuestas, audio, Momentos, avisos y perfil — 2026-10-03](60-encuestas-audio-momentos-avisos-y-perfil-2026-10-03.md)
66. [Perfil, arranque y consultas visibles — 2026-10-03](61-perfil-arranque-y-consultas-visibles-2026-10-03.md)
67. [Social, Momentos y avisos — 2026-10-03](63-social-momentos-y-avisos-2026-10-03.md)
68. [Validación Moto G04 — 2026-10-03](64-validacion-moto-g04-2026-10-03.md)
69. [Rechazo de llamadas y arranque — 2026-10-04](65-rechazo-de-llamadas-y-arranque-2026-10-04.md)
70. [Validación móvil e729365 — 2026-10-04](66-validacion-movil-e729365-2026-10-04.md)
71. [Inicialización de novedades Home — 2026-10-04](67-inicializacion-de-novedades-home-2026-10-04.md)
72. [Editor móvil: música, letras y duración — 2026-10-04](68-editor-movil-musica-letras-y-duracion-2026-10-04.md)
73. [Encuestas: editor móvil y publicación — 2026-10-04](69-encuestas-editor-movil-y-publicacion-2026-10-04.md)
74. [Medios, arranque y avisos — 2026-10-04](70-medios-arranque-y-avisos-validacion-2026-10-04.md)
75. [Captura, edición y entrega — 2026-10-04](71-auditoria-captura-edicion-y-entrega-2026-10-04.md)
76. [Medios, Social y LIVE entre redes — 2026-10-05](72-medios-social-y-live-redes-distintas-2026-10-05.md)
77. [Botella al mar: recepción sin filtros — 2026-10-07](73-botella-al-mar-recepcion-sin-filtros-2026-10-07.md)
78. [Auditoría del release: acceso, sesión, invitado, vídeo y perfiles — 2026-10-24](74-auditoria-release-acceso-y-medios-2026-10-24.md)
79. [Continuidad móvil: acceso, emojis, avatares, vídeo y música de perfil — 2026-10-25](75-cierre-movil-167-2026-10-25.md)
80. [Servidor: limpieza, runtimes, dependencias y restauración — 2026-10-26](76-auditoria-servidor-2026-10-26.md)
81. [Prompt de continuidad: producción, auditoría y crecimiento](77-prompt-continuidad-produccion-y-escalado.md)
82. [Host actualizado, capacidad y acceso público web — 2026-10-27](78-capacidad-host-y-acceso-web-2026-10-27.md)
83. [Indexación pública e imágenes — 2026-10-27](79-indexacion-publica-2026-10-27.md)
84. [Auditoría SEO y candidato local, pendiente de autorización — 2026-10-27](80-auditoria-seo-y-candidato-local-2026-10-27.md)
85. [SEO, imágenes, chats y candidato Android 168](81-continuidad-seo-chats-y-release-168-2026-10-28.md)
86. [Carga multimedia, emojis y candidato 169](82-carga-multimedia-emojis-y-candidato-169-2026-10-28.md)
87. [Correcciones de las nuevas capturas de chat y voz](83-capturas-chat-y-recuperacion-voz-2026-10-28.md)
88. [Auditoría móvil integral y candidato 170](84-auditoria-integral-movil-2026-10-29.md)
89. [Conectividad, cancelación y carga del cliente móvil](85-conectividad-cancelacion-y-carga-movil-2026-10-29.md)
90. [Salas compartidas, recuperación de voz y avatares](86-salas-compartidas-voz-y-avatares-2026-10-29.md)
91. [Web: insignias, chat adaptable y estados comprensibles](87-web-insignias-chat-adaptable-y-estados-2026-10-29.md)
92. [Reintento de video e identidades completas](88-reintento-video-e-identidades-completas-2026-10-29.md)
93. [Colas por cuenta y recuperación del visor](89-colas-por-cuenta-y-recuperacion-visor-2026-10-29.md)
94. [Cierre de auditoría, red y presupuesto](90-cierre-produccion-red-y-presupuesto-2026-10-29.md)
95. [Cable de 30 m, dominio/correo y opción dLocal](91-presupuesto-30m-correo-y-opcion-dlocal-2026-10-29.md)
96. [Miniaturas, portada y contadores inmediatos](92-miniaturas-portada-y-contadores-inmediatos-2026-10-29.md)
97. [Limpieza local de las dos carpetas y de Git](93-limpieza-local-y-git-2026-10-30.md)
98. [Reacciones visibles y auditoría de navegación web](94-reacciones-y-recorrido-web-2026-10-30.md)
99. [Auditoría móvil: notificaciones, actualización y reconexión](95-auditoria-apk-notificaciones-y-reconexion-2026-10-30.md)
100. [Segundo plano, subidas, video y perfiles](96-segundo-plano-subidas-y-perfiles-2026-10-30.md)
101. [Segunda revisión: cancelación y continuidad de la cola push](97-segunda-revision-cancelacion-y-cola-push-2026-10-30.md)
102. [Colas web y carpetas de chats por cuenta](98-colas-web-y-carpetas-por-cuenta-2026-10-30.md)
103. [Contraste de auditoría móvil y candidato 174](99-contraste-auditoria-movil-y-candidato-174-2026-10-30.md)
104. [Compartidos completos, documentos y candidato 175](100-compartidos-completos-documentos-y-candidato-175-2026-10-31.md)

## Índice de continuaciones 101–313

Abre el tramo de informes que quieras consultar.

<details>
<summary>Informes 101–149</summary>

- **101** [Revisión móvil en curso: entrada, cuentas y comentarios](101-mobile-inicio-cuentas-y-comentarios-2026-10-31.md)
- **102** [R2: réplica y entrega multimedia](102-r2-replica-y-entrega-multimedia.md)
- **103** [Rendimiento de Social y Videos Android](103-rendimiento-social-y-videos.md)
- **104** [Cámara y reacciones en Android](104-camara-y-reacciones-android.md)
- **110** [Contadores de Social y reproducción única de avatares](110-contadores-social-y-avatares.md)
- **112** [Probar las ramas desde Android Studio y estado de la API](112-pruebas-android-studio-y-api-experimental.md)
- **113** [Arranque y desplazamiento de Videos en Android](113-arranque-y-desplazamiento-de-videos.md)
- **114** [Selección de correcciones de `correcciones-dot`](114-comparacion-correcciones-dot-2026-11-12.md)
- **115** [Tiempo real por sesión y cancelación segura de solicitudes](115-tiempo-real-y-cancelacion-amistades-2026-11-12.md)
- **116** [Ubuntu: tiempo real, amistades y controles de la web](116-ubuntu-tiempo-real-y-diseno-web-2026-11-12.md)
- **117** [Cambio de cuenta y verificación de la web pública](117-cambio-de-cuenta-y-web-publica-2026-11-12.md)
- **118** [Veinte criterios de la web y su aplicación en Android](118-veinte-criterios-web-y-android-2026-11-12.md)
- **119** [Dominio propio, correo y recuperación de bandeja — 12 de noviembre de 2026](119-dominio-y-recuperacion-bandeja-2026-11-12.md)
- **120** [Contadores de bandeja e iconos — 12 de noviembre de 2026](120-contadores-bandeja-e-iconos-2026-11-12.md)
- **121** [Dominio en LIVE y encargo de auditoría — 12 de noviembre de 2026](121-dominio-live-y-prompt-auditoria-2026-11-12.md)
- **122** [Stickers, monedero y publicación en novvinapp.com](122-stickers-monedero-imagenes-y-dominio-2026-11-12.md)
- **123** [Rediseño web, navegación y acciones de Novvin](123-rediseno-web-navegacion-y-controles-2026-11-12.md)
- **125** [LIVE: participación, permisos y recuperación](125-live-participacion-y-recuperacion-2026-11-13.md)
- **127** [Android: pausa de participación, borradores y requisitos omitidos](127-android-participacion-pausa-y-trazabilidad-2026-11-13.md)
- **129** [Menú lateral e invitaciones durante llamadas web](129-web-menu-plegable-e-invitaciones-de-llamada-2026-11-13.md)
- **130** [Navegación compacta, asistente Novvin y portada real](130-web-compacta-asistente-y-portada-2026-11-13.md)
- **131** [Vistas previas públicas del objeto compartido](131-compartidos-publicos-por-contenido-2026-11-13.md)
- **132** [Visitas de cuenta, juego y canjes de puntos LIVE](132-cuentas-juego-y-canjes-live-2026-11-13.md)
- **133** [Formularios de puntos y herramientas LIVE por visita de cuenta](133-formularios-de-herramientas-live-2026-11-13.md)
- **134** [Último mensaje y diagnóstico de historial](134-ultimo-mensaje-y-diagnostico-de-historial-2026-11-13.md)
- **135** [API de bandeja activada y candidata web pendiente de integración](135-api-bandeja-y-candidata-web-2026-11-14.md)
- **136** [API integrada, compartidos públicos y mandato Word contrastado](136-integracion-api-compartidos-y-mandato-word-2026-11-14.md)
- **137** [Seguidores, Social, asistente y menú web](137-seguidores-social-asistente-y-menu-web-2026-11-14.md)
- **138** [Integración de tonos Android y web desplegada](138-tonos-android-y-web-desplegada-2026-11-14.md)
- **139** [Notificaciones y cierres de una visita LIVE](139-visitas-notificacion-y-cierre-live-2026-11-14.md)
- **140** [Acciones de notificación por visita de llamada](140-notificaciones-visitas-llamadas-2026-11-14.md)
- **141** [Continuación 141: propiedad de cuenta, motor y pantallas LIVE en Android](141-cuentas-motor-y-pantallas-live-2026-11-14.md)
- **142** [Continuación 142: IDE, conectividad y recuperación web](142-ide-conectividad-stickers-y-seguridad-2026-11-14.md)
- **143** [Continuación 143: velocidad del servidor y entorno Android](143-velocidad-servidor-y-entorno-android-2026-11-14.md)
- **144** [Compilación QA, IDE y latencia de medios](144-qa-medios-y-sincronizacion-2026-11-14.md)
- **145** [Medición móvil, avatares y rutas de vídeo](145-medicion-movil-avatares-y-rutas-de-video-2026-11-15.md)
- **146** [Conectividad, Rondas y asistente](146-conectividad-rondas-y-asistente-2026-11-14.md)
- **147** [Carga multimedia, caché y servidor](147-carga-multimedia-cache-y-servidor-2026-11-15.md)
- **148** [Acceso, recuperación y validación por módulo](148-acceso-recuperacion-y-validacion-por-modulo-2026-11-15.md)
- **149** [Host, respaldo y mantenimiento acotado](149-host-respaldo-y-mantenimiento-acotado-2026-11-15.md)

</details>

<details>
<summary>Informes 150–199</summary>

- **150** [Conectividad y enlaces públicos de Novvin](150-conectividad-y-enlaces-publicos-2026-11-15.md)
- **151** [Consultas de autores en Explorar](151-explorar-consultas-de-autores-2026-11-15.md)
- **152** [Cuentas guardadas y salida de Ajustes](152-cuentas-guardadas-y-salida-de-ajustes-2026-11-15.md)
- **153** [Entrega de botellas pendientes](153-entrega-de-botellas-2026-11-15.md)
- **154** [Plan de host vigente después de API153](154-plan-host-vigente-tras-api153-2026-11-15.md)
- **155** [Recuperación por correo, persistencia y salida](155-recuperacion-correo-persistencia-y-salida-2026-11-15.md)
- **156** [Recuperación compartida y escrituras tardías](156-recuperacion-compartida-y-escrituras-tardias-2026-11-15.md)
- **157** [Recuperación confirmada y limpieza local](157-recuperacion-confirmada-y-limpieza-local-2026-11-15.md)
- **158** [Rediseño de Juegos en Android y web](158-playmatch-juegos-estable-2026-11-15.md)
- **159** [Ajustes web de Juegos y validación Android](159-juegos-web-y-validacion-android-2026-11-15.md)
- **161** [161 retomada · Stickers, visibilidad y recuperación de medios](161-stickers-visibilidad-y-recuperacion-2026-11-15.md)
- **162** [Fechas locales y separadores del chat](162-fechas-locales-y-separadores-del-chat-2026-11-15.md)
- **163** [Álbumes y cambio local de día](163-albumes-y-cambio-local-de-dia-2026-11-15.md)
- **165** [Preparación del video visible en Android](165-android-preparacion-del-video-visible-2026-11-16.md)
- **171** [Cierres, precarga, avatares y fondos](171-cierres-precarga-avatares-y-fondos-2026-11-16.md)
- **173** [Google Play: privacidad y solicitud de eliminación](173-google-play-privacidad-y-eliminacion-2026-11-16.md)
- **174** [Comentarios, búsqueda contextual y medios en Android](174-comentarios-busqueda-y-medios-android-2026-11-17.md)
- **175** [Hilos incompletos de comentarios en Videos](175-hilos-incompletos-de-videos-2026-11-17.md)
- **176** [Teclado y desplazamiento de chats en Android](176-teclado-y-desplazamiento-android-2026-11-17.md)
- **177** [Carga, búsqueda y borrado de la biblioteca de Videos](177-carga-y-borrado-biblioteca-videos-2026-11-17.md)
- **178** [Auditoría móvil en curso: sesión, conexión y plazos](178-auditoria-movil-sesion-red-y-plazos-2026-11-17.md)
- **179** [Retiros: cuenta, reintentos duraderos y respuestas de pantalla](179-retiros-sesion-y-reintentos-duraderos-2026-11-17.md)
- **180** [Salas de voz desde grupos](180-salas-de-voz-en-grupos-2026-11-17.md)
- **181** [Continuación 181 · Reportes, cargas parciales y confirmación del servidor](181-reportes-cargas-parciales-y-confirmaciones-2026-11-17.md)
- **182** [Continuación 182 · Saldo confirmado y errores de actualización del monedero](182-saldo-confirmado-y-errores-de-actualizacion-2026-11-17.md)
- **183** [Continuación 183 · Regalos, visitas de sesión y reintentos duraderos](183-regalos-sesion-confirmacion-y-reintentos-2026-11-18.md)
- **184** [Continuación 184 · Ganancias confirmadas y formularios de retiro por visita](184-ganancias-confirmadas-y-formularios-por-visita-2026-11-18.md)
- **185** [Continuación 185 · Escritura efectiva y limpieza fallida de reintentos](185-escritura-efectiva-y-reintentos-tras-limpieza-fallida-2026-11-18.md)
- **186** [Continuación 186 · Historial confirmado, páginas y visita de cuenta](186-historial-confirmado-paginacion-y-visitas-2026-11-18.md)
- **187** [Auditoría integral y criterios de producción de Novvin](187-auditoria-integral-y-criterios-de-produccion-2026-11-18.md)
- **188** [Refresco por visita y disponibilidad de compras confirmada](188-refresco-sesion-y-disponibilidad-confirmada-2026-11-18.md)
- **189** [Compras: cierre, comprobantes y errores seguros](189-compras-ciclo-confirmacion-y-errores-seguros-2026-11-18.md)
- **190** [Revisión jurídica inicial por mercados y evidencia pendiente](190-revision-juridica-inicial-por-mercados-2026-11-18.md)
- **191** [Precio consentido y comprobantes recuperados de regalos](191-precio-consentido-y-comprobantes-de-regalos-2026-11-18.md)
- **192** [Orden de las respuestas de saldo del monedero](192-orden-de-respuestas-de-saldo-2026-11-18.md)
- **193** [Búsqueda por visita de cuenta](193-busqueda-por-visita-de-cuenta-2026-11-18.md)
- **194** [Entrada y salida de salas durante una respuesta tardía](194-entrada-y-salida-vigentes-de-salas-2026-11-18.md)
- **195** [Restauración del registro y contraseñas en Android](195-restauracion-del-registro-en-android-2026-11-18.md)
- **196** [Privacidad de las secciones del perfil en Ubuntu](196-privacidad-de-secciones-del-perfil-2026-11-18.md)
- **197** [Verificación de firmas Android en Windows con configuración regional distinta](197-verificacion-de-firmas-android-en-windows-2026-11-18.md)
- **198** [Bloqueos respetados en los avisos de cumpleaños](198-bloqueos-y-avisos-de-cumpleanos-2026-11-18.md)
- **199** [Candidata Android Novvin 9.1.43 (183)](199-verificacion-de-la-candidata-android-183-2026-11-18.md)

</details>

<details>
<summary>Informes 200–249</summary>

- **200** [Resultado de llamada y cuenta propietaria en Android](200-resultado-y-cuenta-de-llamadas-2026-11-18.md)
- **201** [APK y AAB Android 9.1.43 (183) con correcciones de acceso y salas](201-validacion-android-183-acceso-y-arranque-2026-11-18.md)
- **202** [Primera respuesta en llamadas de grupo y comunidad](202-primera-respuesta-llamadas-colectivas-2026-11-18.md)
- **205** [Sesión propietaria de controles de llamada en Android](205-sesion-de-controles-de-llamada-2026-11-18.md)
- **207** [Privacidad y formato de cumpleaños en Android](207-privacidad-y-formato-de-cumpleanos-2026-11-19.md)
- **208** [Candidata Android y estado de incorporación en Ubuntu](208-candidata-android-y-activacion-api-2026-11-19.md)
- **209** [Fotos y carruseles sin saltos al cargar en el feed Android](209-altura-estable-de-fotos-en-el-feed-2026-11-19.md)
- **210** [Audio y video tras reconectar sala, llamada y directo](210-medios-y-reconexion-en-tres-recorridos-2026-11-19.md)
- **211** [Una aceptación de llamada por cuenta y sesión](211-aceptacion-de-llamadas-por-sesion-2026-11-19.md)
- **212** [Auditoría integral de mensajería (~2 s), medios/video, llamadas multidispositivo, salas de voz, perfil y ajustes](212-auditoria-integral-mensajeria-medios-llamadas-voz-perfil-2026-11-19.md)
- **213** [Auditoría de capacidad, estrés, caos, seguridad defensiva, observabilidad y optimización (Fases 11–15)](213-capacidad-estres-seguridad-observabilidad-2026-11-19.md)
- **214** [Responsable de privacidad y entrega Android del 19 de noviembre](214-responsable-de-privacidad-y-candidata-android-2026-11-19.md)
- **215** [Cumpleaños sin año en los perfiles web](215-cumpleanos-sin-ano-en-perfiles-web-2026-11-19.md)
- **216** [Liberación del anfitrión al terminar un directo](216-liberacion-del-anfitrion-en-redis-2026-11-19.md)
- **219** [Certificación técnica integral: punto de ruptura (1.000 concurrentes), caos, backup/restore, reglas de negocio y fuzzing](219-certificacion-tecnica-breakpoint-caos-seguridad-fuzzing-2026-11-19.md)
- **220** [Certificación final: escalabilidad real con Redis, multi-instancia (Redis Streams), latencia de mensajería, soak, cobertura y seguridad](220-certificacion-escalabilidad-multiinstancia-soak-cobertura-2026-11-19.md)
- **221** [223 · Fortalecimiento de Ciberseguridad, Rehidratación Multi-Instancia de Directos en Redis, Optimización de Rendimiento, Soak Extendido, Limpieza de Código Muerto, QA Web y Certificación Android Release (`9.1.43`)](221-223-fortalecimiento-seguridad-rehidratacion-live-rendimiento-soak-release-2026-11-20.md)
- **224** [Certificación interna independiente de NOVVIN](224-certificacion-independiente-2026-11-20.md)
- **225** [Conversión de documentos y controles de integración](225-conversor-y-controles-de-integracion-2026-11-20.md)
- **226** [Capacidad sostenida, recuperación de PostgreSQL y Android CI](226-capacidad-conmutacion-y-ci-2026-11-20.md)
- **227** [Espacio del runner Android y capacidad de la candidata](227-espacio-ci-y-carga-de-la-candidata-2026-11-20.md)
- **228** [Pruebas condicionales de PostgreSQL, Redis y medios](228-pruebas-condicionales-de-postgresql-redis-y-medios-2026-11-20.md)
- **229** [Recuperación de una copia completa de NOVVIN con sus permisos](229-respaldo-y-restauracion-con-permisos-2026-11-20.md)
- **230** [Una sustitución de avatar durante el respaldo](230-coherencia-de-medios-durante-el-respaldo-2026-11-20.md)
- **231** [Actualización desde el historial de migraciones del Ubuntu activo](231-actualizacion-con-huellas-historicas-de-migracion-2026-11-20.md)
- **232** [Conversor Office, compatibilidad de libxml2 y fidelidad de los PDF](232-conversor-office-compatibilidad-y-fidelidad-2026-11-20.md)
- **233** [Fuentes incrustadas en la vista previa de Office](233-fuentes-incrustadas-del-conversor-office-2026-11-20.md)
- **234** [Precarga del feed tras recuperar el búfer](234-precarga-del-feed-tras-recuperar-el-buffer-2026-11-20.md)
- **235** [Reacciones del feed y primera auditoría de Juegos y Compartir](235-reacciones-y-auditoria-juegos-compartir-2026-11-22.md)
- **236** [Fase 0: estado y criterios de paso de Novvin](236-fase-0-novvin-compartir-juegos-api-2026-11-22.md)
- **237** [Fase 1: referencias de publicaciones en la API de mensajes](237-fase-1-referencias-de-publicaciones-api-2026-11-22.md)
- **238** [Fase 1: compartir publicaciones desde Android](238-fase-1-compartir-publicaciones-android-2026-11-22.md)
- **240** [Confirmación de una reacción cuando se pierde la respuesta](240-confirmacion-de-reacciones-con-respuesta-perdida-2026-11-23.md)
- **241** [Selección del catálogo de PlayMatch](241-playmatch-ficha-vigente-y-evaluacion-ajedrez-2026-11-23.md)
- **242** [Compartir y Reenviar por sesión en web](242-compartir-y-reenviar-por-sesion-web-2026-11-23.md)
- **243** [Editor de stickers y peso de la APK](243-editor-de-stickers-y-peso-apk-2026-11-25.md)
- **244** [Juegos de mesa, presentación de perfil y caducidad de Rondas](244-juegos-de-mesa-perfil-rondas-2026-11-25.md)
- **245** [Recuperación en Juegos y cambios de fase en Rondas](245-recuperacion-juegos-y-transicion-rondas-2026-11-25.md)
- **246** [Cuatro en línea y salas privadas de Juegos](246-juegos-columnas-y-salas-2026-11-26.md)
- **247** [Rediseño de los cinco juegos de mesa](247-diseno-cinco-juegos-de-mesa-2026-11-26.md)
- **248** [Reconstrucción del centro de juegos de Novvin](248-centro-juegos-novvin-2026-11-26.md)
- **249** [Abrir una invitación de Juegos desde su aviso](249-aviso-invitacion-de-juegos-2026-11-26.md)

</details>

<details>
<summary>Informes 250–299</summary>

- **250** [Recuperar una partida de Juegos al volver a Android](250-recuperar-partida-android-2026-11-26.md)
- **251** [Confirmar una jugada cuando se pierde la respuesta](251-confirmar-jugada-android-2026-11-26.md)
- **252** [Sincronización del reloj del ajedrez en línea](252-reloj-ajedrez-android-2026-11-26.md)
- **253** [Cierre y recuperación del torneo semanal de Juegos](253-torneo-semanal-android-2026-11-26.md)
- **254** [Auditoría web y personalización de Juegos · 26 de noviembre de 2026](254-auditoria-web-y-juegos-2026-11-26.md)
- **255** [Rondas al volver a Novvin Android](255-rondas-al-volver-2026-11-26.md)
- **256** [Aviso de actualización de Novvin para Android](256-actualizacion-google-play-2026-11-26.md)
- **257** [Novvin · auditoría de producción y entrada web](257-auditoria-produccion-y-entrada-web-2026-11-27.md)
- **258** [Notificaciones Android, Ajustes web y restauración](258-notificaciones-ajustes-y-restauracion-2026-11-27.md)
- **259** [Novvin 190, dominio de marca y procedencia de Ubuntu](259-novvin-190-dns-y-procedencia-ubuntu-2026-11-27.md)
- **260** [Subidas reanudables durante incidentes de almacenamiento](260-subidas-reanudables-durante-incidentes-2026-11-27.md)
- **261** [Protección de las solicitudes de mensajes durante un despliegue](261-migracion-historica-y-solicitudes-de-mensajes-2026-11-27.md)
- **262** [Novvin Android 9.2.1 con código 191](262-android-191-subidas-y-verificacion-2026-11-27.md)
- **263** [Acciones de notificaciones Android y latencia en el laboratorio Ubuntu](263-acciones-de-notificaciones-android-2026-11-27.md)
- **264** [Lectura visible en Android y diagnóstico de mensajería en Ubuntu](264-lectura-visible-android-y-diagnostico-ubuntu-2026-11-27.md)
- **265** [Novvin Android 9.2.1 con código 192](265-android-192-lectura-y-notificaciones-2026-11-27.md)
- **266** [Consultas de solicitudes de mensajes en Ubuntu](266-indices-y-solicitudes-ubuntu-2026-11-27.md)
- **267** [Estadísticas del panel y ciclo de Rondas en Ubuntu](267-estadisticas-del-panel-y-rondas-2026-11-27.md)
- **268** [Solicitudes de mensajes en la web](268-solicitudes-web-y-validacion-2026-11-27.md)
- **269** [Web activa y APK ARM64 de Android 192](269-web-activa-y-apk-arm64-2026-11-27.md)
- **270** [Confirmación de fragmentos en las subidas de Android](270-offsets-reanudables-android-2026-11-27.md)
- **271** [Novvin Android 9.2.1 con código 193](271-android-193-subidas-reanudables-2026-11-27.md)
- **272** [Compresión de la web y medición de carga en Ubuntu](272-compresion-y-carga-web-2026-11-27.md)
- **273** [Avisos de actualización y novedades en Android](273-avisos-android-2026-11-27.md)
- **274** [Comentarios en el modo invitado de Android](274-comentarios-invitados-2026-11-27.md)
- **275** [Novvin Android 9.2.1 con código 194](275-android-194-2026-11-27.md)
- **276** [Novvin Android 9.2.2 con código 195](276-android-195-busqueda-invitados.md)
- **277** [Modos, invitaciones y tablero de los juegos de mesa](277-juegos-mesa-controles.md)
- **278** [Reacciones durante la partida y recuperación de la búsqueda](278-juegos-reacciones-y-busqueda.md)
- **279** [Recuperación al aceptar invitaciones y reintentar búsquedas](279-juegos-recuperacion-de-invitaciones.md)
- **280** [Confirmación y recuperación de revanchas en línea](280-juegos-confirmacion-de-revanchas.md)
- **281** [Confirmación de mensajes en el chat de la mesa](281-juegos-chat-confirmacion-y-borrador.md)
- **282** [Novvin 9.2.3 (196) y comprobaciones de producción](282-android-196-validacion-de-produccion.md)
- **283** [Acceso web en pantallas cortas](283-acceso-web-pantallas-cortas.md)
- **284** [Partida de ajedrez entre dos sesiones autenticadas](284-juegos-dos-sesiones-y-persistencia.md)
- **285** [Reconexión web y permisos de voz y llamadas](285-voz-y-llamadas-validacion.md)
- **286** [Reconexión de voz en Android](286-android-reconexion-de-voz-nativa.md)
- **287** [Novvin 9.2.4 (197)](287-android-197-validacion.md)
- **288** [Audio web mediante TURN en Ubuntu](288-voz-web-relay-turn.md)
- **289** [Transportes TURN públicos y verificación de relé](289-relay-turn-publico-y-laboratorio.md)
- **290** [Recuperación de adjuntos del chat web ante HTTP 503](290-chat-web-subidas-indisponibles.md)
- **291** [Respaldo Android de preferencias portables y avisos de permisos](291-respaldo-portable-y-avisos-android-2026-11-28.md)
- **292** [Caché acotada para el historial de impresiones del feed](292-feed-cache-lru-bounded-2026-11-28.md)
- **293** [Aviso de Google Play y revisión de lint Android](293-aviso-playstore-y-ciclo-de-vida-2026-11-28.md)
- **294** [Participación en directos con poco espacio](294-live-participacion-ventanas-estrechas-2026-11-28.md)
- **295** [Reloj del torneo en la prueba Android](295-reloj-torneo-en-android-2026-11-28.md)
- **296** [Borradores de encuestas y preguntas de LIVE](296-borradores-independientes-live-2026-11-28.md)
- **297** [Reloj de Rondas en el controlador Android](297-reloj-de-rondas-en-el-controlador-2026-11-28.md)
- **298** [Juegos de mesa, enlaces y vistas de salas en Android](298-juegos-de-mesa-y-recuperacion-de-vistas-2026-11-29.md)
- **299** [Recuperación de la vista de contenido de documentos Android](299-recuperacion-del-contenido-de-documentos-2026-11-29.md)

</details>

<details>
<summary>Informes 300–313</summary>

- **300** [Novvin 9.2.6 (199) y regresión de apartados Android](300-entrega-android-9-2-6-199-2026-11-29.md)
- **301** [Acceso y recuperación tras terminar el proceso Android](301-acceso-y-recuperacion-tras-muerte-de-proceso-2026-11-30.md)
- **302** [Códigos de recuperación fuera del estado guardado de Android](302-codigos-de-recuperacion-fuera-del-estado-guardado-2026-11-30.md)
- **303** [Dado, turnos y chat en la mesa](303-dado-turnos-y-chat-en-la-mesa-2026-11-30.md)
- **304** [Adjuntos de recuperación asistida en Android](304-adjuntos-recuperacion-en-flujo-2026-11-30.md)
- **305** [Portapapeles de recuperación en Android](305-portapapeles-de-recuperacion-android-2026-11-30.md)
- **306** [Contacto con soporte y salida de Ajustes en Android](306-soporte-y-salida-de-ajustes-android-2026-11-30.md)
- **307** [Encontrar la solicitud de eliminación en Ajustes](307-encontrar-la-solicitud-de-eliminacion-android-2026-11-30.md)
- **308** [Conservar el borrador al contactar a Soporte](308-conservar-el-borrador-al-contactar-a-soporte-2026-11-30.md)
- **310** [Sesiones web y cambio de cuenta en Android](310-sesiones-web-y-cambio-de-cuenta-en-android-2026-11-30.md)
- **311** [Enlaces legales en el dominio de Novvin](311-enlaces-legales-en-el-dominio-de-novvin-2026-11-30.md)
- **312** [Niveles de Novvin y acceso a Juegos de mesa](312-niveles-y-acceso-a-juegos-de-mesa-2026-11-30.md)
- **313** [Entrega Android 203 y corrección del borrado administrativo](313-entrega-android-203-y-operacion-2026-12-01.md)

</details>

## Reglas para quien trabaje en este proyecto

- No asumir que “compila” significa “funciona en producción”.
- No declarar listas las llamadas, salas de voz o pantalla compartida sin prueba en Android real, con al menos dos dispositivos y, cuando aplique, en redes diferentes.
- No volver a depender de Supabase como backend principal. Supabase queda como legado histórico/migración, salvo que el dueño del proyecto lo autorice explícitamente.
- No publicar secretos, tokens, llaves Firebase, keystores, `.env`, `secrets.properties` ni credenciales de túneles/TURN.
- Antes de tocar backend de producción, crear backup verificable.
- Antes de subir a Play Store, subir `versionCode`, generar AAB release y probar instalación limpia.
- Para cualquier cambio grande, documentar:
  - qué se cambió;
  - qué se probó;
  - qué queda pendiente;
  - cómo revertir.

## Definiciones rápidas

- **Conéctate**: red social móvil con mensajes, grupos, comunidades, videos, social/feed, perfiles, llamadas, salas de voz y notificaciones.
- **APK/App Android**: cliente principal de producción.
- **Backend Ubuntu**: backend propio desplegado en la mini PC con Ubuntu Server.
- **Mini PC / servidor**: máquina física que aloja Docker, PostgreSQL, API, realtime, signaling, nginx edge, backups y servicios 24/7.
- **Ingreso público actual**: HTTPS mediante Tailscale Funnel en `https://conectate.tail9b267c.ts.net`, comprobado desde IPv4 público sin usar la LAN ni la IP privada de Tailscale. Los documentos de Cloudflare describen el despliegue anterior y una alternativa operativa; no prueban la configuración vigente.
- **DuckDNS TXT discovery**: mecanismo firmado y temporal de transición/recuperación; no sustituye el hostname API estable.
- **TURN/STUN**: infraestructura para que WebRTC pueda conectar audio/video/pantalla entre redes distintas.
- **CGNAT**: restricción del proveedor de internet que impide exponer puertos públicos directamente desde el router.

# Momentos de texto, menciones, destacados y envío de medios

6 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Momentos de texto

**Petición del propietario:** publicar en Momentos algo escrito, con música si se quiere y
mencionando a personas.

### Cómo se usa

1. En la cámara de Momentos hay un modo nuevo, «Texto», junto a «Video» y «Foto». Los chats no
   lo muestran.
2. Abre un editor a pantalla completa:
   - ocho fondos degradados;
   - cuatro estilos de letra;
   - hasta 300 caracteres;
   - al escribir `@` se sugieren personas, sin nombres ambiguos.
3. «Siguiente» lleva al editor habitual: música, audiencia, duración, respuestas y pie de foto.

### Cómo se publica

- El texto se dibuja en el teléfono como una imagen vertical de 1080 × 1920 y se publica como un
  momento de imagen; el texto se envía también aparte (`text_body`).
- Así funciona sin cambios en todo lo que ya muestra momentos: visor, destacados, anillos del
  perfil, widget, web y versiones antiguas de la app (en Play sigue la 203).
- La música funciona como en las fotos: el servidor prepara un fragmento de 6 segundos.
- Lo resuelven `TextMomentComposer.kt`, `TextMomentRenderer.kt` y la opción `onText` de
  `ChatCameraCapture`.

## Menciones en momentos

- **Aviso:** el servidor avisa con el tipo `mention_moment` a quien se menciona con `@` en el
  texto, el pie o el rótulo de cualquier momento.
- **Reglas** (`notifyMomentMentions` en `moments-routes.js`):
  - una mención **nunca amplía la audiencia**: solo se avisa a quien ya puede ver el momento;
  - se respetan los bloqueos;
  - no se avisa al autor;
  - como mucho 8 nombres;
  - el aviso no muestra un correo como nombre.
- **En la app:**
  - el aviso abre el momento;
  - en el visor, las menciones del pie se pueden tocar y las del texto aparecen como botones que
    abren el perfil;
  - los avisos de momentos vencidos se ocultan, igual que los de «nuevo momento».
- **Corrección aparte:** el aviso «Subió un nuevo momento» usaba el correo del autor como nombre
  cuando no tenía nombre visible. Ahora muestra «Usuario».

## Destacados del perfil

### Defecto

Un destacado desaparecía del perfil cuando su momento cumplía las 24 horas. La app y el
servidor solo aceptaban momentos sin vencer, aunque al destacar ya se guarda una copia completa
del momento. Era una regla explícita, con una prueba que lo exigía, pero dejaba los destacados
sin función.

### Corrección

- **Servidor** (`highlightItemsWithReadableMoments` en `postgrest-compat-routes.js`): un
  destacado conserva el momento vencido, pero:
  - **nunca** si el autor lo borró;
  - **nunca** para alguien fuera de la audiencia original del momento (por ejemplo, uno
    compartido solo con ciertas personas no se vuelve público por estar en un destacado
    público).
- **App** (`highlightItemPreviews`): muestra el momento tal como está mientras sigue vivo y, al
  vencer, su copia guardada. Se retiran la regla de vencimiento (`isActiveAt`) y su prueba.
- El recuento de elementos por destacado deja de hacer una consulta adicional de momentos.
- El servidor no borra los momentos vencidos ni sus archivos, solo los que borra su autor o la
  administración, así que la copia sigue siendo válida.

## Envío de vídeos, fotos y documentos

### Vídeos de la sección Vídeos

- **Situación:** ya estaban acotados (45 s, 1080p, 30 fps y 4,5 Mbps, unos 25 MB). El tiempo se
  iba en lo que ocurría **antes** de subir: la detección de marcas de agua (lectura de texto en
  varios recortes de 3 fotogramas, segundos en un teléfono medio) y, después, la miniatura.
- **Cambio:** las dos tareas corren ahora **mientras** se sube el vídeo. Si aparece una marca de
  agua, el vídeo se rechaza igual y su archivo se borra, también en borradores, para que un
  reintento no lo reutilice.

### Vídeos en chats

- **Situación:** se enviaban sin comprimir. El servidor admite hasta 500 MB, y una grabación de
  un minuto en 1080p ronda los 120 MB.
- **Cambio:** los vídeos pesados (desde 16 MB, y por encima de 720p o de unos 3,75 Mbps) se
  convierten a H.264 720p a 2,5 Mbps (unos 19 MB por minuto) y se recortan en la misma pasada.
- **Qué no cambia:**
  - los vídeos ligeros se envían igual que antes;
  - si la conversión falla en el teléfono, se envía el original.

### Fotos en chats

- **Cambio:** se envían a 2048 px y calidad JPEG 85, en lugar de 2560 px y 92: suelen pesar
  aproximadamente la mitad.
- **Recepción:** la burbuja ya cargaba una vista WebP de 1080 px del servidor.

### PDF y documentos

Se suben en streaming, y de forma reanudable desde 6 MB; no se ha cambiado nada.

## Limpieza

Se retira del visor de momentos una versión antigua de unas 580 líneas que estaba comentada.

## Pruebas

### Servidor

- **Suite de la API:** 1.274 pruebas, 0 fallos. Pruebas nuevas:
  - texto del momento (límite, saltos de línea, caracteres de control);
  - menciones (audiencia, bloqueos, autor, duplicados, nombre seguro);
  - elementos de destacados (vencido, borrado, audiencia, propietario).
- **Réplica aislada, momento de texto:** con una persona excluida de la audiencia, la mencionada
  que sí puede verlo recibe el aviso y la excluida no lo recibe ni ve el momento. El texto se
  guarda y vuelve en el feed.
- **Réplica aislada, destacados:**
  - con los momentos vencidos y uno borrado, la dueña ve 2 elementos (sin el borrado) y la
    persona de la audiencia restringida, 2;
  - alguien ajeno ve solo el público;
  - nadie ve el borrado.
- **Suites de punta a punta:**
  - de nuevo **34 de 34** guiones de la API;
  - las 539 llamadas Android tienen ruta, sin excepciones obsoletas.
  - Evidencia: `D:/Novvin-Entregas/evidencias/2026-12-06-momentos-de-texto/`.

### Android

Árbol limpio, Gradle sin conexión:

- **Momentos, notificaciones, directos, destacados y modelos:** 477 pruebas, 0 fallos.
  - Incluyen el dibujo real de la imagen del momento de texto (Robolectric, gráficos nativos)
    y la navegación de `mention_moment`.
- **Mensajes, repositorios y vídeos:** 1.348 pruebas, 0 fallos. Incluyen `ChatVideoCompressionTest`, que decide qué vídeos de chat se comprimen.

## No verificado

- **En teléfono:**
  - el editor de texto;
  - las menciones con cuentas reales;
  - la compresión de vídeos en chats (depende del codificador de cada teléfono; si falla, se
    envía el original);
  - el tiempo real ahorrado al subir vídeos.
- **Web:** muestra los momentos de texto como imagen, pero sus menciones todavía no se pueden
  tocar.
- **Candidata:** irá en la siguiente, que también incluirá los directos por tiempo real (347).

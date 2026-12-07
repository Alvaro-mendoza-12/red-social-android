# Español por defecto y aviso de idioma

6 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Problema

En un teléfono en inglés, portugués, francés, alemán, japonés o chino, la app mezclaba idiomas.
Por ejemplo, la pantalla de inicio de sesión mostraba «Qué bueno verte» junto a «Sign in».

Novvin seguía el idioma del teléfono, pero solo unos 125 textos están traducidos y el resto de la
interfaz está escrita en español.

## Decisión del propietario

- Mostrar la app en español mientras la persona no elija otro idioma.
- Si el teléfono está en un país donde no se habla español, avisarlo y ofrecer el cambio de
  idioma.

## Cambios

### Español por defecto (`AppLocalePreferences`)

- **Android 13 o posterior:**
  - el idioma por aplicación queda en español una sola vez, si ni Novvin ni los Ajustes de Android
    tenían un idioma guardado;
  - si después la persona lo restablece en Ajustes de Android, se respeta.
- **Versiones anteriores:** español cuando no hay elección guardada.
- **Elecciones previas:** se conservan, incluida «Automático» (seguir el teléfono). Solo cambia de
  idioma quien nunca había elegido uno.
- **Primer arranque:** el valor por defecto se aplica al iniciar la aplicación y antes de crear la
  primera pantalla, para que no aparezca un instante en el idioma del teléfono.

### Aviso único (`LanguageSuggestionHost` y `LanguageSuggestionPolicy`)

- **Cuándo aparece:** una sola vez, mientras rige el español por defecto, si se cumplen las dos
  condiciones:
  - el teléfono no está en español;
  - el país detectado no es hispanohablante, o no se puede detectar.
- **Cómo se detecta el país:** SIM, después red móvil y después configuración regional del
  teléfono. No necesita permisos.
- **Idioma del aviso:** el del teléfono (inglés, portugués, francés, alemán, japonés o chino);
  cualquier otro idioma lo lee en inglés.
- **Opciones:**
  - la lista de idiomas, con el del teléfono primero;
  - «Seguir en español».
- **Advertencia:** el aviso dice que algunas pantallas aún se están traduciendo y pueden verse en
  español.
- **Cuándo no aparece:** solo al abrir la app desde el lanzador. Nunca sobre una llamada entrante,
  una notificación ni contenido compartido.

## Pruebas

Pruebas JVM, sin fallos en las de idioma:

- **`AppLocalePreferencesTest`** (Robolectric, Android 14 y Android 9):
  - una instalación nueva empieza en español;
  - si después se restablece en Ajustes de Android, se respeta;
  - se conservan una elección «Automático» anterior y un idioma elegido en Ajustes de Android;
  - el aviso se recuerda una vez mostrado;
  - las pruebas anteriores de migración siguen pasando.
- **`LanguageSuggestionPolicyTest`:**
  - el aviso solo aparece fuera de países hispanohablantes y con el teléfono en otro idioma;
  - el país se toma de SIM, luego red y luego región;
  - el aviso se escribe en el idioma del teléfono o, si no está disponible, en inglés;
  - el idioma del teléfono aparece primero en la lista.

La comprobación en el emulador de la candidata 212 está en el [informe 352](352-candidata-212-2026-12-07.md).

## No verificado

- No se ha visto todavía en un teléfono real con SIM extranjera.
- **Traducción pendiente:** traducir el resto de la interfaz sigue pendiente. Quien elija otro
  idioma verá todavía pantallas en español.

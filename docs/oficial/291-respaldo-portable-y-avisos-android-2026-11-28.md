# Respaldo Android de preferencias portables y avisos de permisos

`StartupPrompts` guarda en `app_prefs.xml` si ya explicó los permisos de notificaciones y de llamadas a pantalla completa, y si ya mostró la guía de batería. Ese estado corresponde al dispositivo actual. Si se restaura en otro teléfono con notificaciones denegadas, la marca podía impedir que Novvin volviera a mostrar la explicación y el permiso.

Retiré `app_prefs.xml` de la allowlist de respaldo Android 11 y anteriores y de los modos de nube y transferencia entre dispositivos Android 12+. Se conservan solo `theme_prefs.xml` y `messages_preferences.xml`. La documentación Android indica que, al especificar inclusiones, el respaldo contiene solo los archivos nombrados. [Reglas oficiales de Auto Backup](https://developer.android.com/identity/data/autobackup).

La prueba `BackupRulesSafetyTest` comprueba los nombres y dominios permitidos en los tres casos. Gradle ejecutó `:app:testDebugUnitTest --tests conectate.com.security.BackupRulesSafetyTest`; compiló las fuentes Kotlin y Java de depuración y de prueba. El XML registra 2 pruebas aprobadas, sin fallos ni errores. La compilación informó avisos preexistentes de Kotlin y manifiesto en otros archivos.

No se hizo una restauración real entre dispositivos, no se ejecutó instrumentación ni se generó una APK/AAB firmada. La revisión integral Android y la validación de producción siguen abiertas.

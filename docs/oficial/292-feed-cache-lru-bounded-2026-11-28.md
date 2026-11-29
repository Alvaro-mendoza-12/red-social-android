# Caché acotada para el historial de impresiones del feed

`FeedSeenHistory` retenía en memoria cada identificador visto durante toda la sesión aunque solo usa esa marca para evitar escrituras SQLite repetidas dentro de 30 segundos. Reemplacé el mapa acumulativo por una caché LRU global limitada a 512 combinaciones de cuenta, superficie e ID. El historial permanente de IDs y recencias en SQLite no cambia.

También declaré como `Any` el arreglo de argumentos del bind SQLite. Esto elimina la advertencia de Kotlin sobre el tipo de intersección inferido entre `String` y `Long` y explicita el contrato de los parámetros enlazados.

`FeedSeenHistoryTest` aprobó 10/10 casos, incluida una regresión que recorre 600 IDs, confirma que la caché de deduplicación evicta la entrada más antigua y comprueba que SQLite conserva el conjunto completo. La compilación Android terminó correctamente después de regenerar `output-metadata.json` de recursos, que estaba truncado por una ejecución interrumpida.

No se ensambló ni firmó un APK/AAB, no se instaló en un dispositivo y no se cerró la revisión integral para producción.

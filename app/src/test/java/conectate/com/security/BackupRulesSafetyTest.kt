package conectate.com.security

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class BackupRulesSafetyTest {
    private val portablePreferences = setOf(
        "sharedpref" to "theme_prefs.xml",
        "sharedpref" to "messages_preferences.xml",
    )
    private val includePattern = Regex("""<include\s+domain="([^"]+)"\s+path="([^"]+)"\s*/>""")

    @Test
    fun legacyBackupOnlyRestoresPortablePreferences() {
        assertEquals(portablePreferences, includedFiles(readRules("backup_rules.xml")))
    }

    @Test
    fun cloudAndDeviceTransferOnlyRestorePortablePreferences() {
        val xml = readRules("data_extraction_rules.xml")
        for (mode in listOf("cloud-backup", "device-transfer")) {
            val content = Regex("<$mode>(.*?)</$mode>", RegexOption.DOT_MATCHES_ALL)
                .find(xml)?.groupValues?.get(1)
            assertNotNull("Missing $mode rule", content)
            assertEquals(portablePreferences, includedFiles(content.orEmpty()))
        }
    }

    private fun readRules(name: String): String = File("src/main/res/xml/$name").readText()

    private fun includedFiles(xml: String): Set<Pair<String, String>> =
        includePattern.findAll(xml).map { match ->
            match.groupValues[1] to match.groupValues[2]
        }.toSet()
}

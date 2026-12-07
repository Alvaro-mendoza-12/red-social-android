package conectate.com.presentation.settings

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageSuggestionPolicyTest {
    private fun suggest(
        default: Boolean = true,
        shown: Boolean = false,
        language: String = "en",
        country: String? = "US",
    ) = LanguageSuggestionPolicy.shouldSuggest(default, shown, language, country)

    @Test fun `suggests once to a phone in another language outside Spanish-speaking countries`() {
        assertTrue(suggest())
        assertTrue(suggest(language = "pt", country = "br"))
        assertFalse(suggest(shown = true))
    }

    @Test fun `stays quiet in Spanish-speaking countries and on Spanish phones`() {
        assertFalse(suggest(country = "CO"))
        assertFalse(suggest(country = "es"))
        assertFalse(suggest(language = "es", country = "US"))
    }

    @Test fun `an unknown country falls back to the phone language`() {
        assertTrue(suggest(country = null))
        assertTrue(suggest(country = "?"))
        assertFalse(suggest(language = "es", country = null))
    }

    @Test fun `never after the person chose a language`() {
        assertFalse(suggest(default = false))
    }

    @Test fun `country comes from SIM, then network, then the regional setting`() {
        assertEquals("BR", LanguageSuggestionPolicy.countryFrom("br", "us", "US"))
        assertEquals("US", LanguageSuggestionPolicy.countryFrom("", null, "us"))
        assertNull(LanguageSuggestionPolicy.countryFrom("", " ", "419"))
    }

    @Test fun `the dialog speaks the phone language or English`() {
        assertEquals("pt", LanguageSuggestionPolicy.dialogLanguageTag(Locale.forLanguageTag("pt-BR")))
        assertEquals("zh-Hant", LanguageSuggestionPolicy.dialogLanguageTag(Locale.forLanguageTag("zh-TW")))
        assertEquals("zh-Hans", LanguageSuggestionPolicy.dialogLanguageTag(Locale.forLanguageTag("zh-CN")))
        assertEquals("en", LanguageSuggestionPolicy.dialogLanguageTag(Locale.forLanguageTag("it-IT")))
    }

    @Test fun `the phone language is offered first and Spanish is left to the keep button`() {
        val supported = listOf("es", "en", "pt", "fr", "de", "ja", "zh-Hans", "zh-Hant")
        assertEquals(listOf("fr", "en", "pt", "de", "ja", "zh-Hans", "zh-Hant"),
            LanguageSuggestionPolicy.languageChoices(supported, Locale.FRANCE))
        assertEquals(listOf("en", "pt", "fr", "de", "ja", "zh-Hans", "zh-Hant"),
            LanguageSuggestionPolicy.languageChoices(supported, Locale.ITALY))
    }
}

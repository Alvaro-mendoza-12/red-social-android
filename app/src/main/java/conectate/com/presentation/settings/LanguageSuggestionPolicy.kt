package conectate.com.presentation.settings

import java.util.Locale

/**
 * Decides when to tell someone that Novvin is in Spanish and in which language to say it.
 *
 * The suggestion appears once, only while the Spanish default is in effect, when the phone is not
 * in Spanish and the detected country is not Spanish-speaking (or no country is known).
 */
internal object LanguageSuggestionPolicy {
    /** Countries where Spanish is an official or majority language. */
    val spanishSpeakingCountries = setOf(
        "AR", "BO", "CL", "CO", "CR", "CU", "DO", "EC", "ES", "GQ", "GT",
        "HN", "MX", "NI", "PA", "PE", "PR", "PY", "SV", "UY", "VE",
    )

    /** Languages with their own dialog text; any other phone language reads it in English. */
    private val dialogLanguages = setOf("en", "pt", "fr", "de", "ja")

    fun shouldSuggest(
        onDefaultLanguage: Boolean,
        alreadyShown: Boolean,
        deviceLanguage: String,
        countryIso: String?,
    ): Boolean {
        if (!onDefaultLanguage || alreadyShown) return false
        if (deviceLanguage.lowercase(Locale.ROOT) == "es") return false
        val country = countryIso?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 }
        return country == null || country !in spanishSpeakingCountries
    }

    /** First usable country: SIM, then mobile network, then the phone's regional setting. */
    fun countryFrom(vararg candidates: String?): String? =
        candidates.firstNotNullOfOrNull { candidate ->
            candidate?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it.all(Char::isLetter) }
        }

    fun dialogLanguageTag(device: Locale): String = when {
        device.language == "zh" ->
            if (device.script == "Hant" || device.country in setOf("TW", "HK", "MO")) "zh-Hant" else "zh-Hans"
        device.language in dialogLanguages -> device.language
        else -> "en"
    }

    /** The phone's own language first, then the rest; Spanish is the "keep" button. */
    fun languageChoices(supported: List<String>, device: Locale): List<String> {
        val others = supported.filter { it != "es" }
        val preferred = dialogLanguageTag(device).takeIf { it in others && device.language != "es" }
        return listOfNotNull(preferred) + others.filter { it != preferred }
    }
}

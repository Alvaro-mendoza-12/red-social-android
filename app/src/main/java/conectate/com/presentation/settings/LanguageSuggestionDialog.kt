package conectate.com.presentation.settings

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.telephony.TelephonyManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import conectate.com.R
import conectate.com.data.local.prefs.AppLocalePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** The phone's language, unaffected by the language chosen for this app. */
private fun deviceLocale(): Locale = Resources.getSystem().configuration.locales[0]

private fun detectCountry(context: Context): String? {
    val telephony = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
    return LanguageSuggestionPolicy.countryFrom(
        runCatching { telephony?.simCountryIso }.getOrNull(),
        runCatching { telephony?.networkCountryIso }.getOrNull(),
        deviceLocale().country,
    )
}

private fun resourcesFor(context: Context, tag: String): Resources =
    context.createConfigurationContext(Configuration(context.resources.configuration).apply {
        setLocale(Locale.forLanguageTag(tag))
    }).resources

/**
 * One-time notice for people outside Spanish-speaking countries: Novvin is in Spanish, and they
 * can pick another language right here. Written in the phone's language so it can be read.
 */
@Composable
fun LanguageSuggestionHost(enabled: Boolean) {
    val context = LocalContext.current
    val activity = context as? Activity
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) {
        if (!enabled || activity == null) return@LaunchedEffect
        visible = withContext(Dispatchers.IO) {
            LanguageSuggestionPolicy.shouldSuggest(
                onDefaultLanguage = AppLocalePreferences.isOnDefaultLanguage(context),
                alreadyShown = AppLocalePreferences.languageSuggestionShown(context),
                deviceLanguage = deviceLocale().language,
                countryIso = detectCountry(context),
            )
        }
    }
    if (!visible || activity == null) return

    val device = remember { deviceLocale() }
    val strings = remember(device) { resourcesFor(context, LanguageSuggestionPolicy.dialogLanguageTag(device)) }
    val choices = remember(device) {
        LanguageSuggestionPolicy.languageChoices(AppLocalePreferences.nativeNames.keys.toList(), device)
    }
    fun keepSpanish() {
        AppLocalePreferences.markLanguageSuggestionShown(context)
        visible = false
    }
    AlertDialog(
        onDismissRequest = { keepSpanish() },
        title = { Text(strings.getString(R.string.language_suggestion_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(strings.getString(R.string.language_suggestion_body), style = MaterialTheme.typography.bodyMedium)
                choices.forEach { tag ->
                    OutlinedButton(
                        onClick = {
                            AppLocalePreferences.markLanguageSuggestionShown(context)
                            visible = false
                            AppLocalePreferences.apply(activity, tag)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(AppLocalePreferences.nativeNames[tag] ?: tag) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { keepSpanish() }) { Text(strings.getString(R.string.language_suggestion_keep)) }
        },
    )
}

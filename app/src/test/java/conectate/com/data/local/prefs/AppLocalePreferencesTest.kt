package conectate.com.data.local.prefs

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AppLocalePreferencesTest {
    private lateinit var context: Context
    private lateinit var previousDefault: Locale
    @Before fun prepare() {
        context = ApplicationProvider.getApplicationContext()
        previousDefault = Locale.getDefault()
        context.getSharedPreferences("app_settings_preferences", Context.MODE_PRIVATE).edit().clear().commit()
        if (Build.VERSION.SDK_INT >= 33) manager().applicationLocales = LocaleList.getEmptyLocaleList()
    }
    @After fun restoreDefault() { Locale.setDefault(previousDefault) }
    private fun manager() = context.getSystemService(LocaleManager::class.java)
    private fun legacyLanguage(tag: String) {
        context.getSharedPreferences("app_settings_preferences", Context.MODE_PRIVATE).edit().putString("app_language", tag).commit()
    }

    @Test fun platformLanguageOverridesAnOlderPrivatePreference() {
        legacyLanguage("es")
        manager().applicationLocales = LocaleList.forLanguageTags("fr")
        assertEquals("fr", AppLocalePreferences.selected(context))
        assertEquals("fr", manager().applicationLocales.toLanguageTags())
    }

    @Test fun anExistingChoiceMigratesOnceAndAPlatformResetIsRespected() {
        legacyLanguage("es")
        AppLocalePreferences.wrap(context)
        assertEquals("es", manager().applicationLocales.toLanguageTags())
        manager().applicationLocales = LocaleList.getEmptyLocaleList()
        AppLocalePreferences.wrap(context)
        assertEquals(AppLocalePreferences.SYSTEM, AppLocalePreferences.selected(context))
        assertTrue(manager().applicationLocales.isEmpty)
    }

    @Test fun aFreshInstallStartsInSpanishAndAPlatformResetIsRespected() {
        // Robolectric keeps per-app locales per LocaleManager instance; Android shares one service.
        val wrapped = AppLocalePreferences.wrap(context)
        assertEquals("es", manager().applicationLocales.toLanguageTags())
        assertEquals("es", wrapped.resources.configuration.locales[0].language)
        assertTrue(AppLocalePreferences.isOnDefaultLanguage(context))
        manager().applicationLocales = LocaleList.getEmptyLocaleList()
        AppLocalePreferences.wrap(context)
        assertTrue(manager().applicationLocales.isEmpty)
        assertFalse(AppLocalePreferences.isOnDefaultLanguage(context))
    }

    @Test fun anEarlierAutomaticChoiceKeepsFollowingThePhone() {
        legacyLanguage(AppLocalePreferences.SYSTEM)
        AppLocalePreferences.wrap(context)
        assertTrue(manager().applicationLocales.isEmpty)
        assertFalse(AppLocalePreferences.isOnDefaultLanguage(context))
    }

    @Test fun aLanguageChosenInAndroidSettingsIsKept() {
        manager().applicationLocales = LocaleList.forLanguageTags("en")
        AppLocalePreferences.wrap(context)
        assertEquals("en", manager().applicationLocales.toLanguageTags())
        assertFalse(AppLocalePreferences.isOnDefaultLanguage(context))
    }

    @Test fun theSuggestionIsRememberedOnceShown() {
        assertFalse(AppLocalePreferences.languageSuggestionShown(context))
        AppLocalePreferences.markLanguageSuggestionShown(context)
        assertTrue(AppLocalePreferences.languageSuggestionShown(context))
    }

    @Test @Config(sdk = [28]) fun olderAndroidStartsInSpanishUntilAChoiceIsMade() {
        val english = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("en-US"))
        })
        assertEquals("es", AppLocalePreferences.selected(context))
        assertEquals("es", AppLocalePreferences.wrap(english).resources.configuration.locales[0].language)
        assertTrue(AppLocalePreferences.isOnDefaultLanguage(context))
        legacyLanguage(AppLocalePreferences.SYSTEM)
        assertEquals(Locale.forLanguageTag("en-US"), AppLocalePreferences.wrap(english).resources.configuration.locales[0])
        assertFalse(AppLocalePreferences.isOnDefaultLanguage(context))
    }

    @Test @Config(sdk = [28]) fun returningToSystemRestoresDefaultFormattingLocale() {
        val systemLocale = Locale.forLanguageTag("en-US")
        val base = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(systemLocale) })
        legacyLanguage("es")
        assertEquals("es", AppLocalePreferences.wrap(base).resources.configuration.locales[0].language)
        assertEquals("es", Locale.getDefault().language)
        legacyLanguage(AppLocalePreferences.SYSTEM)
        assertEquals(systemLocale, AppLocalePreferences.wrap(base).resources.configuration.locales[0])
        assertEquals(systemLocale, Locale.getDefault())
    }
}

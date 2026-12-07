package conectate.com.data.local.prefs

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import java.util.Locale

object AppLocalePreferences {
    private const val PREFS_NAME = "app_settings_preferences"
    private const val KEY_LANGUAGE = "app_language"
    private const val KEY_PLATFORM_LANGUAGE_MIGRATED = "app_language_platform_migrated"
    private const val KEY_DEFAULT_APPLIED = "app_language_default_applied"
    private const val KEY_SUGGESTION_SHOWN = "app_language_suggestion_shown"
    private val migrationLock = Any()
    const val SYSTEM = "system"

    /**
     * Most of the interface is written in Spanish and only part of it is translated, so a phone in
     * another language showed mixed screens. Spanish is the default until the person chooses a
     * language; an explicit choice, including "Automatic", is always kept.
     */
    const val DEFAULT_TAG = "es"
    val supportedTags = setOf(SYSTEM, "es", "en", "pt", "fr", "de", "ja", "zh-Hans", "zh-Hant")

    /** Each language in its own name, in the order the settings list shows them. */
    val nativeNames: Map<String, String> = linkedMapOf(
        "es" to "Español",
        "en" to "English",
        "pt" to "Português",
        "fr" to "Français",
        "de" to "Deutsch",
        "ja" to "日本語",
        "zh-Hans" to "简体中文",
        "zh-Hant" to "繁體中文",
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun selected(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            migrateLegacyLanguage(context)
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (locales.isEmpty) return SYSTEM
            val locale = locales[0]
            val exact = supportedTags.firstOrNull { it.equals(locale.toLanguageTag(), ignoreCase = true) }
            if (exact != null) return exact
            return when (locale.language) {
                "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh-Hant" else "zh-Hans"
                else -> locale.language.takeIf { it in supportedTags } ?: SYSTEM
            }
        }
        return prefs(context).getString(KEY_LANGUAGE, DEFAULT_TAG)?.takeIf { it in supportedTags } ?: DEFAULT_TAG
    }

    /** True while the app shows Spanish only because nobody has chosen a language yet. */
    fun isOnDefaultLanguage(context: Context): Boolean {
        if (prefs(context).contains(KEY_LANGUAGE)) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
        // Empty after the default was applied means the person reset it in Android Settings.
        return !locales.isEmpty && locales[0].language == DEFAULT_TAG
    }

    fun languageSuggestionShown(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SUGGESTION_SHOWN, false)

    fun markLanguageSuggestionShown(context: Context) {
        prefs(context).edit().putBoolean(KEY_SUGGESTION_SHOWN, true).apply()
    }

    /**
     * Android 13+ keeps the per-app language itself. Apply the Spanish default once, only when
     * neither this app nor Android Settings recorded a language for it.
     */
    fun applyDefaultIfUnset(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        migrateLegacyLanguage(context)
        val prefs = prefs(context)
        if (prefs.getBoolean(KEY_DEFAULT_APPLIED, false)) return
        synchronized(migrationLock) {
            if (prefs.getBoolean(KEY_DEFAULT_APPLIED, false)) return
            val manager = context.getSystemService(LocaleManager::class.java)
            if (!prefs.contains(KEY_LANGUAGE) && manager.applicationLocales.isEmpty) {
                manager.applicationLocales = LocaleList.forLanguageTags(DEFAULT_TAG)
            }
            prefs.edit().putBoolean(KEY_DEFAULT_APPLIED, true).apply()
        }
    }

    /** After upgrading Android, migrate once; a later system reset must stay reset. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun migrateLegacyLanguage(context: Context) = synchronized(migrationLock) {
        val prefs = prefs(context)
        if (prefs.getBoolean(KEY_PLATFORM_LANGUAGE_MIGRATED, false)) return@synchronized
        val manager = context.getSystemService(LocaleManager::class.java)
        val legacy = prefs.getString(KEY_LANGUAGE, SYSTEM)?.takeIf { it in supportedTags } ?: SYSTEM
        if (manager.applicationLocales.isEmpty && legacy != SYSTEM) {
            manager.applicationLocales = LocaleList.forLanguageTags(legacy)
        }
        prefs.edit().putBoolean(KEY_PLATFORM_LANGUAGE_MIGRATED, true).apply()
    }

    fun wrap(base: Context): ContextWrapper {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            applyDefaultIfUnset(base)
            // Android owns this configuration, including changes made in system Settings. The
            // first activity after the default is applied can still carry the device language.
            val appLocale = base.getSystemService(LocaleManager::class.java).applicationLocales
                .takeUnless { it.isEmpty }?.get(0)
            val current = base.resources.configuration.locales[0]
            if (appLocale == null || appLocale.language == current.language) return ContextWrapper(base)
            return ContextWrapper(base.createConfigurationContext(Configuration(base.resources.configuration).apply {
                setLocale(appLocale)
                setLayoutDirection(appLocale)
            }))
        }
        val tag = selected(base)
        if (tag == SYSTEM) {
            Locale.setDefault(base.resources.configuration.locales[0])
            return ContextWrapper(base)
        }
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val configuration = Configuration(base.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
        return ContextWrapper(base.createConfigurationContext(configuration))
    }

    fun apply(activity: Activity, tag: String) {
        val normalized = tag.takeIf { it in supportedTags } ?: SYSTEM
        prefs(activity)
            .edit()
            .putString(KEY_LANGUAGE, normalized)
            .putBoolean(KEY_PLATFORM_LANGUAGE_MIGRATED, Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            .putBoolean(KEY_DEFAULT_APPLIED, true)
            .apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = if (normalized == SYSTEM) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(normalized)
            }
            activity.getSystemService(LocaleManager::class.java).applicationLocales = locales
        } else {
            activity.recreate()
        }
    }
}

package io.github.mangi.eta.data.repository

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

class LanguageSettingsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("language_settings", Context.MODE_PRIVATE)

    val supportedLocales: List<Locale> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        supportedLocalesApi33()
    } else {
        listOf(Locale.ENGLISH, Locale.forLanguageTag("zh-Hans"), Locale.forLanguageTag("zh-Hant"))
    }

    fun selectedLocale(): Locale? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        selectedLocaleApi33()
    } else {
        preferences.getString(KEY_SELECTED_LOCALE, null)?.let(Locale::forLanguageTag)
    }

    fun selectLocale(locale: Locale?) {
        require(locale == null || locale in supportedLocales)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            selectLocaleApi33(locale)
        } else {
            preferences.edit().apply {
                if (locale == null) remove(KEY_SELECTED_LOCALE)
                else putString(KEY_SELECTED_LOCALE, locale.toLanguageTag())
            }.apply()
            val configuration = Configuration(appContext.resources.configuration)
            if (locale == null) {
                configuration.setLocales(LocaleList.getDefault())
            } else {
                configuration.setLocale(locale)
            }
            @Suppress("DEPRECATION")
            appContext.resources.updateConfiguration(configuration, appContext.resources.displayMetrics)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun supportedLocalesApi33(): List<Locale> {
        val locales = android.app.LocaleConfig(appContext).supportedLocales ?: LocaleList.getDefault()
        return List(locales.size()) { locales[it] }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun selectedLocaleApi33(): Locale? =
        appContext.getSystemService(android.app.LocaleManager::class.java)
            ?.applicationLocales?.takeIf { !it.isEmpty }?.get(0)

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun selectLocaleApi33(locale: Locale?) {
        val manager = appContext.getSystemService(android.app.LocaleManager::class.java) ?: return
        val locales = if (locale == null) LocaleList.getEmptyLocaleList() else LocaleList(locale)
        if (manager.applicationLocales != locales) manager.applicationLocales = locales
        preferences.edit().remove(KEY_SELECTED_LOCALE).apply()
    }

    private companion object {
        const val KEY_SELECTED_LOCALE = "selected_locale"
    }
}

package com.shield.afr.data

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

object LocaleHelper {
    const val LANG_SYSTEM = "system"
    const val LANG_EN = "en"
    const val LANG_ES = "es"

    fun wrapContext(base: Context): Context {
        val pref = readSavedLanguage(base)
        return applyLanguage(base, pref)
    }

    fun localizedContext(context: Context): Context {
        val pref = readSavedLanguage(context)
        return applyLanguage(context, pref)
    }

    fun resolveLocale(pref: String): Locale = when (pref) {
        LANG_ES -> Locale("es")
        LANG_EN -> Locale.ENGLISH
        else -> {
            val sysLang = Locale.getDefault().language
            if (sysLang.startsWith("es", ignoreCase = true)) Locale("es") else Locale.ENGLISH
        }
    }

    fun nextLanguage(current: String): String = when (current) {
        LANG_SYSTEM -> LANG_EN
        LANG_EN -> LANG_ES
        else -> LANG_SYSTEM
    }

    fun chipLabel(pref: String): String = when (pref) {
        LANG_EN -> "EN"
        LANG_ES -> "ES"
        else -> "Auto"
    }

    private fun readSavedLanguage(context: Context): String {
        val prefs = context.getSharedPreferences(PrefsStore.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("app_language", LANG_SYSTEM) ?: LANG_SYSTEM
    }

    private fun applyLanguage(context: Context, pref: String): Context {
        val targetLocale = resolveLocale(pref)
        val config = Configuration(context.resources.configuration)
        config.setLocale(targetLocale)
        return context.createConfigurationContext(config)
    }
}

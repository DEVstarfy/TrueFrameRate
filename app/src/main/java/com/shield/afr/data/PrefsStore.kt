package com.shield.afr.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class PrefsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("shield_afr_prefs", Context.MODE_PRIVATE)

    var masterEnabled: Boolean
        get() = prefs.getBoolean(KEY_MASTER_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MASTER_ENABLED, value).apply()

    var switchDelaySec: Int
        get() = prefs.getInt(KEY_SWITCH_DELAY_SEC, 2).coerceIn(1, 10)
        set(value) = prefs.edit().putInt(KEY_SWITCH_DELAY_SEC, value.coerceIn(1, 10)).apply()

    var exitDelaySec: Int
        get() = prefs.getInt(KEY_EXIT_DELAY_SEC, 3).coerceIn(1, 15)
        set(value) = prefs.edit().putInt(KEY_EXIT_DELAY_SEC, value.coerceIn(1, 15)).apply()

    var showFpsToast: Boolean
        get() = prefs.getBoolean(KEY_SHOW_FPS_TOAST, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_FPS_TOAST, value).apply()

    var expertMode: Boolean
        get() = prefs.getBoolean(KEY_EXPERT_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_EXPERT_MODE, value).apply()

    var appLanguage: String
        get() = prefs.getString(KEY_APP_LANGUAGE, LocaleHelper.LANG_SYSTEM) ?: LocaleHelper.LANG_SYSTEM
        set(value) = prefs.edit().putString(KEY_APP_LANGUAGE, value).apply()

    fun getRules(): List<AppRule> {
        val raw = prefs.getString(KEY_RULES_JSON, null)
        if (raw.isNullOrBlank()) {
            val defaults = defaultRules()
            saveRules(defaults)
            return defaults
        }
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<AppRule>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    AppRule(
                        packageName = obj.getString("pkg"),
                        displayName = obj.optString("name", obj.getString("pkg")),
                        enabled = obj.optBoolean("enabled", false),
                        pref24 = obj.optNullableDouble("p24", 23.976),
                        pref25 = obj.optNullableDouble("p25", 25.0),
                        pref30 = obj.optNullableDouble("p30", 29.97),
                        pref60 = obj.optNullableDouble("p60", 59.94),
                        fixedModeFps = obj.optNullableDouble("fixed", null),
                        switchMode = parseSwitchMode(obj)
                    )
                )
            }
            list
        } catch (_: Exception) {
            defaultRules()
        }
    }

    fun getRuleMap(): Map<String, AppRule> = getRules().associateBy { it.packageName }

    fun saveRules(rules: List<AppRule>) {
        val arr = JSONArray()
        for (rule in rules) {
            val obj = JSONObject()
            obj.put("pkg", rule.packageName)
            obj.put("name", rule.displayName)
            obj.put("enabled", rule.enabled)
            obj.putNullableDouble("p24", rule.pref24)
            obj.putNullableDouble("p25", rule.pref25)
            obj.putNullableDouble("p30", rule.pref30)
            obj.putNullableDouble("p60", rule.pref60)
            obj.putNullableDouble("fixed", rule.fixedModeFps)
            obj.put("switchMode", rule.switchMode.name)
            arr.put(obj)
        }
        prefs.edit().putString(KEY_RULES_JSON, arr.toString()).apply()
    }

    fun upsertRule(updated: AppRule) {
        val list = getRules().toMutableList()
        val idx = list.indexOfFirst { it.packageName == updated.packageName }
        if (idx >= 0) {
            list[idx] = updated
        } else {
            list.add(updated)
        }
        saveRules(list)
    }

    private fun JSONObject.putNullableDouble(key: String, value: Double?) {
        if (value == null) put(key, JSONObject.NULL) else put(key, value)
    }

    private fun JSONObject.optNullableDouble(key: String, fallback: Double?): Double? {
        if (!has(key)) return fallback
        if (isNull(key)) return null
        return optDouble(key)
    }

    private fun parseSwitchMode(obj: JSONObject): SwitchMode {
        val raw = obj.optString("switchMode", "")
        if (raw.isNotEmpty()) {
            return SwitchMode.entries.firstOrNull { it.name == raw } ?: SwitchMode.DIRECT
        }
        // Migración suave desde la clave anterior "pause"
        return when {
            obj.getString("pkg") == "com.disney.disneyplus" -> SwitchMode.REOPEN
            obj.optBoolean("pause", false) -> SwitchMode.PAUSE
            else -> SwitchMode.DIRECT
        }
    }

    companion object {
        private const val KEY_MASTER_ENABLED = "master_enabled"
        private const val KEY_SWITCH_DELAY_SEC = "switch_delay_sec"
        private const val KEY_EXIT_DELAY_SEC = "exit_delay_sec"
        private const val KEY_SHOW_FPS_TOAST = "show_fps_toast"
        private const val KEY_EXPERT_MODE = "expert_mode"
        private const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_RULES_JSON = "app_rules_json"

        fun defaultRules(): List<AppRule> = listOf(
            // Preconfiguradas ACTIVADAS (streaming sin AFR nativo fiable en Shield)
            // Disney+: modo combinado (fijo 23.976 al abrir + reabrir si un vídeo puntual es 25/30/50 fps)
            AppRule(
                "com.disney.disneyplus",
                "Disney+",
                enabled = true,
                fixedModeFps = 23.976,
                switchMode = SwitchMode.REOPEN
            ),
            AppRule("com.amazon.amazonvideo.livingroom", "Prime Video", enabled = true),
            AppRule("com.google.android.youtube.tv", "YouTube TV", enabled = true),
            AppRule("com.wbd.stream", "Max", enabled = true),
            AppRule("com.apple.atve.androidtv.appletv", "Apple TV", enabled = true),
            AppRule("com.netflix.ninja", "Netflix", enabled = true),
            // Excluidas por defecto (AFR nativo)
            AppRule("org.xbmc.kodi", "Kodi", enabled = false),
            AppRule("net.kodinerds.maven.kodi21", "Kodi (Kodinerds)", enabled = false),
            AppRule("com.plexapp.android", "Plex", enabled = false),
            AppRule("net.gtvbox.videoplayer", "Vimu Media Player", enabled = false),
            AppRule("org.smarttube.stable", "SmartTube", enabled = false),
            AppRule("com.teamsmart.videomanager.tv", "SmartTube Beta", enabled = false),
            AppRule("ar.tvplayer.tv", "TiviMate", enabled = false)
        )
    }
}

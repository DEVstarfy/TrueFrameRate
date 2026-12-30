package com.shield.afr.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class PrefsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var masterEnabled: Boolean
        get() = prefs.getBoolean(KEY_MASTER_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MASTER_ENABLED, value).apply()

    var switchDelaySec: Int
        get() = prefs.getInt(KEY_SWITCH_DELAY_SEC, 0).coerceIn(0, 10)
        set(value) = prefs.edit().putInt(KEY_SWITCH_DELAY_SEC, value.coerceIn(0, 10)).apply()

    var handshakeDelayMs: Int
        get() = prefs.getInt(KEY_HANDSHAKE_DELAY_MS, DEFAULT_HANDSHAKE_DELAY_MS)
            .coerceIn(MIN_HANDSHAKE_DELAY_MS, MAX_HANDSHAKE_DELAY_MS)
            .let { ((it + 250) / HANDSHAKE_STEP_MS) * HANDSHAKE_STEP_MS }
            .coerceIn(MIN_HANDSHAKE_DELAY_MS, MAX_HANDSHAKE_DELAY_MS)
        set(value) = prefs.edit().putInt(
            KEY_HANDSHAKE_DELAY_MS,
            value.coerceIn(MIN_HANDSHAKE_DELAY_MS, MAX_HANDSHAKE_DELAY_MS)
        ).apply()

    var exitDelaySec: Int
        get() = prefs.getInt(KEY_EXIT_DELAY_SEC, 3).coerceIn(1, 15)
        set(value) = prefs.edit().putInt(KEY_EXIT_DELAY_SEC, value.coerceIn(1, 15)).apply()

    var showFpsToast: Boolean
        get() = prefs.getBoolean(KEY_SHOW_FPS_TOAST, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_FPS_TOAST, value).apply()

    var osdTimeout: OsdTimeout by enumPref("badge_timeout", OsdTimeout.SEC_3)
    var osdPosition: OsdPosition by enumPref("badge_position", OsdPosition.TOP_LEFT)
    var osdStyle: OsdStyle by enumPref("badge_style", OsdStyle.EXACT)
    var osdSize: OsdSize by enumPref("badge_size", OsdSize.MEDIUM)
    var osdOpacity: OsdOpacity by enumPref("badge_opacity", OsdOpacity.P85)
    var osdWhen: OsdWhen by enumPref("badge_when", OsdWhen.EVERY_VIDEO)
    var speedPreset: SpeedPreset by enumPref("speed_preset", SpeedPreset.BALANCED)
    var episodePolicy: EpisodePolicy by enumPref("episode_policy", EpisodePolicy.SMART)

    /** Seconds the badge waits, so it doesn't cover an app's own title or rating. */
    var osdDelaySec: Int
        get() = prefs.getInt("badge_delay_sec", 0).coerceIn(0, 6)
        set(value) = prefs.edit().putInt("badge_delay_sec", value.coerceIn(0, 6)).apply()

    var correctWhilePlaying: Boolean
        get() = prefs.getBoolean("correct_while_playing", true)
        set(value) = prefs.edit().putBoolean("correct_while_playing", value).apply()

    var rememberRates: Boolean
        get() = prefs.getBoolean("remember_rates", true)
        set(value) = prefs.edit().putBoolean("remember_rates", value).apply()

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
                val pkg = obj.getString("pkg")
                val rawName = obj.optString("name", pkg)
                val migratedName = if (pkg == "com.google.android.youtube.tv" && rawName == "YouTube TV") {
                    "YouTube (Android TV)"
                } else {
                    rawName
                }
                list.add(
                    AppRule(
                        packageName = pkg,
                        displayName = migratedName,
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

    /**
     * Returns all saved rules merged with any missing default presets so that installing
     * a preset app later (e.g. Netflix, Apple TV, Max) automatically uses its default rule.
     */
    fun getRuleMap(): Map<String, AppRule> {
        val map = linkedMapOf<String, AppRule>()
        for (rule in getRules()) {
            map[rule.packageName] = rule
        }
        for (preset in defaultRules()) {
            map.putIfAbsent(preset.packageName, preset)
        }
        return map
    }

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
        // Older settings used a "pause" key
        return when {
            obj.getString("pkg") == "com.disney.disneyplus" -> SwitchMode.REOPEN
            obj.optBoolean("pause", false) -> SwitchMode.PAUSE
            else -> SwitchMode.DIRECT
        }
    }

    private inline fun <reified T : Enum<T>> enumPref(key: String, default: T) =
        object : ReadWriteProperty<Any?, T> {
            override fun getValue(thisRef: Any?, property: KProperty<*>): T {
                val raw = prefs.getString(key, null)
                return enumValues<T>().firstOrNull { it.name == raw } ?: default
            }

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) =
                prefs.edit().putString(key, value.name).apply()
        }

    companion object {
        const val PREFS_NAME = "trueframerate_prefs"
        const val MIN_HANDSHAKE_DELAY_MS = 1_500
        const val MAX_HANDSHAKE_DELAY_MS = 6_000
        const val HANDSHAKE_STEP_MS = 500
        const val DEFAULT_HANDSHAKE_DELAY_MS = 2_500

        private const val KEY_MASTER_ENABLED = "master_enabled"
        private const val KEY_SWITCH_DELAY_SEC = "switch_delay_sec"
        private const val KEY_HANDSHAKE_DELAY_MS = "handshake_delay_ms"
        private const val KEY_EXIT_DELAY_SEC = "exit_delay_sec"
        private const val KEY_SHOW_FPS_TOAST = "show_fps_toast"
        private const val KEY_EXPERT_MODE = "expert_mode"
        private const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_RULES_JSON = "app_rules_json"

        fun defaultRules(): List<AppRule> = listOf(
            // On by default: these apps don't match the rate themselves on the Shield
            // Disney+ closes its player if the rate changes mid-video, so it is set when the app
            // opens. A video too fast for 23.976 Hz is reopened once at the normal rate.
            AppRule(
                "com.disney.disneyplus",
                "Disney+",
                enabled = true,
                fixedModeFps = 23.976,
                switchMode = SwitchMode.REOPEN
            ),
            AppRule("com.amazon.amazonvideo.livingroom", "Prime Video", enabled = true),
            AppRule("com.google.android.youtube.tv", "YouTube (Android TV)", enabled = true),
            AppRule("com.wbd.stream", "Max", enabled = true),
            AppRule("com.apple.atve.androidtv.appletv", "Apple TV", enabled = true),
            AppRule("com.netflix.ninja", "Netflix", enabled = true),
            // Off by default: these match the rate themselves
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

package com.shield.afr.data

enum class AdbState(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting…"),
    WAITING_AUTH("Waiting for approval"),
    CONNECTED("Connected"),
    ERROR("Error")
}

enum class FpsMethod(val label: String) {
    NONE("—"),
    LATENCY("latency"),
    TIMESTATS("timestats"),
    REMEMBERED("remembered"),
    FIXED("fixed"),
    TEST("test")
}

enum class FpsFamily(val label: String, val defaultTarget: Double?) {
    F24("24", 23.976),
    F25("25", 25.0),
    F30("30", 29.97),
    F50("50", 50.0),
    F60("60", 59.94);

    fun options(): List<Double?> = when (this) {
        F24 -> listOf(23.976, 24.0, null)
        F25 -> listOf(25.0, 50.0, null)
        F30 -> listOf(29.97, 30.0, null)
        F50 -> listOf(50.0, null)
        F60 -> listOf(59.94, 60.0, null)
    }
}

data class DisplayModeInfo(
    val id: Int,
    val width: Int,
    val height: Int,
    val fps: Double
) {
    fun formatResolutionShort(): String = when {
        width >= 3840 || height >= 2160 -> "4K"
        width >= 1920 || height >= 1080 -> "1080p"
        width >= 1280 || height >= 720 -> "720p"
        height >= 576 -> "576p"
        height >= 480 -> "480p"
        else -> "${width}×${height}"
    }

    fun formatShort(): String = "${width}×${height} · ${formatFps(fps)} Hz · #$id"
}

data class PlaybackSession(
    val packageName: String,
    val sessionTag: String,
    val active: Boolean,
    val state: Int,
    val speed: Float,
    val description: String,
    val positionMs: Long = 0L
) {
    val sessionKey: String
        get() = "$packageName|${description.ifBlank { sessionTag }}"

    val isPlayingStable: Boolean
        get() = active && state == 3 && speed in 0.95f..1.05f

    fun stateLabel(): String = when (state) {
        0 -> "NONE (0)"
        1 -> "STOPPED (1)"
        2 -> "PAUSED (2)"
        3 -> "PLAYING (3)"
        4 -> "FFWD (4)"
        5 -> "REW (5)"
        6 -> "BUFFERING (6)"
        7 -> "ERROR (7)"
        8 -> "CONNECTING (8)"
        9 -> "SKIP_PREV (9)"
        10 -> "SKIP_NEXT (10)"
        11 -> "SKIP_QUEUE (11)"
        else -> "STATE ($state)"
    }
}

enum class SwitchMode { DIRECT, PAUSE, REOPEN }

enum class OsdTimeout(val durationMs: Long) {
    SEC_2(2_000L),
    SEC_3(3_000L),
    SEC_5(5_000L),
    SEC_10(10_000L),
    ALWAYS(0L);

    fun next(): OsdTimeout = entries[(ordinal + 1) % entries.size]
}

enum class OsdPosition {
    TOP_LEFT, TOP_CENTER, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT;

    val isTop: Boolean get() = ordinal < 3

    fun next(): OsdPosition = entries[(ordinal + 1) % entries.size]
}

/** EXACT shows 23.976 Hz, ROUNDED shows 24 Hz, DETAILED adds the video rate and resolution. */
enum class OsdStyle {
    EXACT, ROUNDED, DETAILED;

    fun next(): OsdStyle = entries[(ordinal + 1) % entries.size]
}

enum class OsdSize(val scale: Float) {
    SMALL(0.85f), MEDIUM(1f), LARGE(1.25f);

    fun next(): OsdSize = entries[(ordinal + 1) % entries.size]
}

enum class OsdOpacity(val percent: Int) {
    P60(60), P75(75), P85(85), P100(100);

    fun next(): OsdOpacity = entries[(ordinal + 1) % entries.size]
}

/** CHANGES skips the badge when the TV was already at the right rate. */
enum class OsdWhen {
    EVERY_VIDEO, CHANGES, PROBLEMS;

    fun next(): OsdWhen = entries[(ordinal + 1) % entries.size]
}

enum class SpeedPreset(val activeMs: Long, val lockedMs: Long, val idleMs: Long) {
    FAST(120L, 750L, 1_500L),
    BALANCED(250L, 1_000L, 2_000L),
    LIGHT(600L, 2_000L, 3_000L);

    fun next(): SpeedPreset = entries[(ordinal + 1) % entries.size]
}

/** SMART keeps the rate between episodes unless the next one doesn't fit. */
enum class EpisodePolicy {
    SMART, ALWAYS_MEASURE;

    fun next(): EpisodePolicy = entries[(ordinal + 1) % entries.size]
}

data class AppRule(
    val packageName: String,
    val displayName: String,
    val enabled: Boolean,
    val pref24: Double? = 23.976,
    val pref25: Double? = 25.0,
    val pref30: Double? = 29.97,
    val pref60: Double? = 59.94,
    val fixedModeFps: Double? = null,
    val switchMode: SwitchMode = SwitchMode.DIRECT
) {
    fun targetForFamily(family: FpsFamily): Double? = when (family) {
        FpsFamily.F24 -> pref24
        FpsFamily.F25 -> pref25
        FpsFamily.F30 -> pref30
        FpsFamily.F50 -> 50.0
        FpsFamily.F60 -> pref60
    }

    fun withFamilyTarget(family: FpsFamily, target: Double?): AppRule = when (family) {
        FpsFamily.F24 -> copy(pref24 = target)
        FpsFamily.F25 -> copy(pref25 = target)
        FpsFamily.F30 -> copy(pref30 = target)
        FpsFamily.F50 -> this
        FpsFamily.F60 -> copy(pref60 = target)
    }
}

data class AfrSnapshot(
    val masterEnabled: Boolean = true,
    val adbState: AdbState = AdbState.DISCONNECTED,
    val adbDetail: String = "",
    val overlayAllowed: Boolean = false,
    val activePackage: String = "—",
    val activeAppName: String = "",
    val playing: Boolean = false,
    val playbackState: String = "—",
    val measuredFps: Double? = null,
    val detectedFamily: FpsFamily? = null,
    val fpsMethod: FpsMethod = FpsMethod.NONE,
    val activeMode: DisplayModeInfo? = null,
    val sessionLocked: Boolean = false,
    val testRunning: Boolean = false,
    val conflict: Conflict = Conflict.NONE,
    val singleModeDisplay: Boolean = false,
    val lastDetectedApp: String = "",
    val lastDetectedFps: Double? = null,
    val lastDetectedMethod: FpsMethod = FpsMethod.NONE,
    val lastDetectedTargetFps: Double? = null,
    val lastDecisionMs: Long? = null,
    /** Changes whenever a setting does, so screens redraw. */
    val revision: Int = 0
)

enum class Conflict { NONE, REFRESH_RATE_APP, ORIGINAL_SHIELD_AFR }

enum class LogLevel(val code: String) {
    INFO("INFO"),
    OK("OK"),
    WARN("WARN"),
    ERR("ERR")
}

data class LogEntry(
    val timestamp: String,
    val level: LogLevel,
    val message: String
)

fun formatFps(fps: Double): String {
    return when {
        kotlin.math.abs(fps - 23.976) < 0.015 -> "23.976"
        kotlin.math.abs(fps - 24.0) < 0.015 -> "24.000"
        kotlin.math.abs(fps - 25.0) < 0.015 -> "25.000"
        kotlin.math.abs(fps - 29.97) < 0.015 -> "29.970"
        kotlin.math.abs(fps - 30.0) < 0.015 -> "30.000"
        kotlin.math.abs(fps - 50.0) < 0.015 -> "50.000"
        kotlin.math.abs(fps - 59.94) < 0.015 -> "59.940"
        kotlin.math.abs(fps - 60.0) < 0.015 -> "60.000"
        else -> String.format(java.util.Locale.US, "%.3f", fps)
    }
}

fun formatTargetChip(target: Double?): String = when {
    target == null -> "No"
    kotlin.math.abs(target - 23.976) < 0.01 -> "23.976"
    kotlin.math.abs(target - 24.0) < 0.01 -> "24"
    kotlin.math.abs(target - 25.0) < 0.01 -> "25"
    kotlin.math.abs(target - 29.97) < 0.01 -> "29.97"
    kotlin.math.abs(target - 30.0) < 0.01 -> "30"
    kotlin.math.abs(target - 50.0) < 0.01 -> "50"
    kotlin.math.abs(target - 59.94) < 0.01 -> "59.94"
    kotlin.math.abs(target - 60.0) < 0.01 -> "60"
    else -> String.format(java.util.Locale.US, "%.2f", target)
}

fun formatSecondsHalfStep(delayMs: Int): String {
    val sec = delayMs / 1000.0
    return String.format(java.util.Locale.US, "%.1f s", sec)
}

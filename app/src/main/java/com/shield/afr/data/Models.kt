package com.shield.afr.data

enum class AdbState(val label: String) {
    DISCONNECTED("Desconectado"),
    CONNECTING("Conectando…"),
    WAITING_AUTH("Esperando autorización"),
    CONNECTED("Conectado"),
    ERROR("Error")
}

enum class FpsMethod(val label: String) {
    NONE("—"),
    LATENCY("latency"),
    TIMESTATS("timestats"),
    FIXED("fijo"),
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
    val description: String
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

data class FpsSample(
    val fps: Double,
    val method: FpsMethod,
    val frameCount: Int,
    val layerName: String
)

enum class SwitchMode(val label: String, val shortLabel: String) {
    DIRECT("Directo", "Directo"),
    PAUSE("Pausa → Cambio", "Pausa"),
    REOPEN("Atrás → Cambio → OK", "Reabrir")
}

enum class OsdTimeout(val durationMs: Long, val label: String) {
    ALWAYS(0L, "Siempre"),
    SEC_5(5_000L, "5 s"),
    SEC_10(10_000L, "10 s"),
    SEC_15(15_000L, "15 s");

    fun next(): OsdTimeout {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

enum class OsdPosition {
    BOTTOM,
    TOP;

    fun next(): OsdPosition = if (this == BOTTOM) TOP else BOTTOM
}

enum class OsdStyle {
    COMPACT,
    DETAILED;

    fun next(): OsdStyle = if (this == COMPACT) DETAILED else COMPACT
}

enum class Fine24pEstimate {
    NONE,
    INSUFFICIENT_FRAMES,
    PROBABLY_23976,
    PROBABLY_24000
}

data class Fine24pAnalysis(
    val estimate: Fine24pEstimate,
    val frameCount: Int,
    val doublets22Count: Int,
    val doublets33Count: Int,
    val vsyncHz: Double
)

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
    val playbackState: String = "—",
    val measuredFps: Double? = null,
    val detectedFamily: FpsFamily? = null,
    val fpsMethod: FpsMethod = FpsMethod.NONE,
    val activeMode: DisplayModeInfo? = null,
    val baseMode: DisplayModeInfo? = null,
    val overlayAppliedModeId: Int? = null,
    val sessionLocked: Boolean = false,
    val testRunning: Boolean = false,
    val conflictDetected: Boolean = false,
    val switchDelaySec: Int = 2,
    val handshakeDelayMs: Int = 2_500,
    val exitDelaySec: Int = 3,
    val singleModeDisplay: Boolean = false,
    val supportedRefreshRateCount: Int = 0,
    val lastDetectedApp: String = "",
    val lastDetectedFps: Double? = null,
    val lastDetectedMethod: FpsMethod = FpsMethod.NONE,
    val lastDetectedTargetFps: Double? = null,
    val showFpsToast: Boolean = true,
    val osdTimeout: OsdTimeout = OsdTimeout.SEC_5,
    val osdPosition: OsdPosition = OsdPosition.BOTTOM,
    val osdStyle: OsdStyle = OsdStyle.DETAILED,
    val fine24pAnalysis: Fine24pAnalysis? = null,
    val expertMode: Boolean = false
)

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

package com.shield.afr.core

import com.shield.afr.data.AppRule
import com.shield.afr.data.DisplayModeInfo
import com.shield.afr.data.EpisodePolicy
import com.shield.afr.data.FpsFamily
import com.shield.afr.data.FpsMethod
import com.shield.afr.data.LogLevel
import com.shield.afr.data.PlaybackSession
import com.shield.afr.data.SpeedPreset
import com.shield.afr.data.SwitchMode
import com.shield.afr.data.formatFps
import kotlin.math.abs

data class EngineSettings(
    val enabled: Boolean = true,
    val preset: SpeedPreset = SpeedPreset.BALANCED,
    val extraDelayMs: Long = 0L,
    val handshakeMs: Long = 2_500L,
    val exitMs: Long = 3_000L,
    val episodes: EpisodePolicy = EpisodePolicy.SMART,
    val correctWhilePlaying: Boolean = true,
    val remember: Boolean = true,
    val rules: Map<String, AppRule> = emptyMap()
)

enum class EnginePhase { OFF, IDLE, APP_OPEN, MEASURING, LOCKED }

data class EngineStatus(
    val phase: EnginePhase = EnginePhase.IDLE,
    val packageName: String? = null,
    val session: PlaybackSession? = null,
    val family: FpsFamily? = null,
    val measuredFps: Double? = null,
    val method: FpsMethod = FpsMethod.NONE,
    val targetFps: Double? = null,
    val display: DisplaySnapshot? = null,
    val lastDecisionMs: Long? = null
)

sealed class BadgeEvent {
    data class Switching(val fromHz: Double, val toHz: Double) : BadgeEvent()
    data class Matched(val hz: Double, val changed: Boolean) : BadgeEvent()
    data class Problem(val hz: Double, val videoFps: Double) : BadgeEvent()
}

/** Everything the engine needs from Android. Kept small so the engine can be simulated. */
interface EngineHost {
    /** Monotonic clock shared with SurfaceFlinger's present times. */
    fun nowMs(): Long
    suspend fun sleep(ms: Long)
    suspend fun shell(command: String): String?
    fun applyMode(modeId: Int, reason: String): Boolean
    fun restoreBase(reason: String)
    fun badge(event: BadgeEvent)
    fun log(level: LogLevel, message: String)
    fun recall(key: String): FpsFamily?
    fun remember(key: String, family: FpsFamily)
}

/**
 * TrueFrameRate's switching logic. Call [tick] in a loop; it returns how long to wait before the next
 * call. Not thread-safe: use it from a single coroutine.
 */
class RateEngine(private val host: EngineHost) {

    private class Lock(
        val pkg: String,
        var key: String,
        val modeId: Int?,
        val family: FpsFamily?,
        val fixed: Boolean,
        val hz: Double,
        val sinceMs: Long
    ) {
        /** Present times before this belong to the old mode or are HDMI settling. */
        var framesFromMs = sinceMs
        var seenPlaying = false
        var graceUntilMs = 0L
        var exitSinceMs = 0L
        var nextCheckMs = 0L
        var slowerFamily: FpsFamily? = null
        var slowerSinceMs = 0L
        var fasterSinceMs = 0L
        var stats: Stats? = null
        /** First counter reading of this video, for spotting small differences like 25 on 24. */
        var firstStats: Stats? = null
        var slowReadings = 0
        var settledMs = 0L
        var lastPlayMs = 0L
        var remembered = false

        /** Checks left at the short interval, right after a video change. */
        var quickChecks = 0

        /** A fixed-rate app reopened at the base rate because this video was too fast for it. */
        var escalated = false
    }

    private class Stats(val total: Long, val dropped: Long, val averageFps: Double, val atMs: Long)

    private var display: DisplaySnapshot? = null
    private var displayAtMs = NEVER
    private var foreground: String? = null
    private var foregroundAtMs = NEVER

    private var lock: Lock? = null
    private var lastMediaPollMs = NEVER
    private var lastPosition = 0L

    // Per-content state
    private var contentKey: String? = null
    private var contentStartMs = 0L
    private var corrections = 0
    private var holdBase = false
    private val reopened = LinkedHashMap<String, Long>()
    private val directFailures = HashMap<String, Int>()

    // Measurement state
    private var measuringKey: String? = null
    private var measureFromMs = 0L
    private var measureStartMs = 0L
    private var statsArmed = false
    private var pending: CadenceDetector.Reading? = null
    private var pendingStats: Pair<FpsFamily, Long>? = null
    private var layer: String? = null
    private var warnedNoFrames = false

    var status = EngineStatus()
        private set

    val isHoldingMode: Boolean get() = lock?.modeId != null

    fun reset(reason: String) {
        if (lock?.modeId != null) host.restoreBase(reason)
        lock = null
        endMeasurement()
        contentKey = null
        displayAtMs = NEVER
        status = status.copy(phase = EnginePhase.IDLE, session = null, family = null, measuredFps = null, targetFps = null)
    }

    suspend fun tick(s: EngineSettings): Long {
        val now = host.nowMs()
        val base = display == null || now - displayAtMs >= if (lock == null) 10_000L else 30_000L
        if (base) refreshDisplay()
        val d = display ?: return s.preset.idleMs

        if (!s.enabled || d.isSingleModeDisplay) {
            if (lock != null || measuringKey != null) reset(if (s.enabled) "display has one refresh rate" else "turned off")
            status = status.copy(phase = EnginePhase.OFF, display = d)
            return s.preset.idleMs
        }
        return if (lock != null) tickLocked(s) else tickUnlocked(s)
    }

    // ------------------------------------------------------------------ waiting and measuring

    private suspend fun tickUnlocked(s: EngineSettings): Long {
        val now = host.nowMs()
        if (now - foregroundAtMs >= FOREGROUND_MS) refreshForeground()
        val rule = foreground?.let { s.rules[it] }?.takeIf { it.enabled }
        if (rule == null) {
            endMeasurement()
            contentKey = null
            lastMediaPollMs = NEVER
            status = EngineStatus(EnginePhase.IDLE, foreground, display = display)
            return s.preset.idleMs
        }

        if (rule.fixedModeFps != null) {
            val mode = display?.findMode(rule.fixedModeFps)
            if (mode != null) {
                lockFixed(rule, mode)
                return s.preset.activeMs
            }
        }

        val previousPoll = lastMediaPollMs
        val session = pollMedia(rule.packageName) ?: run {
            endMeasurement()
            status = EngineStatus(EnginePhase.APP_OPEN, rule.packageName, display = display)
            return s.preset.activeMs
        }
        if (!session.isPlayingStable) {
            endMeasurement()
            status = EngineStatus(EnginePhase.APP_OPEN, rule.packageName, session, display = display)
            return s.preset.activeMs
        }

        val t = host.nowMs()
        if (session.sessionKey != contentKey) newContent(session.sessionKey, t)
        if (holdBase) {
            // This title keeps changing rate; the base mode is the safest place to stay.
            lockWithoutSwitch(rule, session, null)
            return s.preset.lockedMs
        }
        if (measuringKey != session.sessionKey) {
            // Frames shown since the previous poll already belong to this video.
            beginMeasurement(session.sessionKey, t, if (previousPoll == NEVER) t else previousPoll)
            val known = if (s.remember && session.description.isNotBlank()) host.recall(session.sessionKey) else null
            if (known != null) {
                log(LogLevel.INFO, "${rule.displayName}: known video, using ${known.label} fps")
                decide(s, rule, session, known, CadenceDetector.nominal(known), FpsMethod.REMEMBERED)
                return s.preset.activeMs
            }
        }

        val result = measure(rule.packageName)
        status = EngineStatus(EnginePhase.MEASURING, rule.packageName, session, display = display)
        if (result != null && host.nowMs() - measureStartMs >= s.extraDelayMs) {
            val took = host.nowMs() - measureStartMs
            log(LogLevel.INFO, "${rule.displayName}: ${result.first.label} fps family in $took ms (${result.third.label})")
            status = status.copy(lastDecisionMs = took)
            decide(s, rule, session, result.first, result.second, result.third)
        }
        return s.preset.activeMs
    }

    private fun newContent(key: String, now: Long) {
        contentKey = key
        contentStartMs = now
        corrections = 0
        holdBase = false
    }

    private fun beginMeasurement(key: String?, now: Long, framesFrom: Long) {
        measuringKey = key
        measureStartMs = now
        measureFromMs = framesFrom
        statsArmed = false
        pending = null
        pendingStats = null
        layer = null
        warnedNoFrames = false
    }

    private fun endMeasurement() = beginMeasurement(null, 0L, 0L)

    /** Returns family, fps and method once two independent readings agree. */
    private suspend fun measure(pkg: String): Triple<FpsFamily, Double, FpsMethod>? {
        if (!statsArmed) {
            // Start the backup counter now so it already has data if the main method stays empty.
            host.shell("dumpsys SurfaceFlinger --timestats -clear -enable")
            statsArmed = true
        }
        val hz = display?.activeMode?.fps ?: return null
        val times = frames(pkg, measureFromMs)
        if (times.isNotEmpty()) {
            val reading = CadenceDetector.read(times, hz)
            val before = pending
            if (reading == null) {
                pending = null
                return null
            }
            if (before == null || before.family != reading.family) {
                pending = reading
                return null
            }
            val fresh = times.count { it > before.newestNs }
            val needed = if (reading.pattern && before.pattern) CONFIRM_PATTERN else CONFIRM_AVERAGE
            if (fresh < needed) return null
            return Triple(reading.family, reading.fps, FpsMethod.LATENCY)
        }

        val waited = host.nowMs() - measureStartMs
        if (waited < STATS_AFTER_MS) return null
        val stats = readStats(pkg) ?: run {
            if (!warnedNoFrames && waited > 8_000L) {
                warnedNoFrames = true
                log(LogLevel.WARN, "No frame data from $pkg yet, still trying")
            }
            return null
        }
        if (stats.total < STATS_MIN_FRAMES) return null
        val family = familyFromStats(stats.averageFps) ?: return null
        val before = pendingStats
        if (before == null || before.first != family) {
            pendingStats = family to stats.total
            return null
        }
        if (stats.total - before.second < CONFIRM_AVERAGE) return null
        return Triple(family, stats.averageFps, FpsMethod.TIMESTATS)
    }

    // ------------------------------------------------------------------ switching

    private suspend fun decide(
        s: EngineSettings,
        rule: AppRule,
        session: PlaybackSession,
        family: FpsFamily,
        fps: Double,
        method: FpsMethod,
        correcting: Boolean = false
    ) {
        endMeasurement()
        val target = rule.targetForFamily(family)
        status = status.copy(family = family, measuredFps = fps, method = method, targetFps = target)
        if (target == null) {
            log(LogLevel.INFO, "${rule.displayName}: ${family.label} fps is set to not switch")
            lockWithoutSwitch(rule, session, family)
            return
        }
        refreshDisplay()
        val current = display?.activeMode
        val mode = display?.findMode(target)
        if (current == null || mode == null) {
            log(LogLevel.WARN, "No ${formatFps(target)} Hz mode at this resolution")
            lockWithoutSwitch(rule, session, family)
            current?.let { host.badge(BadgeEvent.Problem(it.fps, fps)) }
            return
        }
        if (current.id == mode.id) {
            // Hold it explicitly, so another app's request can't move it mid-video.
            if (!host.applyMode(mode.id, "${rule.displayName} already at ${formatFps(mode.fps)} Hz")) return
            engage(rule, session, mode, family, settle = 0L)
            host.badge(BadgeEvent.Matched(mode.fps, changed = false))
            return
        }

        host.badge(BadgeEvent.Switching(current.fps, mode.fps))
        val strategy = effectiveStrategy(rule)
        val ok = when {
            strategy == SwitchMode.REOPEN && !correcting && canReopen(session) ->
                switchByReopening(s, rule, session, mode, family)
            strategy == SwitchMode.REOPEN -> {
                log(LogLevel.INFO, "${rule.displayName}: staying put, reopening now isn't safe")
                lockWithoutSwitch(rule, session, family)
                host.badge(BadgeEvent.Problem(current.fps, fps))
                return
            }
            strategy == SwitchMode.PAUSE -> switchPaused(s, rule, session, mode, family)
            else -> switchDirect(rule, session, mode, family)
        }
        if (!ok) return
        verify(rule, session, mode, fps)
    }

    private fun effectiveStrategy(rule: AppRule): SwitchMode =
        if (rule.switchMode == SwitchMode.DIRECT && (directFailures[rule.packageName] ?: 0) >= 2) SwitchMode.PAUSE
        else rule.switchMode

    private fun switchDirect(rule: AppRule, session: PlaybackSession, mode: DisplayModeInfo, family: FpsFamily): Boolean {
        if (!host.applyMode(mode.id, "${rule.displayName} to ${formatFps(mode.fps)} Hz")) return false
        engage(rule, session, mode, family)
        return true
    }

    private suspend fun switchPaused(
        s: EngineSettings, rule: AppRule, session: PlaybackSession, mode: DisplayModeInfo, family: FpsFamily
    ): Boolean {
        host.shell("input keyevent $KEY_PAUSE")
        host.sleep(400L)
        val applied = host.applyMode(mode.id, "${rule.displayName} to ${formatFps(mode.fps)} Hz (paused)")
        if (applied) host.sleep(s.handshakeMs)
        // Only resume what we paused: never start playback in an app the person has left.
        val after = pollMedia(rule.packageName)
        if (after != null && after.state == STATE_PAUSED) host.shell("input keyevent $KEY_PLAY")
        if (applied) engage(rule, session, mode, family, settle = 500L)
        return applied
    }

    private suspend fun canReopen(session: PlaybackSession): Boolean {
        val now = host.nowMs()
        reopened.entries.removeAll { now - it.value > REOPEN_MEMORY_MS }
        if (reopened.containsKey(session.sessionKey)) return false
        val activity = PlaybackMonitor.parseResumedActivity(host.shell(CMD_FOREGROUND).orEmpty()) ?: return false
        val live = pollMedia(session.packageName) ?: return false
        return PlaybackMonitor.isSafeToSendBackForReopen(
            expectedPackage = session.packageName,
            expectedSessionKey = session.sessionKey,
            resumedActivity = activity,
            liveSession = live
        )
    }

    private suspend fun switchByReopening(
        s: EngineSettings, rule: AppRule, session: PlaybackSession, mode: DisplayModeInfo, family: FpsFamily?
    ): Boolean {
        reopened[session.sessionKey] = host.nowMs()
        host.shell("input keyevent $KEY_BACK")
        host.sleep(700L)
        if (!host.applyMode(mode.id, "${rule.displayName} to ${formatFps(mode.fps)} Hz (reopening)")) return false
        host.sleep(s.handshakeMs)
        val here = PlaybackMonitor.parseResumedPackage(host.shell(CMD_FOREGROUND).orEmpty())
        if (here != rule.packageName) {
            log(LogLevel.WARN, "Left ${rule.displayName} while reopening, not pressing OK")
            host.restoreBase("left the app")
            return false
        }
        // If the player is still on screen, Back only closed an overlay. Pressing OK would pause it.
        if (pollMedia(rule.packageName)?.isPlayingStable != true) host.shell("input keyevent $KEY_OK")
        engage(rule, session, mode, family)
        lock?.graceUntilMs = host.nowMs() + REOPEN_GRACE_MS
        return true
    }

    private fun engage(
        rule: AppRule, session: PlaybackSession, mode: DisplayModeInfo, family: FpsFamily?, settle: Long = SETTLE_MS
    ) {
        val now = host.nowMs()
        lock = Lock(rule.packageName, session.sessionKey, mode.id, family, false, mode.fps, now).apply {
            framesFromMs = now + settle
            graceUntilMs = now + SWITCH_GRACE_MS
            nextCheckMs = now + CHECK_MS
            lastPlayMs = now
        }
        setStatusLocked()
    }

    private fun lockWithoutSwitch(rule: AppRule, session: PlaybackSession, family: FpsFamily?) {
        endMeasurement()
        val now = host.nowMs()
        val hz = display?.activeMode?.fps ?: 0.0
        lock = Lock(rule.packageName, session.sessionKey, null, family, false, hz, now).apply {
            nextCheckMs = now + CHECK_MS
            lastPlayMs = now
        }
        setStatusLocked()
    }

    private suspend fun lockFixed(rule: AppRule, mode: DisplayModeInfo) {
        val from = display?.activeMode
        if (!host.applyMode(mode.id, "${rule.displayName} fixed at ${formatFps(mode.fps)} Hz")) return
        val now = host.nowMs()
        lock = Lock(rule.packageName, "", mode.id, FpsDetector.classifyFamily(mode.fps), true, mode.fps, now)
        setStatusLocked()
        if (from?.id != mode.id) {
            host.sleep(VERIFY_MS)
            refreshDisplay()
        }
        host.badge(BadgeEvent.Matched(mode.fps, changed = from?.id != mode.id))
    }

    /** Confirms the TV really changed, then notices players that quit because of the switch. */
    private suspend fun verify(rule: AppRule, session: PlaybackSession, mode: DisplayModeInfo, fps: Double) {
        host.sleep(VERIFY_MS)
        refreshDisplay()
        if (display?.activeModeId != mode.id) {
            host.sleep(VERIFY_MS)
            refreshDisplay()
        }
        val actual = display?.activeMode
        if (actual != null && actual.id != mode.id) {
            log(LogLevel.WARN, "The TV stayed at ${formatFps(actual.fps)} Hz instead of ${formatFps(mode.fps)} Hz")
            host.badge(BadgeEvent.Problem(actual.fps, fps))
        } else {
            host.badge(BadgeEvent.Matched(mode.fps, changed = true))
        }
        if (effectiveStrategy(rule) == SwitchMode.DIRECT) {
            val live = pollMedia(session.packageName)
            if (live == null || live.state == STATE_ERROR) {
                val n = (directFailures[rule.packageName] ?: 0) + 1
                directFailures[rule.packageName] = n
                log(
                    LogLevel.WARN,
                    "${rule.displayName} stopped the video when the rate changed" +
                        if (n >= 2) ". Using Pause & switch until TrueFrameRate restarts" else ""
                )
            } else {
                directFailures.remove(rule.packageName)
            }
        }
        setStatusLocked()
    }

    // ------------------------------------------------------------------ while a rate is held

    private suspend fun tickLocked(s: EngineSettings): Long {
        val l = lock ?: return s.preset.activeMs
        val rule = s.rules[l.pkg]
        if (rule == null || !rule.enabled || (l.fixed && rule.fixedModeFps == null) || (!l.fixed && !l.escalated && rule.fixedModeFps != null)) {
            leave("settings changed")
            return s.preset.activeMs
        }
        val now = host.nowMs()
        val lastPosition = this.lastPosition
        val session = if (l.fixed) null else pollMedia(l.pkg)
        val playing = session?.isPlayingStable == true

        if (!playing && now - foregroundAtMs >= FOREGROUND_MS || now - foregroundAtMs >= FOREGROUND_LOCKED_MS) refreshForeground()
        val away = foreground != null && foreground != l.pkg

        if (l.fixed) {
            if (exitDue(l, away, now, s.exitMs)) {
                leave("left the app")
            } else if (!away && rule.switchMode == SwitchMode.REOPEN && l.hz < 58.0 && now >= l.nextCheckMs) {
                l.nextCheckMs = now + CHECK_MS
                checkFixed(s, rule, l)
            }
            return if (away) s.preset.activeMs else s.preset.idleMs
        }

        val ended = session == null || session.state == 0 || session.state == 1 || session.state == STATE_ERROR
        if (playing) l.seenPlaying = true
        val loading = !l.seenPlaying && now < l.graceUntilMs
        if (exitDue(l, away || (ended && !loading), now, s.exitMs)) {
            leave(if (away) "left the app" else "video ended")
            return s.preset.activeMs
        }
        if (!playing || away) {
            l.slowerSinceMs = 0L
            l.fasterSinceMs = 0L
            l.stats = null
            l.firstStats = null
            l.slowReadings = 0
            l.lastPlayMs = 0L
            return if (l.exitSinceMs != 0L) s.preset.activeMs else s.preset.lockedMs
        }

        val restarted = session!!.positionMs in 0L..10_000L && lastPosition - session.positionMs > 60_000L
        if (session.sessionKey != l.key || (session.description.isBlank() && restarted)) {
            return onNextVideo(s, rule, session, l)
        }

        if (l.lastPlayMs != 0L) l.settledMs += (now - l.lastPlayMs).coerceAtMost(5_000L)
        l.lastPlayMs = now
        if (now >= l.nextCheckMs) {
            val quick = l.quickChecks > 0
            if (quick) l.quickChecks--
            l.nextCheckMs = now + if (quick) NEXT_VIDEO_CHECK_MS else CHECK_MS
            check(s, rule, session, l, quick)
        }
        status = status.copy(session = session)
        return s.preset.lockedMs
    }

    /** Fixed + Reopen: a video too fast for the fixed rate is reopened once at the base rate. */
    private suspend fun checkFixed(s: EngineSettings, rule: AppRule, l: Lock) {
        val session = pollMedia(l.pkg)?.takeIf { it.isPlayingStable }
        val stats = if (session != null) readStats(l.pkg) else null
        if (session == null || stats == null) {
            l.stats = null
            l.fasterSinceMs = 0L
            return
        }
        val before = l.stats
        l.stats = stats
        if (before == null || stats.total < before.total || stats.dropped < before.dropped) return
        val shown = stats.total - before.total
        val dropped = stats.dropped - before.dropped
        if (shown < 40 || dropped.toDouble() / (shown + dropped) <= DROP_RATIO) {
            l.fasterSinceMs = 0L
            return
        }
        if (l.fasterSinceMs == 0L) {
            l.fasterSinceMs = host.nowMs()
            return
        }
        val base = display?.baseMode ?: return
        if (base.fps < 58.0 || !canReopen(session)) return
        log(LogLevel.INFO, "${rule.displayName}: video is faster than ${formatFps(l.hz)} Hz, reopening")
        host.badge(BadgeEvent.Switching(l.hz, base.fps))
        if (switchByReopening(s, rule, session, base, null)) {
            lock?.escalated = true
            verify(rule, session, base, base.fps)
        } else {
            lock = null
        }
    }

    private fun exitDue(l: Lock, gone: Boolean, now: Long, exitMs: Long): Boolean {
        if (!gone) {
            l.exitSinceMs = 0L
            return false
        }
        if (l.exitSinceMs == 0L) l.exitSinceMs = now
        return now - l.exitSinceMs >= exitMs
    }

    private fun leave(reason: String) {
        if (lock?.modeId != null) host.restoreBase(reason)
        lock = null
        endMeasurement()
        contentKey = null
        lastMediaPollMs = NEVER
        displayAtMs = NEVER
        status = EngineStatus(EnginePhase.APP_OPEN, foreground, display = display)
    }

    private suspend fun onNextVideo(s: EngineSettings, rule: AppRule, session: PlaybackSession, l: Lock): Long {
        val now = host.nowMs()
        if (l.escalated) {
            // Changing back now would close the player; the fixed rate returns when it does.
            l.key = session.sessionKey
            return s.preset.lockedMs
        }
        newContent(session.sessionKey, now)
        val known = if (s.remember && session.description.isNotBlank()) host.recall(session.sessionKey) else null
        if (known != null) {
            if (known == l.family) {
                log(LogLevel.INFO, "Next video has the same rate")
                lock = continued(l, session, now)
                return s.preset.lockedMs
            }
            if (rule.switchMode != SwitchMode.REOPEN) {
                decide(s, rule, session, known, CadenceDetector.nominal(known), FpsMethod.REMEMBERED)
                return s.preset.activeMs
            }
        }
        // On a 60 Hz output every rate can be seen, so just measure again.
        if (l.modeId == null || CadenceDetector.isPulldownOutput(l.hz)) {
            log(LogLevel.INFO, "Next video, measuring again")
            lock = null
            beginMeasurement(session.sessionKey, now, now)
            return s.preset.activeMs
        }
        val stats = readStats(l.pkg)
        if (s.episodes == EpisodePolicy.SMART && stats != null && stats.dropped >= 0) {
            log(LogLevel.INFO, "Next video, keeping ${formatFps(l.hz)} Hz while checking it")
            lock = continued(l, session, now).also {
                it.stats = stats
                it.firstStats = stats
                it.quickChecks = 4
            }
            return s.preset.lockedMs
        }
        measureFromBase("next video", session.sessionKey)
        return s.preset.activeMs
    }

    private fun continued(l: Lock, session: PlaybackSession, now: Long) =
        Lock(l.pkg, session.sessionKey, l.modeId, l.family, false, l.hz, now).apply {
            seenPlaying = true
            nextCheckMs = now + NEXT_VIDEO_CHECK_MS
            lastPlayMs = now
        }

    /** A slower output can't show a faster video, so go back to the base mode to look again. */
    private suspend fun measureFromBase(reason: String, key: String) {
        val moved = lock?.modeId != null && lock?.let { CadenceDetector.isPulldownOutput(it.hz) } == false
        host.restoreBase("$reason, measuring again")
        lock = null
        if (moved) host.sleep(SETTLE_MS)
        refreshDisplay()
        val now = host.nowMs()
        beginMeasurement(key, now, now)
        lastMediaPollMs = now
        log(LogLevel.INFO, "Measuring again ($reason)")
    }

    private suspend fun check(s: EngineSettings, rule: AppRule, session: PlaybackSession, l: Lock, quick: Boolean) {
        val now = host.nowMs()
        val early = now - contentStartMs < EARLY_MS
        val family = l.family

        // 1. A video slower than the output leaves gaps we can measure directly.
        val hz = display?.activeMode?.fps
        val recent = frames(l.pkg, maxOf(l.framesFromMs, contentStartMs))
        val reading = if (hz != null) CadenceDetector.read(recent, hz) else null
        val seen = reading?.family
        val slower = seen != null && family != null && seen != family &&
            CadenceDetector.nominal(seen) < l.hz - 0.5 && !shownEvenly(seen, l.hz) &&
            (family != FpsFamily.F25 || seen != FpsFamily.F24 || looksLike24On25(recent, l.hz))
        if (slower) {
            if (l.slowerFamily != seen) {
                l.slowerFamily = seen
                l.slowerSinceMs = now
            } else if (l.slowerSinceMs == 0L) {
                l.slowerSinceMs = now
            }
        } else if (seen != null) {
            l.slowerFamily = null
            l.slowerSinceMs = 0L
        }

        // 2. A video faster than the output makes Android drop frames. The same counters also
        //    reveal a slower video when there is no per-frame data to read.
        val canBeFaster = l.modeId != null && l.hz < 58.0
        val blind = recent.isEmpty()
        var faster = false
        var slightlyFaster = false
        if ((canBeFaster || blind) && now >= l.framesFromMs) {
            val stats = readStats(l.pkg)
            val before = l.stats
            if (stats != null && before != null && stats.total >= before.total && stats.dropped >= before.dropped) {
                val shown = stats.total - before.total
                val dropped = (stats.dropped - before.dropped).coerceAtLeast(0L)
                if (shown + dropped >= if (quick) 24 else 40) {
                    faster = canBeFaster && dropped.toDouble() / (shown + dropped) > DROP_RATIO
                    if (blind && family != null) {
                        val perSecond = shown * 1000.0 / (stats.atMs - before.atMs).coerceAtLeast(1L)
                        val expected = minOf(CadenceDetector.nominal(family), l.hz)
                        l.slowReadings = if (perSecond < expected * 0.88 && perSecond > 15.0) l.slowReadings + 1 else 0
                    }
                    l.stats = stats
                }
                val first = l.firstStats
                if (canBeFaster && early && corrections == 0 && first != null && stats.total - first.total >= 480) {
                    val drops = stats.dropped - first.dropped
                    slightlyFaster = drops.toDouble() / (stats.total - first.total + drops) > SMALL_DROP_RATIO
                    l.firstStats = null
                }
            } else if (stats != null) {
                l.stats = stats
                l.firstStats = stats
            }
        }
        if (faster) {
            if (l.fasterSinceMs == 0L) l.fasterSinceMs = now
        } else if (l.stats != null) {
            l.fasterSinceMs = 0L
        }

        if (s.correctWhilePlaying) {
            val slowHold = if (quick) 1_000L else if (early) SLOWER_EARLY_MS else MID_VIDEO_MS
            if (slower && now - l.slowerSinceMs >= slowHold) {
                if (!spendCorrection(l)) return
                log(LogLevel.INFO, "${rule.displayName}: video is really ${seen!!.label} fps, correcting")
                decide(s, rule, session, seen, reading!!.fps, FpsMethod.LATENCY, correcting = true)
                return
            }
            val fastHold = when {
                quick -> 1_000L
                early -> CHECK_MS - 500L
                else -> MID_VIDEO_MS * 3
            }
            val slowNeeded = if (quick) 2 else if (early) 2 else 9
            if (l.slowReadings >= slowNeeded && rule.switchMode != SwitchMode.REOPEN) {
                if (!spendCorrection(l)) return
                measureFromBase("video is slower than ${l.family?.label} fps", session.sessionKey)
                return
            }
            if (slightlyFaster || l.fasterSinceMs != 0L && now - l.fasterSinceMs >= fastHold) {
                if (rule.switchMode == SwitchMode.REOPEN) {
                    log(LogLevel.WARN, "${rule.displayName}: video is faster than ${formatFps(l.hz)} Hz")
                    host.badge(BadgeEvent.Problem(l.hz, l.hz))
                    l.fasterSinceMs = 0L
                    return
                }
                if (!spendCorrection(l)) return
                measureFromBase("video is faster than ${formatFps(l.hz)} Hz", session.sessionKey)
                return
            }
        }

        // 3. Only remember a rate once it has held for a while, so an ad can't be remembered.
        if (s.remember && !l.remembered && family != null && l.slowerSinceMs == 0L && l.fasterSinceMs == 0L &&
            l.slowReadings == 0 &&
            l.settledMs >= REMEMBER_AFTER_MS && session.description.isNotBlank()
        ) {
            l.remembered = true
            host.remember(session.sessionKey, family)
        }
    }

    /** After three corrections in one video, stop switching and stay on the base mode. */
    private fun spendCorrection(l: Lock): Boolean {
        corrections++
        if (corrections <= MAX_CORRECTIONS) return true
        log(LogLevel.WARN, "This video keeps changing rate, staying on the TV's normal mode")
        if (l.modeId != null) host.restoreBase("mixed frame rates")
        lock = null
        holdBase = true
        displayAtMs = NEVER
        return false
    }

    /** A few late frames make 25 fps average 24.5, so ask for a longer and clearer sample. */
    private fun looksLike24On25(times: List<Long>, hz: Double): Boolean {
        if (CadenceDetector.isPulldownOutput(hz)) return true
        if (times.size < 100) return false
        val seconds = (times.last() - times[0]) / 1e9
        return seconds > 0 && (times.size - 1) / seconds in 23.7..24.15
    }

    /** 30 fps on 60 Hz or 25 fps on 50 Hz already repeats every frame evenly. */
    private fun shownEvenly(family: FpsFamily, hz: Double): Boolean {
        val ratio = hz / CadenceDetector.nominal(family)
        return abs(ratio - Math.round(ratio)) < 0.02
    }

    // ------------------------------------------------------------------ reading the system

    private suspend fun refreshDisplay() {
        val out = host.shell("dumpsys display") ?: return
        val parsed = DisplayModeParser.parse(out)
        if (parsed.modes.isEmpty() || parsed.activeMode == null) return
        display = parsed
        displayAtMs = host.nowMs()
        status = status.copy(display = parsed)
    }

    private suspend fun refreshForeground() {
        val out = host.shell(CMD_FOREGROUND) ?: return
        foregroundAtMs = host.nowMs()
        PlaybackMonitor.parseResumedPackage(out)?.let { foreground = it }
    }

    private suspend fun pollMedia(pkg: String): PlaybackSession? {
        val out = host.shell("dumpsys media_session") ?: return null
        lastMediaPollMs = host.nowMs()
        val sessions = PlaybackMonitor.parseSessions(out).filter { it.packageName == pkg }
        val best = sessions.firstOrNull { it.isPlayingStable } ?: sessions.firstOrNull { it.active } ?: sessions.firstOrNull()
        if (best != null) lastPosition = best.positionMs
        return best
    }

    /** Present times (ns, ascending) of the app's video after [fromMs]. */
    private suspend fun frames(pkg: String, fromMs: Long): List<Long> {
        var name = layer
        var buffer = name?.let { latency(it) }
        if (buffer == null) {
            val names = FpsDetector.findSurfaceViewLayers(host.shell("dumpsys SurfaceFlinger --list") ?: return emptyList(), pkg)
            for (candidate in names.takeLast(3)) {
                val b = latency(candidate) ?: continue
                if (buffer == null || b.timestamps.last() > buffer.timestamps.last()) {
                    buffer = b
                    name = candidate
                }
            }
            layer = if (buffer != null) name else null
        }
        val times = buffer?.timestamps ?: return emptyList()
        if (host.nowMs() * 1_000_000L - times.last() > 2_000_000_000L) {
            // The layer went quiet: the video may have moved to a new one.
            layer = null
            return emptyList()
        }
        return times.filter { it >= fromMs * 1_000_000L }
    }

    private suspend fun latency(name: String): FpsDetector.LatencyBuffer? =
        FpsDetector.parseLatencyBuffer(host.shell("dumpsys SurfaceFlinger --latency ${FpsDetector.shellQuote(name)}").orEmpty())

    private suspend fun readStats(pkg: String): Stats? {
        val out = host.shell("dumpsys SurfaceFlinger --timestats -dump") ?: return null
        val best = FpsDetector.parseAllLayerTimeStats(out).values
            .filter { FpsDetector.isVideoLayer(it.layerName, pkg) }
            .maxByOrNull { it.totalFrames } ?: return null
        return Stats(best.totalFrames.toLong(), best.droppedFrames.toLong(), best.averageFps, host.nowMs())
    }

    private fun familyFromStats(fps: Double): FpsFamily? =
        // Built from whole milliseconds, so 60 fps can read as 62.5.
        if (fps in 57.0..63.5) FpsFamily.F60 else FpsDetector.classifyFamily(fps)

    private fun setStatusLocked() {
        val l = lock ?: return
        status = status.copy(phase = EnginePhase.LOCKED, packageName = l.pkg, family = l.family, display = display)
    }

    private fun log(level: LogLevel, message: String) = host.log(level, message)

    companion object {
        private const val NEVER = -1_000_000L
        const val CMD_FOREGROUND =
            "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -n 3"
        private const val KEY_BACK = 4
        private const val KEY_OK = 23
        private const val KEY_PLAY = 126
        private const val KEY_PAUSE = 127
        private const val STATE_PAUSED = 2
        private const val STATE_ERROR = 7

        private const val FOREGROUND_MS = 1_500L
        private const val FOREGROUND_LOCKED_MS = 5_000L
        private const val CONFIRM_PATTERN = 6
        private const val CONFIRM_AVERAGE = 24
        private const val STATS_AFTER_MS = 700L
        private const val STATS_MIN_FRAMES = 36
        private const val SETTLE_MS = 1_200L
        private const val VERIFY_MS = 1_200L
        private const val CHECK_MS = 5_000L
        private const val NEXT_VIDEO_CHECK_MS = 1_800L
        private const val EARLY_MS = 150_000L
        private const val SLOWER_EARLY_MS = 4_500L
        private const val MID_VIDEO_MS = 45_000L
        private const val DROP_RATIO = 0.08
        private const val SMALL_DROP_RATIO = 0.033
        private const val MAX_CORRECTIONS = 3
        private const val REMEMBER_AFTER_MS = 90_000L
        private const val SWITCH_GRACE_MS = 10_000L
        private const val REOPEN_GRACE_MS = 30_000L
        private const val REOPEN_MEMORY_MS = 600_000L
    }
}

package com.shield.afr.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.shield.afr.R
import com.shield.afr.ShieldAfrApp
import com.shield.afr.adb.LocalAdbClient
import com.shield.afr.core.BadgeContent
import com.shield.afr.core.BadgeEvent
import com.shield.afr.core.BadgeFormatter
import com.shield.afr.core.BadgeGlyph
import com.shield.afr.core.ConflictDetector
import com.shield.afr.core.DisplayModeParser
import com.shield.afr.core.EngineHost
import com.shield.afr.core.EnginePhase
import com.shield.afr.core.EngineSettings
import com.shield.afr.core.ModeSwitcher
import com.shield.afr.core.RateBadge
import com.shield.afr.core.RateEngine
import com.shield.afr.data.AdbState
import com.shield.afr.data.AfrSnapshot
import com.shield.afr.data.Conflict
import com.shield.afr.data.FpsFamily
import com.shield.afr.data.LocaleHelper
import com.shield.afr.data.LogLevel
import com.shield.afr.data.LogStore
import com.shield.afr.data.formatFps
import com.shield.afr.ui.MainActivity
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Connects RateEngine to Android. All engine work, including the manual test, runs in one
 * coroutine so two switches can never overlap.
 */
class AfrService : Service(), EngineHost {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs get() = ShieldAfrApp.instance.prefs
    private lateinit var adb: LocalAdbClient
    private lateinit var switcher: ModeSwitcher
    private lateinit var badge: RateBadge
    private lateinit var engine: RateEngine

    @Volatile private var testRequested = false
    @Volatile private var reconnectRequested = false
    @Volatile private var settingsChanged = true
    private var settings = EngineSettings()
    private var permissionsDone = false
    private var offlineSinceMs = 0L
    private var conflictCheckedMs = -CONFLICT_CHECK_MS
    private var notificationText = ""

    override fun onCreate() {
        super.onCreate()
        adb = LocalAdbClient(File(filesDir, "adb"))
        switcher = ModeSwitcher(this)
        badge = RateBadge(this)
        engine = RateEngine(this)
        createChannel()
        notificationText = text(R.string.notif_starting)
        startForeground(NOTIFICATION_ID, notification(notificationText))
        scope.launch { adb.state.collect { state -> _snapshot.update { it.copy(adbState = state, adbDetail = adb.detail.value) } } }
        scope.launch { adb.detail.collect { detail -> _snapshot.update { it.copy(adbDetail = detail) } } }
        scope.launch { loop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TEST_23976 -> testRequested = true
            ACTION_RECONNECT_ADB -> reconnectRequested = true
            ACTION_SETTINGS_CHANGED -> {
                settingsChanged = true
                if (!prefs.showFpsToast) badge.dismiss()
                _snapshot.update { it.copy(masterEnabled = prefs.masterEnabled, revision = it.revision + 1) }
            }
            ACTION_PREVIEW_BADGE -> badge.show(BadgeContent(previewText(), BadgeGlyph.OK), prefs, delayMs = 0L)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        badge.dismiss()
        switcher.restoreBase("service stopped")
        adb.close()
        super.onDestroy()
    }

    private suspend fun loop() {
        var backoff = 2_000L
        while (scope.isActive) {
            try {
                if (reconnectRequested) {
                    reconnectRequested = false
                    permissionsDone = false
                    log(LogLevel.INFO, "Reconnecting")
                    adb.forceReconnect()
                }
                if (!adb.isConnected) {
                    permissionsDone = false
                    if (!adb.ensureConnected()) {
                        onOffline()
                        delay(backoff)
                        backoff = (backoff * 2).coerceAtMost(30_000L)
                        continue
                    }
                }
                backoff = 2_000L
                offlineSinceMs = 0L
                if (!permissionsDone) grantPermissions()
                if (settingsChanged) {
                    settingsChanged = false
                    settings = readSettings()
                }
                if (testRequested) {
                    testRequested = false
                    runTest()
                }
                checkConflicts()
                val wait = engine.tick(settings)
                publish()
                sleepUnlessAsked(wait)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log(LogLevel.ERR, "Unexpected problem, starting over: ${e.javaClass.simpleName} ${e.message}")
                engine.reset("recovering")
                delay(2_000L)
            }
        }
    }

    /** Buttons should feel instant even while the engine is idling. */
    private suspend fun sleepUnlessAsked(ms: Long) {
        var left = ms
        while (left > 0L && !testRequested && !settingsChanged && !reconnectRequested) {
            val step = left.coerceAtMost(250L)
            delay(step)
            left -= step
        }
    }

    private fun onOffline() {
        val now = nowMs()
        if (offlineSinceMs == 0L) offlineSinceMs = now
        // Without a connection we can't tell when the video ends, so don't leave the TV at 24 Hz.
        if (engine.isHoldingMode && now - offlineSinceMs > 30_000L) engine.reset("connection lost")
        _snapshot.update { it.copy(overlayAllowed = switcher.canDrawOverlays()) }
        notify(text(R.string.notif_offline))
    }

    private suspend fun grantPermissions() {
        adb.shell("appops set $packageName SYSTEM_ALERT_WINDOW allow")
        adb.shell("dumpsys deviceidle whitelist +$packageName")
        val ok = switcher.canDrawOverlays()
        log(if (ok) LogLevel.OK else LogLevel.WARN, if (ok) "Ready" else "Couldn't get permission to draw over apps")
        _snapshot.update { it.copy(overlayAllowed = ok) }
        permissionsDone = true
    }

    private suspend fun checkConflicts() {
        val now = nowMs()
        if (now - conflictCheckedMs < CONFLICT_CHECK_MS) return
        conflictCheckedMs = now
        val conflict = when {
            ConflictDetector.isLegacyRefreshRateActive(this) -> Conflict.REFRESH_RATE_APP
            !shell("pidof $ORIGINAL_PACKAGE").isNullOrBlank() -> Conflict.ORIGINAL_SHIELD_AFR
            else -> Conflict.NONE
        }
        _snapshot.update { it.copy(conflict = conflict) }
    }

    private suspend fun runTest() {
        engine.reset("test")
        val display = DisplayModeParser.parse(shell("dumpsys display").orEmpty())
        val target = display.findMode(23.976)
        if (target == null || display.isSingleModeDisplay || !switcher.canDrawOverlays()) {
            log(LogLevel.WARN, "Test skipped: 23.976 Hz isn't available here")
            return
        }
        _snapshot.update { it.copy(testRunning = true) }
        try {
            display.activeMode?.let { badge(BadgeEvent.Switching(it.fps, target.fps)) }
            applyMode(target.id, "test")
            delay(2_500L)
            val actual = DisplayModeParser.parse(shell("dumpsys display").orEmpty()).activeMode
            if (actual?.id == target.id) {
                badge(BadgeEvent.Matched(target.fps, changed = true))
                log(LogLevel.OK, "Test passed: the TV switched to ${formatFps(target.fps)} Hz")
            } else {
                badge(BadgeEvent.Problem(actual?.fps ?: 0.0, target.fps))
                log(LogLevel.WARN, "Test failed: the TV stayed at ${actual?.let { formatFps(it.fps) } ?: "an unknown rate"}")
            }
            delay(3_500L)
        } finally {
            restoreBase("test finished")
            _snapshot.update { it.copy(testRunning = false) }
        }
    }

    private fun readSettings() = EngineSettings(
        enabled = prefs.masterEnabled,
        preset = prefs.speedPreset,
        extraDelayMs = prefs.switchDelaySec * 1_000L,
        handshakeMs = prefs.handshakeDelayMs.toLong(),
        exitMs = prefs.exitDelaySec * 1_000L,
        episodes = prefs.episodePolicy,
        correctWhilePlaying = prefs.correctWhilePlaying,
        remember = prefs.rememberRates,
        rules = prefs.getRuleMap()
    )

    private fun publish() {
        val s = engine.status
        val pkg = s.session?.packageName ?: s.packageName
        val rule = pkg?.let { settings.rules[it] }
        val name = rule?.displayName ?: pkg?.let(::appLabel).orEmpty()
        _snapshot.update {
            val detected = s.family != null
            it.copy(
                masterEnabled = settings.enabled,
                overlayAllowed = switcher.canDrawOverlays(),
                activePackage = pkg ?: "\u2014",
                activeAppName = name,
                playing = s.session?.isPlayingStable == true,
                playbackState = s.session?.stateLabel() ?: "\u2014",
                measuredFps = s.measuredFps,
                detectedFamily = s.family,
                fpsMethod = s.method,
                activeMode = s.display?.activeMode,
                sessionLocked = s.phase == EnginePhase.LOCKED,
                singleModeDisplay = s.display?.isSingleModeDisplay == true,
                lastDetectedApp = if (detected) name else it.lastDetectedApp,
                lastDetectedFps = if (detected) s.measuredFps else it.lastDetectedFps,
                lastDetectedMethod = if (detected) s.method else it.lastDetectedMethod,
                lastDetectedTargetFps = if (detected) s.targetFps else it.lastDetectedTargetFps,
                lastDecisionMs = s.lastDecisionMs ?: it.lastDecisionMs
            )
        }
        val hz = s.display?.activeMode?.let { formatFps(it.fps) } ?: "\u2014"
        notify(
            when (s.phase) {
                EnginePhase.OFF -> text(R.string.notif_paused)
                EnginePhase.LOCKED -> "$name \u00b7 $hz Hz"
                else -> text(R.string.notif_ready)
            }
        )
    }

    // ------------------------------------------------------------------ EngineHost

    /** CLOCK_MONOTONIC, the clock SurfaceFlinger stamps frames with. */
    override fun nowMs(): Long = SystemClock.uptimeMillis()
    override suspend fun sleep(ms: Long) = delay(ms)
    override suspend fun shell(command: String): String? = adb.shell(command).getOrNull()
    override fun applyMode(modeId: Int, reason: String): Boolean = switcher.applyMode(modeId, reason)
    override fun restoreBase(reason: String) = switcher.restoreBase(reason)
    override fun recall(key: String): FpsFamily? = ShieldAfrApp.instance.memory.recall(key)
    override fun remember(key: String, family: FpsFamily) = ShieldAfrApp.instance.memory.remember(key, family)

    override fun log(level: LogLevel, message: String) = when (level) {
        LogLevel.INFO -> LogStore.info(message)
        LogLevel.OK -> LogStore.ok(message)
        LogLevel.WARN -> LogStore.warn(message)
        LogLevel.ERR -> LogStore.err(message)
    }

    override fun badge(event: BadgeEvent) {
        if (!prefs.showFpsToast) return
        val content = BadgeFormatter.format(
            event,
            prefs.osdStyle,
            prefs.osdWhen,
            engine.status.display?.activeMode?.formatResolutionShort()
        ) { fps -> text(R.string.badge_video_is_fmt, fps) } ?: return
        badge.show(content, prefs)
    }

    // ------------------------------------------------------------------ Android bits

    private fun previewText(): String = if (prefs.osdStyle == com.shield.afr.data.OsdStyle.ROUNDED) "24 Hz" else "23.976 Hz"

    private fun text(id: Int, vararg args: Any): String = LocaleHelper.localizedContext(this).getString(id, *args)

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, text(R.string.notif_channel_name), NotificationManager.IMPORTANCE_LOW)
        channel.description = text(R.string.notif_channel_desc)
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun notification(value: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_pulse)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(value)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
    }

    private fun notify(value: String) {
        if (value == notificationText) return
        notificationText = value
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(value))
    }

    companion object {
        private const val CHANNEL_ID = "trueframerate_monitor"
        private const val NOTIFICATION_ID = 1001
        private const val CONFLICT_CHECK_MS = 60_000L
        private const val ORIGINAL_PACKAGE = "com.shield.afr"

        const val ACTION_TEST_23976 = "com.shield.afr.ACTION_TEST_23976"
        const val ACTION_RECONNECT_ADB = "com.shield.afr.ACTION_RECONNECT_ADB"
        const val ACTION_SETTINGS_CHANGED = "com.shield.afr.ACTION_SETTINGS_CHANGED"
        const val ACTION_PREVIEW_BADGE = "com.shield.afr.ACTION_PREVIEW_BADGE"

        private val _snapshot = MutableStateFlow(AfrSnapshot())
        val snapshot: StateFlow<AfrSnapshot> = _snapshot.asStateFlow()

        fun start(context: Context, action: String? = null) {
            context.startForegroundService(Intent(context, AfrService::class.java).setAction(action))
        }
    }
}

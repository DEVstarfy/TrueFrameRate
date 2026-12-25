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
import androidx.core.app.NotificationCompat
import com.shield.afr.R
import com.shield.afr.ShieldAfrApp
import com.shield.afr.adb.LocalAdbClient
import com.shield.afr.core.ConflictDetector
import com.shield.afr.core.DisplayModeParser
import com.shield.afr.core.DisplaySnapshot
import com.shield.afr.core.FpsDetector
import com.shield.afr.core.FpsToastOverlay
import com.shield.afr.core.ModeSwitcher
import com.shield.afr.core.OsdMatch
import com.shield.afr.core.PlaybackMonitor
import com.shield.afr.data.AdbState
import com.shield.afr.data.AfrSnapshot
import com.shield.afr.data.AppRule
import com.shield.afr.data.DisplayModeInfo
import com.shield.afr.data.FpsFamily
import com.shield.afr.data.FpsMethod
import com.shield.afr.data.LocaleHelper
import com.shield.afr.data.LogStore
import com.shield.afr.data.SwitchMode
import com.shield.afr.data.formatFps
import com.shield.afr.ui.MainActivity
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AfrService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var adb: LocalAdbClient
    private lateinit var switcher: ModeSwitcher
    private lateinit var fpsToast: FpsToastOverlay
    private var monitorJob: Job? = null
    private var testJob: Job? = null

    private var selfGrantedForConnection = false
    private var displaySnapshot: DisplaySnapshot? = null
    private var lastDisplayFetchMs = 0L

    // Estado de histéresis y debounce
    private var candidateSessionKey: String? = null
    private var candidateSinceMs = 0L
    private var lastFailedSampleKey: String? = null
    private var lastFailedSampleMs = 0L

    private var lockedSessionKey: String? = null
    private var lockedPackage: String? = null
    private var lockedModeId: Int? = null
    private var lockedViaFixedMode = false
    private var exitPendingSinceMs = 0L
    private var reopenedSessionKey: String? = null

    // Seguimiento para cartel informativo sin cambio HDMI (maestro OFF / app OFF / modo fijo)
    private var osdCandidateKey: String? = null
    private var osdCandidateSinceMs = 0L
    private var lastOsdShownKey: String? = null
    private var lastOsdFailedKey: String? = null
    private var lastOsdFailedMs = 0L

    override fun onCreate() {
        super.onCreate()
        instance = this
        adb = LocalAdbClient(File(filesDir, "adb"))
        switcher = ModeSwitcher(this)
        fpsToast = FpsToastOverlay(this)
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification(lctx().getString(R.string.notif_starting)))

        serviceScope.launch {
            adb.state.collect { state ->
                if (state != AdbState.CONNECTED) {
                    selfGrantedForConnection = false
                }
                _snapshot.update {
                    it.copy(
                        adbState = state,
                        adbDetail = adb.detail.value
                    )
                }
            }
        }
        serviceScope.launch {
            adb.detail.collect { detail ->
                _snapshot.update { it.copy(adbDetail = detail) }
            }
        }

        monitorJob = serviceScope.launch { runMainLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TEST_23976 -> triggerTest23976()
            ACTION_RECONNECT_ADB -> triggerReconnect()
            ACTION_SETTINGS_CHANGED -> syncPrefsToSnapshot()
            ACTION_STOP -> {
                switcher.restoreBase("servicio detenido")
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        testJob?.cancel()
        monitorJob?.cancel()
        fpsToast.dismiss()
        switcher.restoreBase("servicio cerrado")
        adb.close()
        serviceScope.cancel()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun syncPrefsToSnapshot() {
        val prefs = ShieldAfrApp.instance.prefs
        if (!prefs.masterEnabled && lockedModeId != null && testJob?.isActive != true) {
            resetLock("maestro desactivado")
        }
        _snapshot.update {
            it.copy(
                masterEnabled = prefs.masterEnabled,
                switchDelaySec = prefs.switchDelaySec,
                exitDelaySec = prefs.exitDelaySec,
                showFpsToast = prefs.showFpsToast,
                expertMode = prefs.expertMode,
                overlayAllowed = switcher.canDrawOverlays(),
                conflictDetected = ConflictDetector.isLegacyRefreshRateActive(this)
            )
        }
    }

    private fun triggerReconnect() {
        serviceScope.launch {
            LogStore.info("Reconectando ADB local manualmente…")
            selfGrantedForConnection = false
            if (adb.forceReconnect()) {
                performSelfGrants()
                refreshDisplayModes(force = true)
            }
        }
    }

    private fun triggerTest23976() {
        if (testJob?.isActive == true) return
        testJob = serviceScope.launch {
            val prevModeId = lockedModeId
            _snapshot.update { it.copy(testRunning = true) }
            LogStore.info("Iniciando test 23.976 Hz (5 s)…")

            if (adb.isConnected) {
                refreshDisplayModes(force = true)
            } else {
                adb.ensureConnected()
                if (adb.isConnected) {
                    performSelfGrants()
                    refreshDisplayModes(force = true)
                }
            }

            val snapshot = displaySnapshot
            val targetMode = snapshot?.findMode(23.976)
            if (targetMode == null) {
                LogStore.warn("No se encontró modo 23.976 Hz para la resolución actual")
                _snapshot.update { it.copy(testRunning = false) }
                return@launch
            }

            if (!switcher.canDrawOverlays()) {
                LogStore.warn("Test abortado: falta permiso SYSTEM_ALERT_WINDOW")
                _snapshot.update { it.copy(testRunning = false, overlayAllowed = false) }
                return@launch
            }

            val prevTvHz = snapshot?.activeMode?.let { formatFps(it.fps) } ?: "—"
            val applied = switcher.applyMode(targetMode.id, "test 23.976 Hz")
            if (applied) {
                val c = lctx()
                showOsdIfEnabled(
                    c.getString(R.string.osd_test_title),
                    c.getString(R.string.osd_test_detail_fmt, prevTvHz, formatFps(targetMode.fps), targetMode.id),
                    4_500L
                )
                _snapshot.update {
                    it.copy(
                        overlayAppliedModeId = targetMode.id,
                        activeMode = targetMode,
                        fpsMethod = FpsMethod.TEST
                    )
                }
                updateNotification(c.getString(R.string.notif_test_fmt, targetMode.formatShort()))
                delay(5_000L)
                if (prevModeId != null && ShieldAfrApp.instance.prefs.masterEnabled) {
                    switcher.applyMode(prevModeId, "fin test")
                } else {
                    switcher.restoreBase("fin test 5 s")
                }
                if (adb.isConnected) {
                    refreshDisplayModes(force = true)
                }
            }
            LogStore.ok("Test 23.976 Hz finalizado")
            _snapshot.update {
                it.copy(
                    testRunning = false,
                    overlayAppliedModeId = switcher.appliedModeId
                )
            }
        }
    }

    private suspend fun runMainLoop() {
        var backoffMs = 2_000L
        while (serviceScope.isActive) {
            syncPrefsToSnapshot()

            if (!adb.isConnected) {
                val connected = adb.ensureConnected()
                if (!connected) {
                    _snapshot.update {
                        it.copy(
                            overlayAllowed = switcher.canDrawOverlays(),
                            conflictDetected = ConflictDetector.isLegacyRefreshRateActive(this@AfrService)
                        )
                    }
                    updateNotification("ADB: ${adb.state.value.label}")
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                    continue
                }
                backoffMs = 2_000L
            }

            if (!selfGrantedForConnection) {
                performSelfGrants()
                refreshDisplayModes(force = true)
                selfGrantedForConnection = true
            }

            // No interferir mientras corre el test manual de 5 s
            if (testJob?.isActive == true) {
                delay(500L)
                continue
            }

            try {
                tick()
            } catch (e: Exception) {
                LogStore.warn("Error en ciclo monitor: ${e.message}")
            }

            delay(POLL_INTERVAL_MS)
        }
    }

    private suspend fun performSelfGrants() {
        val pkg = packageName
        val appOpsRes = adb.shell("appops set $pkg SYSTEM_ALERT_WINDOW allow")
        val idleRes = adb.shell("dumpsys deviceidle whitelist +$pkg")
        val overlayNow = switcher.canDrawOverlays()
        if (appOpsRes.isSuccess) {
            LogStore.ok("SYSTEM_ALERT_WINDOW autoconcedido (overlay=$overlayNow)")
        } else {
            LogStore.warn("No se pudo autoconceder SYSTEM_ALERT_WINDOW")
        }
        if (idleRes.isSuccess) {
            LogStore.ok("Exclusión de optimización de batería aplicada")
        } else {
            LogStore.warn("No se pudo añadir a deviceidle whitelist")
        }
        _snapshot.update { it.copy(overlayAllowed = overlayNow) }
    }

    private suspend fun refreshDisplayModes(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastDisplayFetchMs < DISPLAY_REFRESH_INTERVAL_MS && displaySnapshot != null) {
            return
        }
        val out = adb.shell("dumpsys display").getOrNull() ?: return
        val parsed = DisplayModeParser.parse(out)
        if (parsed.modes.isNotEmpty()) {
            displaySnapshot = parsed
            lastDisplayFetchMs = now
            _snapshot.update {
                it.copy(
                    activeMode = parsed.activeMode ?: it.activeMode,
                    baseMode = parsed.baseMode ?: it.baseMode
                )
            }
        }
    }

    private suspend fun tick() {
        val prefs = ShieldAfrApp.instance.prefs
        val now = System.currentTimeMillis()

        refreshDisplayModes(force = false)

        val rulesMap = prefs.getRuleMap()
        val enabledPackages = rulesMap.filterValues { it.enabled }.keys
        val hasFixedModeRule = rulesMap.values.any { it.enabled && it.fixedModeFps != null }

        val mediaOut = adb.shell("dumpsys media_session").getOrNull() ?: return
        val session = PlaybackMonitor.selectPrimarySession(mediaOut, enabledPackages)

        // Consultar app en primer plano si hay reglas de "modo fijo al abrir" o hay sesión bloqueada
        val needForeground = hasFixedModeRule || lockedPackage != null
        val foregroundPkg = if (needForeground) {
            adb.shell("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -n 3")
                .getOrNull()
                ?.let { PlaybackMonitor.parseResumedPackage(it) }
        } else {
            null
        }

        // Actualizar telemetría básica
        val activePkgDisplay = session?.packageName ?: foregroundPkg ?: "—"
        val activeRule = rulesMap[activePkgDisplay]
        val appLabel = activeRule?.displayName
            ?: resolveAppLabel(activePkgDisplay).takeIf { activePkgDisplay != "—" }
            ?: ""

        _snapshot.update {
            it.copy(
                activePackage = activePkgDisplay,
                activeAppName = appLabel,
                playbackState = session?.stateLabel() ?: "—",
                overlayAllowed = switcher.canDrawOverlays(),
                overlayAppliedModeId = switcher.appliedModeId,
                sessionLocked = lockedModeId != null,
                conflictDetected = ConflictDetector.isLegacyRefreshRateActive(this)
            )
        }

        val c = lctx()
        if (!prefs.masterEnabled) {
            if (lockedModeId != null) {
                resetLock("master disabled")
            }
            updateNotification(c.getString(R.string.notif_paused))
            if (session != null && session.isPlayingStable) {
                handleOsdOnlySession(session, appLabel.ifBlank { session.packageName }, now, c.getString(R.string.tag_afr_off))
            } else {
                resetOsdOnlyState()
            }
            return
        }

        // 1. Verificar "Modo fijo al abrir" si el usuario está dentro de una app con fixedModeFps
        if (foregroundPkg != null) {
            val fgRule = rulesMap[foregroundPkg]
            if (fgRule != null && fgRule.enabled && fgRule.fixedModeFps != null) {
                val mode = displaySnapshot?.findMode(fgRule.fixedModeFps)
                if (mode != null) {
                    exitPendingSinceMs = 0L
                    if (lockedPackage != foregroundPkg || lockedModeId != mode.id) {
                        val prevTvHz = displaySnapshot?.activeMode?.let { formatFps(it.fps) } ?: "—"
                        if (switcher.applyMode(mode.id, "${fgRule.displayName} fijo ${formatFps(fgRule.fixedModeFps)}")) {
                            lockedSessionKey = "fixed|$foregroundPkg"
                            lockedPackage = foregroundPkg
                            lockedModeId = mode.id
                            lockedViaFixedMode = true
                            resetOsdOnlyState()
                            _snapshot.update {
                                it.copy(
                                    activeMode = mode,
                                    measuredFps = fgRule.fixedModeFps,
                                    detectedFamily = FpsDetector.classifyFamily(fgRule.fixedModeFps),
                                    fpsMethod = FpsMethod.FIXED,
                                    overlayAppliedModeId = mode.id,
                                    sessionLocked = true
                                )
                            }
                            showOsdIfEnabled(
                                fgRule.displayName,
                                c.getString(R.string.osd_tv_fixed_fmt, prevTvHz, formatFps(fgRule.fixedModeFps))
                            )
                            updateNotification(c.getString(R.string.notif_fixed_fmt, fgRule.displayName, formatFps(fgRule.fixedModeFps)))
                        }
                        return
                    } else if (session != null && session.packageName == foregroundPkg && session.isPlayingStable) {
                        // Modo combinado: aunque el modo ya esté fijo al abrir, permitir detectar los FPS reales
                        // y reabrir si un vídeo puntual requiere otros Hz (p. ej. 25 / 29.97 / 50 fps)
                        if (fgRule.switchMode == SwitchMode.REOPEN &&
                            reopenedSessionKey != session.sessionKey &&
                            lockedSessionKey != session.sessionKey
                        ) {
                            // Continúa hacia la fase 3 de medición y evaluación
                        } else {
                            handleOsdOnlySession(session, fgRule.displayName, now, c.getString(R.string.tag_fixed))
                            return
                        }
                    } else {
                        resetOsdOnlyState()
                        return
                    }
                }
            }
        }

        // 2. Si hay una sesión bloqueada (histéresis), comprobar si debemos mantenerla o salir tras exitDelaySec
        //    (excepto cuando venimos del modo combinado fijo+reabrir para evaluar el vídeo actual)
        val evaluatingCombined = lockedViaFixedMode &&
            session != null &&
            session.packageName == lockedPackage &&
            session.isPlayingStable &&
            rulesMap[session.packageName]?.switchMode == SwitchMode.REOPEN &&
            reopenedSessionKey != session.sessionKey &&
            lockedSessionKey != session.sessionKey

        if (lockedModeId != null && !evaluatingCombined) {
            val sameAppStillForeground = foregroundPkg == null || foregroundPkg == lockedPackage
            val sameSessionPresent = session != null && session.packageName == lockedPackage
            val sessionExplicitlyStopped = session != null &&
                session.packageName == lockedPackage &&
                (session.state == 0 || session.state == 1)

            val shouldExit = if (lockedViaFixedMode) {
                !sameAppStillForeground
            } else {
                !sameAppStillForeground || !sameSessionPresent || sessionExplicitlyStopped
            }

            if (shouldExit) {
                if (exitPendingSinceMs == 0L) {
                    exitPendingSinceMs = now
                } else if (now - exitPendingSinceMs >= prefs.exitDelaySec * 1_000L) {
                    resetLock("fin de reproducción / salida de app")
                    refreshDisplayModes(force = true)
                }
                return
            } else {
                exitPendingSinceMs = 0L
                // Si el contenido cambió dentro de la misma app (nuevo episodio/vídeo), permitir re-evaluar
                if (!lockedViaFixedMode && session != null && session.isPlayingStable &&
                    session.sessionKey != lockedSessionKey
                ) {
                    LogStore.info("Nuevo contenido detectado en ${session.packageName}, re-evaluando…")
                    lockedSessionKey = null
                    candidateSessionKey = session.sessionKey
                    candidateSinceMs = now
                } else {
                    return
                }
            }
        }

        // 3. No hay modo bloqueado: evaluar si hay reproducción estable en app de la lista blanca
        if (session == null || !session.isPlayingStable) {
            candidateSessionKey = null
            candidateSinceMs = 0L
            resetOsdOnlyState()
            updateNotification(c.getString(R.string.notif_standby_fmt, displaySnapshot?.activeMode?.formatShort() ?: "HDMI"))
            return
        }

        val rule: AppRule? = rulesMap[session.packageName]
        if (rule == null || !rule.enabled) {
            candidateSessionKey = null
            candidateSinceMs = 0L
            handleOsdOnlySession(session, appLabel.ifBlank { session.packageName }, now, c.getString(R.string.tag_afr_off))
            return
        }

        if (candidateSessionKey != session.sessionKey) {
            candidateSessionKey = session.sessionKey
            candidateSinceMs = now
            LogStore.info("Reproducción en ${rule.displayName} (debounce ${prefs.switchDelaySec} s)")
            return
        }

        val elapsed = now - candidateSinceMs
        if (elapsed < prefs.switchDelaySec * 1_000L) {
            return
        }

        // Evitar re-muestrear agresivamente si falló justo hace unos segundos
        if (lastFailedSampleKey == session.sessionKey && now - lastFailedSampleMs < 4_000L) {
            return
        }

        LogStore.info("Midiendo FPS de ${rule.displayName}…")
        val sample = FpsDetector.detect(adb, session.packageName)
        if (sample == null) {
            lastFailedSampleKey = session.sessionKey
            lastFailedSampleMs = now
            LogStore.warn("Sin muestra FPS válida para ${rule.displayName} (reintentará)")
            return
        }

        val family = FpsDetector.classifyFamily(sample.fps)
        _snapshot.update {
            it.copy(
                measuredFps = sample.fps,
                detectedFamily = family,
                fpsMethod = sample.method,
                lastDetectedApp = rule.displayName,
                lastDetectedFps = sample.fps,
                lastDetectedMethod = sample.method,
                lastDetectedTargetFps = family?.let { f -> rule.targetForFamily(f) }
            )
        }

        if (family == null) {
            LogStore.warn(
                "FPS ${formatFps(sample.fps)} (${sample.method.label}) fuera de familias conocidas; sin cambio"
            )
            lastFailedSampleKey = session.sessionKey
            lastFailedSampleMs = now
            return
        }

        val targetFps = rule.targetForFamily(family)
        if (targetFps == null) {
            LogStore.info("${rule.displayName}: familia ${family.label} configurada como 'no cambiar'")
            refreshDisplayModes(force = false)
            val tvHz = displaySnapshot?.activeMode?.let { formatFps(it.fps) } ?: "—"
            showOsdIfEnabled(
                c.getString(R.string.osd_video_fmt, formatFps(sample.fps)),
                c.getString(R.string.osd_tv_no_switch_fmt, tvHz, sample.method.label),
                match = FpsDetector.isFpsMatchingTv(sample.fps, displaySnapshot?.activeMode?.fps)
            )
            lockedSessionKey = session.sessionKey
            lockedPackage = session.packageName
            lockedModeId = null
            lockedViaFixedMode = false
            return
        }

        refreshDisplayModes(force = true)
        val currentActive = displaySnapshot?.activeMode
        val tvHzNow = currentActive?.let { formatFps(it.fps) } ?: "—"
        val targetMode = displaySnapshot?.findMode(targetFps)
        if (targetMode == null) {
            LogStore.warn("No hay modo HDMI para ${formatFps(targetFps)} Hz en resolución actual")
            showOsdIfEnabled(
                c.getString(R.string.osd_video_fmt, formatFps(sample.fps)),
                c.getString(R.string.osd_tv_no_mode_fmt, tvHzNow, formatFps(targetFps), sample.method.label),
                match = FpsDetector.isFpsMatchingTv(sample.fps, currentActive?.fps)
            )
            return
        }

        val modeReason = "${rule.displayName} · ${formatFps(sample.fps)}→${formatFps(targetMode.fps)} Hz (${sample.method.label})"
        if (currentActive?.id == targetMode.id) {
            LogStore.ok("Already optimal ${targetMode.formatShort()} ($modeReason)")
            showOsdIfEnabled(
                c.getString(R.string.osd_video_fmt, formatFps(sample.fps)),
                c.getString(R.string.osd_tv_same_fmt, tvHzNow, sample.method.label),
                match = OsdMatch.MATCH
            )
            lockedSessionKey = session.sessionKey
            lockedPackage = session.packageName
            lockedModeId = targetMode.id
            lockedViaFixedMode = false
            _snapshot.update { it.copy(sessionLocked = true, activeMode = targetMode) }
            updateNotification("${rule.displayName} · ${formatFps(targetMode.fps)} Hz")
            return
        }

        // Show floating OSD with video FPS and current TV Hz before switching HDMI
        showOsdIfEnabled(
            c.getString(R.string.osd_video_fmt, formatFps(sample.fps)),
            c.getString(R.string.osd_tv_arrow_fmt, tvHzNow, formatFps(targetMode.fps), sample.method.label),
            durationMs = 5_500L,
            match = FpsDetector.isFpsMatchingTv(sample.fps, currentActive?.fps)
        )

        when (rule.switchMode) {
            SwitchMode.REOPEN -> {
                if (reopenedSessionKey == session.sessionKey) {
                    LogStore.info("Anti-bucle: ${rule.displayName} ya se reabrió para este vídeo")
                    lockedSessionKey = session.sessionKey
                    return
                }
                LogStore.info("Reabrir en ${rule.displayName}: Atrás → Cambio #${targetMode.id} → OK")
                reopenedSessionKey = session.sessionKey
                lockedSessionKey = session.sessionKey
                lockedPackage = session.packageName
                lockedModeId = targetMode.id
                lockedViaFixedMode = false
                exitPendingSinceMs = 0L

                // 1. Cerrar reproductor antes de tocar el HDMI (evita corte HDCP en caliente)
                adb.shell("input keyevent 4") // KEYCODE_BACK
                delay(700L)

                // 2. Cambiar modo HDMI fuera de la sesión DRM
                val applied = switcher.applyMode(targetMode.id, "$modeReason · reabrir")
                if (!applied) {
                    lockedModeId = null
                    lockedSessionKey = null
                    lockedPackage = null
                    return
                }

                _snapshot.update {
                    it.copy(
                        activeMode = targetMode,
                        overlayAppliedModeId = targetMode.id,
                        sessionLocked = true
                    )
                }
                updateNotification("${rule.displayName} · ${formatFps(targetMode.fps)} Hz (handshake…)")

                // 3. Esperar handshake HDMI + HDCP completo en TV/AVR
                delay(2_500L)
                refreshDisplayModes(force = true)
                val realModeId = displaySnapshot?.activeModeId
                if (realModeId == targetMode.id) {
                    LogStore.ok("Modo HDMI verificado: #$realModeId (${formatFps(targetMode.fps)} Hz)")
                } else {
                    LogStore.warn("Modo HDMI tras espera: #$realModeId (pedido #${targetMode.id})")
                }

                // 4. Comprobar que seguimos dentro de la misma app antes de pulsar OK
                val curFg = adb.shell("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -n 3")
                    .getOrNull()
                    ?.let { PlaybackMonitor.parseResumedPackage(it) }
                if (curFg == null || curFg == session.packageName) {
                    LogStore.info("Reabriendo reproducción en ${rule.displayName} (OK)")
                    adb.shell("input keyevent 23") // KEYCODE_DPAD_CENTER
                    val actualTvHz = displaySnapshot?.activeMode?.let { formatFps(it.fps) } ?: formatFps(targetMode.fps)
                    showOsdIfEnabled(
                        c.getString(R.string.osd_video_fmt, formatFps(sample.fps)),
                        c.getString(R.string.osd_tv_same_fmt, actualTvHz, sample.method.label),
                        durationMs = 4_500L,
                        match = FpsDetector.isFpsMatchingTv(sample.fps, displaySnapshot?.activeMode?.fps)
                    )
                    updateNotification(c.getString(R.string.notif_reopened_fmt, rule.displayName, formatFps(targetMode.fps)))
                } else {
                    LogStore.warn("Se salió de ${rule.displayName} (ahora $curFg); no se pulsa OK")
                }
                return
            }
            SwitchMode.PAUSE -> {
                LogStore.info("Pausa→Cambio→Reanudar en ${rule.displayName} (fps inicial ${formatFps(sample.fps)})")
                // Bloquear sesión antes de pausar para que histéresis no trate PAUSED como salida
                lockedSessionKey = session.sessionKey
                lockedPackage = session.packageName
                lockedModeId = targetMode.id
                lockedViaFixedMode = false
                exitPendingSinceMs = 0L

                adb.shell("input keyevent 127") // KEYCODE_MEDIA_PAUSE
                delay(500L)

                val applied = switcher.applyMode(targetMode.id, "$modeReason · pausa")
                if (!applied) {
                    lockedModeId = null
                    lockedSessionKey = null
                    lockedPackage = null
                    adb.shell("input keyevent 126") // KEYCODE_MEDIA_PLAY (recuperación)
                    return
                }

                _snapshot.update {
                    it.copy(
                        activeMode = targetMode,
                        overlayAppliedModeId = targetMode.id,
                        sessionLocked = true
                    )
                }
                updateNotification("${rule.displayName} · ${formatFps(targetMode.fps)} Hz (handshake…)")

                // Esperar a que TV/AVR complete el handshake HDMI + HDCP antes de reanudar
                delay(2_500L)
                refreshDisplayModes(force = true)
                val realModeId = displaySnapshot?.activeModeId
                if (realModeId == targetMode.id) {
                    LogStore.ok("Modo HDMI verificado: #${realModeId} (${formatFps(targetMode.fps)} Hz)")
                } else {
                    LogStore.warn("Modo HDMI tras espera: #$realModeId (pedido #${targetMode.id})")
                }

                val postMedia = adb.shell("dumpsys media_session").getOrNull().orEmpty()
                val postSession = PlaybackMonitor.selectPrimarySession(postMedia, enabledPackages)
                if (postSession != null && postSession.packageName == session.packageName) {
                    if (postSession.state == 2) {
                        LogStore.info("Reanudando ${rule.displayName} tras handshake HDMI")
                        adb.shell("input keyevent 126") // KEYCODE_MEDIA_PLAY
                    } else {
                        LogStore.info("${rule.displayName} sigue en ${postSession.stateLabel()}")
                    }
                    val actualTvHz = displaySnapshot?.activeMode?.let { formatFps(it.fps) } ?: formatFps(targetMode.fps)
                    showOsdIfEnabled(
                        c.getString(R.string.osd_video_fmt, formatFps(sample.fps)),
                        c.getString(R.string.osd_tv_same_fmt, actualTvHz, sample.method.label),
                        durationMs = 4_500L,
                        match = FpsDetector.isFpsMatchingTv(sample.fps, displaySnapshot?.activeMode?.fps)
                    )
                    updateNotification("${rule.displayName} · ${formatFps(targetMode.fps)} Hz (${sample.method.label})")
                } else {
                    LogStore.warn("${rule.displayName} cerró la sesión durante el cambio HDMI")
                }
                return
            }
            SwitchMode.DIRECT -> Unit
        }

        if (switcher.applyMode(targetMode.id, modeReason)) {
            lockedSessionKey = session.sessionKey
            lockedPackage = session.packageName
            lockedModeId = targetMode.id
            lockedViaFixedMode = false
            _snapshot.update {
                it.copy(
                    activeMode = targetMode,
                    overlayAppliedModeId = targetMode.id,
                    sessionLocked = true
                )
            }
            updateNotification("${rule.displayName} · ${formatFps(targetMode.fps)} Hz (${sample.method.label})")
        }
    }

    private fun resetLock(reason: String) {
        switcher.restoreBase(reason)
        lockedSessionKey = null
        lockedPackage = null
        lockedModeId = null
        lockedViaFixedMode = false
        candidateSessionKey = null
        candidateSinceMs = 0L
        exitPendingSinceMs = 0L
        lastFailedSampleKey = null
        reopenedSessionKey = null
        _snapshot.update {
            it.copy(
                overlayAppliedModeId = null,
                sessionLocked = false,
                measuredFps = null,
                detectedFamily = null,
                fpsMethod = FpsMethod.NONE,
                activeMode = displaySnapshot?.baseMode ?: it.activeMode
            )
        }
    }

    private suspend fun handleOsdOnlySession(
        session: com.shield.afr.data.PlaybackSession,
        appLabel: String,
        now: Long,
        tag: String
    ) {
        val prefs = ShieldAfrApp.instance.prefs
        if (!prefs.showFpsToast) return
        if (lastOsdShownKey == session.sessionKey) return

        if (osdCandidateKey != session.sessionKey) {
            osdCandidateKey = session.sessionKey
            osdCandidateSinceMs = now
            return
        }
        val waitMs = (prefs.switchDelaySec * 1_000L).coerceAtMost(2_000L)
        if (now - osdCandidateSinceMs < waitMs) return

        if (lastOsdFailedKey == session.sessionKey && now - lastOsdFailedMs < 4_000L) {
            return
        }

        val sample = FpsDetector.detect(adb, session.packageName)
        if (sample == null) {
            lastOsdFailedKey = session.sessionKey
            lastOsdFailedMs = now
            return
        }

        refreshDisplayModes(force = true)
        val tvHz = displaySnapshot?.activeMode?.let { formatFps(it.fps) } ?: "—"
        val family = FpsDetector.classifyFamily(sample.fps)

        lastOsdShownKey = session.sessionKey
        _snapshot.update {
            it.copy(
                measuredFps = sample.fps,
                detectedFamily = family,
                fpsMethod = sample.method,
                lastDetectedApp = appLabel,
                lastDetectedFps = sample.fps,
                lastDetectedMethod = sample.method,
                lastDetectedTargetFps = null
            )
        }
        LogStore.info("[$tag] $appLabel · Video ${formatFps(sample.fps)} fps · TV $tvHz Hz (${sample.method.label})")
        val c = lctx()
        showOsdIfEnabled(
            c.getString(R.string.osd_video_fmt, formatFps(sample.fps)),
            c.getString(R.string.osd_tv_tag_fmt, tvHz, tag, sample.method.label),
            durationMs = 5_000L,
            match = FpsDetector.isFpsMatchingTv(sample.fps, displaySnapshot?.activeMode?.fps)
        )
    }

    private fun lctx(): Context = LocaleHelper.localizedContext(this)

    private fun resetOsdOnlyState() {
        osdCandidateKey = null
        osdCandidateSinceMs = 0L
        lastOsdShownKey = null
        lastOsdFailedKey = null
    }

    private fun showOsdIfEnabled(
        fpsText: String,
        detailText: String,
        durationMs: Long = 5_000L,
        match: OsdMatch = OsdMatch.NEUTRAL
    ) {
        if (!ShieldAfrApp.instance.prefs.showFpsToast) return
        fpsToast.show(fpsText, detailText, durationMs, match)
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val c = lctx()
        val channel = NotificationChannel(
            CHANNEL_ID,
            c.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = c.getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_pulse)
            .setContentTitle("ShieldAFR")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pending)
            .build()
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        private const val CHANNEL_ID = "shield_afr_monitor"
        private const val NOTIFICATION_ID = 1001
        private const val POLL_INTERVAL_MS = 1_000L
        private const val DISPLAY_REFRESH_INTERVAL_MS = 5_000L

        const val ACTION_TEST_23976 = "com.shield.afr.ACTION_TEST_23976"
        const val ACTION_RECONNECT_ADB = "com.shield.afr.ACTION_RECONNECT_ADB"
        const val ACTION_SETTINGS_CHANGED = "com.shield.afr.ACTION_SETTINGS_CHANGED"
        const val ACTION_STOP = "com.shield.afr.ACTION_STOP"

        private val _snapshot = MutableStateFlow(AfrSnapshot())
        val snapshot: StateFlow<AfrSnapshot> = _snapshot.asStateFlow()

        @Volatile
        private var instance: AfrService? = null

        fun start(context: Context, action: String? = null) {
            val intent = Intent(context, AfrService::class.java).apply {
                this.action = action
            }
            context.startForegroundService(intent)
        }
    }
}

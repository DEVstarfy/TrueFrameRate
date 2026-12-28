package com.shield.afr.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.shield.afr.R
import com.shield.afr.ShieldAfrApp
import com.shield.afr.core.FpsDetector
import com.shield.afr.data.AdbState
import com.shield.afr.data.AfrSnapshot
import com.shield.afr.data.Fine24pEstimate
import com.shield.afr.data.LocaleHelper
import com.shield.afr.data.LogEntry
import com.shield.afr.data.LogLevel
import com.shield.afr.data.LogStore
import com.shield.afr.data.OsdPosition
import com.shield.afr.data.OsdStyle
import com.shield.afr.data.OsdTimeout
import com.shield.afr.data.PrefsStore
import com.shield.afr.data.formatFps
import com.shield.afr.data.formatSecondsHalfStep
import com.shield.afr.service.AfrService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var txtSubtitle: TextView
    private lateinit var pillAdb: TextView
    private lateinit var pillOverlay: TextView
    private lateinit var btnLang: Button
    private lateinit var btnModeToggle: Button
    private lateinit var bannerConflict: View
    private lateinit var bannerSingleMode: View

    // Simple mode
    private lateinit var layoutSimple: View
    private lateinit var txtSimpleHeadline: TextView
    private lateinit var txtSimpleDesc: TextView
    private lateinit var txtSimpleVideoFps: TextView
    private lateinit var txtSimpleTvHz: TextView
    private lateinit var btnSimpleMaster: Button
    private lateinit var btnSimpleOsd: Button
    private lateinit var btnSimpleApps: Button
    private lateinit var btnSimpleOsdTimeout: Button
    private lateinit var btnSimpleOsdPosition: Button
    private lateinit var btnSimpleOsdStyle: Button
    private lateinit var txtSimpleLast: TextView

    // Expert mode
    private lateinit var layoutExpert: View
    private lateinit var pillMethod: TextView
    private lateinit var txtAppName: TextView
    private lateinit var txtPackageAndState: TextView
    private lateinit var txtMeasuredFps: TextView
    private lateinit var txtFpsCaption: TextView
    private lateinit var txtActiveMode: TextView
    private lateinit var txtLockStatus: TextView
    private lateinit var txtFine24p: TextView
    private lateinit var btnMaster: Button
    private lateinit var btnTest: Button
    private lateinit var btnApps: Button
    private lateinit var btnSwitchMinus: Button
    private lateinit var btnSwitchPlus: Button
    private lateinit var txtSwitchDelay: TextView
    private lateinit var btnHandshakeMinus: Button
    private lateinit var btnHandshakePlus: Button
    private lateinit var txtHandshakeDelay: TextView
    private lateinit var btnExitMinus: Button
    private lateinit var btnExitPlus: Button
    private lateinit var txtExitDelay: TextView
    private lateinit var txtLastDetection: TextView
    private lateinit var btnToggleOsd: Button
    private lateinit var btnOsdTimeout: Button
    private lateinit var btnOsdPosition: Button
    private lateinit var btnOsdStyle: Button
    private lateinit var txtAdbHint: TextView
    private lateinit var btnReconnect: Button
    private lateinit var btnClearLog: Button
    private lateinit var scrollLogs: ScrollView
    private lateinit var txtLogs: TextView

    private var lastExpertState: Boolean? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupListeners()
        btnLang.text = LocaleHelper.chipLabel(ShieldAfrApp.instance.prefs.appLanguage)
        AfrService.start(this)

        lifecycleScope.launch {
            AfrService.snapshot.collect { snap -> renderSnapshot(snap) }
        }
        lifecycleScope.launch {
            LogStore.flow.collect { entries -> renderLogs(entries) }
        }

        val expert = ShieldAfrApp.instance.prefs.expertMode
        applyModeVisibility(expert, moveFocus = true)
    }

    override fun onResume() {
        super.onResume()
        btnLang.text = LocaleHelper.chipLabel(ShieldAfrApp.instance.prefs.appLanguage)
        AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
    }

    private fun bindViews() {
        txtSubtitle = findViewById(R.id.txtSubtitle)
        pillAdb = findViewById(R.id.pillAdb)
        pillOverlay = findViewById(R.id.pillOverlay)
        btnLang = findViewById(R.id.btnLang)
        btnModeToggle = findViewById(R.id.btnModeToggle)
        bannerConflict = findViewById(R.id.bannerConflict)
        bannerSingleMode = findViewById(R.id.bannerSingleMode)

        layoutSimple = findViewById(R.id.layoutSimple)
        txtSimpleHeadline = findViewById(R.id.txtSimpleHeadline)
        txtSimpleDesc = findViewById(R.id.txtSimpleDesc)
        txtSimpleVideoFps = findViewById(R.id.txtSimpleVideoFps)
        txtSimpleTvHz = findViewById(R.id.txtSimpleTvHz)
        btnSimpleMaster = findViewById(R.id.btnSimpleMaster)
        btnSimpleOsd = findViewById(R.id.btnSimpleOsd)
        btnSimpleApps = findViewById(R.id.btnSimpleApps)
        btnSimpleOsdTimeout = findViewById(R.id.btnSimpleOsdTimeout)
        btnSimpleOsdPosition = findViewById(R.id.btnSimpleOsdPosition)
        btnSimpleOsdStyle = findViewById(R.id.btnSimpleOsdStyle)
        txtSimpleLast = findViewById(R.id.txtSimpleLast)

        layoutExpert = findViewById(R.id.layoutExpert)
        pillMethod = findViewById(R.id.pillMethod)
        txtAppName = findViewById(R.id.txtAppName)
        txtPackageAndState = findViewById(R.id.txtPackageAndState)
        txtMeasuredFps = findViewById(R.id.txtMeasuredFps)
        txtFpsCaption = findViewById(R.id.txtFpsCaption)
        txtActiveMode = findViewById(R.id.txtActiveMode)
        txtLockStatus = findViewById(R.id.txtLockStatus)
        txtFine24p = findViewById(R.id.txtFine24p)
        btnMaster = findViewById(R.id.btnMaster)
        btnTest = findViewById(R.id.btnTest)
        btnApps = findViewById(R.id.btnApps)
        btnSwitchMinus = findViewById(R.id.btnSwitchMinus)
        btnSwitchPlus = findViewById(R.id.btnSwitchPlus)
        txtSwitchDelay = findViewById(R.id.txtSwitchDelay)
        btnHandshakeMinus = findViewById(R.id.btnHandshakeMinus)
        btnHandshakePlus = findViewById(R.id.btnHandshakePlus)
        txtHandshakeDelay = findViewById(R.id.txtHandshakeDelay)
        btnExitMinus = findViewById(R.id.btnExitMinus)
        btnExitPlus = findViewById(R.id.btnExitPlus)
        txtExitDelay = findViewById(R.id.txtExitDelay)
        txtLastDetection = findViewById(R.id.txtLastDetection)
        btnToggleOsd = findViewById(R.id.btnToggleOsd)
        btnOsdTimeout = findViewById(R.id.btnOsdTimeout)
        btnOsdPosition = findViewById(R.id.btnOsdPosition)
        btnOsdStyle = findViewById(R.id.btnOsdStyle)
        txtAdbHint = findViewById(R.id.txtAdbHint)
        btnReconnect = findViewById(R.id.btnReconnect)
        btnClearLog = findViewById(R.id.btnClearLog)
        scrollLogs = findViewById(R.id.scrollLogs)
        txtLogs = findViewById(R.id.txtLogs)
    }

    private fun setupListeners() {
        val prefs = ShieldAfrApp.instance.prefs

        btnLang.setOnClickListener {
            val next = LocaleHelper.nextLanguage(prefs.appLanguage)
            prefs.appLanguage = next
            LogStore.info("Language → $next")
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
            recreate()
        }

        btnModeToggle.setOnClickListener {
            val next = !prefs.expertMode
            prefs.expertMode = next
            applyModeVisibility(next, moveFocus = false)
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        val toggleMaster = View.OnClickListener {
            val next = !prefs.masterEnabled
            prefs.masterEnabled = next
            LogStore.info(if (next) "Master switch: ON" else "Master switch: OFF")
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        val toggleOsd = View.OnClickListener {
            val next = !prefs.showFpsToast
            prefs.showFpsToast = next
            LogStore.info(if (next) "FPS OSD banner: ON" else "FPS OSD banner: OFF")
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        val openApps = View.OnClickListener {
            startActivity(Intent(this, AppsActivity::class.java))
        }

        btnSimpleMaster.setOnClickListener(toggleMaster)
        btnMaster.setOnClickListener(toggleMaster)

        btnSimpleOsd.setOnClickListener(toggleOsd)
        btnToggleOsd.setOnClickListener(toggleOsd)

        val cycleOsdTimeout = View.OnClickListener {
            val next = prefs.osdTimeout.next()
            prefs.osdTimeout = next
            LogStore.info("OSD auto-hide → ${next.name}")
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }
        val cycleOsdPosition = View.OnClickListener {
            val next = prefs.osdPosition.next()
            prefs.osdPosition = next
            LogStore.info("OSD position → ${next.name}")
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }
        val cycleOsdStyle = View.OnClickListener {
            val next = prefs.osdStyle.next()
            prefs.osdStyle = next
            LogStore.info("OSD style → ${next.name}")
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        btnSimpleOsdTimeout.setOnClickListener(cycleOsdTimeout)
        btnOsdTimeout.setOnClickListener(cycleOsdTimeout)
        btnSimpleOsdPosition.setOnClickListener(cycleOsdPosition)
        btnOsdPosition.setOnClickListener(cycleOsdPosition)
        btnSimpleOsdStyle.setOnClickListener(cycleOsdStyle)
        btnOsdStyle.setOnClickListener(cycleOsdStyle)

        btnSimpleApps.setOnClickListener(openApps)
        btnApps.setOnClickListener(openApps)

        btnTest.setOnClickListener {
            AfrService.start(this, AfrService.ACTION_TEST_23976)
        }

        btnSwitchMinus.setOnClickListener {
            prefs.switchDelaySec = prefs.switchDelaySec - 1
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }
        btnSwitchPlus.setOnClickListener {
            prefs.switchDelaySec = prefs.switchDelaySec + 1
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        btnHandshakeMinus.setOnClickListener {
            prefs.handshakeDelayMs = prefs.handshakeDelayMs - PrefsStore.HANDSHAKE_STEP_MS
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }
        btnHandshakePlus.setOnClickListener {
            prefs.handshakeDelayMs = prefs.handshakeDelayMs + PrefsStore.HANDSHAKE_STEP_MS
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        btnExitMinus.setOnClickListener {
            prefs.exitDelaySec = prefs.exitDelaySec - 1
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }
        btnExitPlus.setOnClickListener {
            prefs.exitDelaySec = prefs.exitDelaySec + 1
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        btnReconnect.setOnClickListener {
            AfrService.start(this, AfrService.ACTION_RECONNECT_ADB)
        }

        btnClearLog.setOnClickListener {
            LogStore.clear()
            LogStore.info("Log cleared")
        }
    }

    private fun applyModeVisibility(expert: Boolean, moveFocus: Boolean) {
        if (lastExpertState == expert) return
        lastExpertState = expert

        layoutSimple.visibility = if (expert) View.GONE else View.VISIBLE
        layoutExpert.visibility = if (expert) View.VISIBLE else View.GONE
        pillOverlay.visibility = if (expert) View.VISIBLE else View.GONE
        btnModeToggle.setText(if (expert) R.string.btn_simple_mode else R.string.btn_expert_mode)
        txtSubtitle.text = if (expert) {
            "${Build.DEVICE} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        } else {
            getString(R.string.subtitle_simple)
        }

        if (moveFocus) {
            if (expert) btnMaster.requestFocus() else btnSimpleMaster.requestFocus()
        }
    }

    private fun adbStateText(state: AdbState): String = when (state) {
        AdbState.DISCONNECTED -> getString(R.string.adb_disconnected)
        AdbState.CONNECTING -> getString(R.string.adb_connecting)
        AdbState.WAITING_AUTH -> getString(R.string.adb_waiting_auth)
        AdbState.CONNECTED -> getString(R.string.adb_connected)
        AdbState.ERROR -> getString(R.string.adb_error)
    }

    private fun renderSnapshot(s: AfrSnapshot) {
        val expert = s.expertMode
        applyModeVisibility(expert, moveFocus = false)

        val displayAppName = s.activeAppName.ifBlank { getString(R.string.app_waiting) }

        // Header status pill
        pillAdb.text = if (expert) {
            getString(R.string.pill_adb_fmt, adbStateText(s.adbState))
        } else {
            when (s.adbState) {
                AdbState.CONNECTED -> getString(R.string.pill_simple_ready)
                AdbState.WAITING_AUTH -> getString(R.string.pill_simple_auth)
                AdbState.CONNECTING -> getString(R.string.pill_simple_connecting)
                AdbState.ERROR, AdbState.DISCONNECTED -> getString(R.string.pill_simple_offline)
            }
        }
        when (s.adbState) {
            AdbState.CONNECTED -> {
                pillAdb.setBackgroundResource(R.drawable.bg_pill_ok)
                pillAdb.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
            }
            AdbState.WAITING_AUTH, AdbState.CONNECTING -> {
                pillAdb.setBackgroundResource(R.drawable.bg_pill_warn)
                pillAdb.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
            }
            AdbState.ERROR, AdbState.DISCONNECTED -> {
                pillAdb.setBackgroundResource(R.drawable.bg_pill_err)
                pillAdb.setTextColor(ContextCompat.getColor(this, R.color.status_err))
            }
        }

        // Conflict & single-mode display banners
        bannerConflict.visibility = if (s.conflictDetected) View.VISIBLE else View.GONE
        bannerSingleMode.visibility = if (s.singleModeDisplay) View.VISIBLE else View.GONE

        // --- Simple mode ---
        txtSimpleHeadline.text = when {
            s.adbState == AdbState.WAITING_AUTH -> getString(R.string.simple_title_auth)
            s.adbState == AdbState.ERROR -> getString(R.string.simple_title_error)
            s.singleModeDisplay -> getString(R.string.btn_master_unavailable)
            !s.masterEnabled -> getString(R.string.simple_title_paused)
            s.playbackState.startsWith("PLAYING") && s.activeAppName.isNotBlank() ->
                getString(R.string.simple_title_playing_fmt, s.activeAppName)
            s.activeAppName.isNotBlank() && s.sessionLocked ->
                getString(R.string.simple_title_app_ready_fmt, s.activeAppName)
            else -> getString(R.string.simple_title_ready)
        }
        txtSimpleDesc.text = when {
            s.adbState == AdbState.WAITING_AUTH -> getString(R.string.simple_desc_auth)
            s.adbState == AdbState.ERROR -> getString(R.string.simple_desc_error)
            s.singleModeDisplay -> getString(R.string.single_mode_banner)
            !s.masterEnabled -> getString(R.string.simple_desc_paused)
            else -> getString(R.string.simple_desc_ready)
        }

        txtSimpleVideoFps.text = s.measuredFps?.let { "${formatFps(it)} fps" } ?: "—"
        txtSimpleTvHz.text = s.activeMode?.let { "${it.formatResolutionShort()} · ${formatFps(it.fps)} Hz" } ?: "—"

        if (s.singleModeDisplay) {
            btnSimpleMaster.setText(R.string.btn_master_unavailable)
            btnSimpleMaster.setBackgroundResource(R.drawable.bg_button_tv)
            btnSimpleMaster.isEnabled = false
            btnSimpleMaster.alpha = 0.5f
        } else if (s.masterEnabled) {
            btnSimpleMaster.setText(R.string.btn_master_on)
            btnSimpleMaster.setBackgroundResource(R.drawable.bg_button_accent)
            btnSimpleMaster.isEnabled = true
            btnSimpleMaster.alpha = 1f
        } else {
            btnSimpleMaster.setText(R.string.btn_master_off)
            btnSimpleMaster.setBackgroundResource(R.drawable.bg_button_tv)
            btnSimpleMaster.isEnabled = true
            btnSimpleMaster.alpha = 1f
        }

        val timeoutLabel = osdTimeoutLabel(s.osdTimeout)
        val posLabel = osdPositionLabel(s.osdPosition)
        val styleLabel = osdStyleLabel(s.osdStyle)

        btnSimpleOsd.setText(if (s.showFpsToast) R.string.btn_osd_on else R.string.btn_osd_off)
        btnSimpleOsdTimeout.text = getString(R.string.osd_chip_timeout_fmt, timeoutLabel)
        btnSimpleOsdPosition.text = getString(R.string.osd_chip_pos_fmt, posLabel)
        btnSimpleOsdStyle.text = getString(R.string.osd_chip_style_fmt, styleLabel)
        val osdChipsAlpha = if (s.showFpsToast) 1f else 0.45f
        btnSimpleOsdTimeout.isEnabled = s.showFpsToast
        btnSimpleOsdPosition.isEnabled = s.showFpsToast
        btnSimpleOsdStyle.isEnabled = s.showFpsToast
        btnSimpleOsdTimeout.alpha = osdChipsAlpha
        btnSimpleOsdPosition.alpha = osdChipsAlpha
        btnSimpleOsdStyle.alpha = osdChipsAlpha
        txtSimpleLast.text = if (s.lastDetectedFps != null) {
            val suffix = s.lastDetectedTargetFps?.let {
                getString(R.string.simple_last_arrow_fmt, formatFps(it))
            } ?: getString(R.string.simple_last_no_change)
            getString(R.string.simple_last_fmt, s.lastDetectedApp, formatFps(s.lastDetectedFps), suffix)
        } else {
            getString(R.string.simple_last_none)
        }

        // --- Expert mode ---
        if (s.overlayAllowed) {
            pillOverlay.text = if (s.overlayAppliedModeId != null) {
                getString(R.string.pill_overlay_mode_fmt, s.overlayAppliedModeId)
            } else {
                getString(R.string.pill_overlay_ready)
            }
            pillOverlay.setBackgroundResource(
                if (s.overlayAppliedModeId != null) R.drawable.bg_pill_accent else R.drawable.bg_pill_ok
            )
            pillOverlay.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (s.overlayAppliedModeId != null) R.color.accent_terracotta else R.color.status_ok
                )
            )
        } else {
            pillOverlay.setText(R.string.pill_overlay_missing)
            pillOverlay.setBackgroundResource(R.drawable.bg_pill_err)
            pillOverlay.setTextColor(ContextCompat.getColor(this, R.color.status_err))
        }

        txtAppName.text = displayAppName
        txtPackageAndState.text = "${s.activePackage}  ·  ${s.playbackState}"

        if (s.measuredFps != null) {
            txtMeasuredFps.text = formatFps(s.measuredFps)
            txtFpsCaption.text = s.detectedFamily?.let {
                getString(R.string.label_fps_family_fmt, it.label)
            } ?: getString(R.string.label_fps_measured)
        } else {
            txtMeasuredFps.text = "—"
            txtFpsCaption.setText(R.string.label_fps_measured)
        }

        pillMethod.text = getString(R.string.pill_method_fmt, s.fpsMethod.label)
        if (s.fpsMethod.label == "latency" || s.fpsMethod.label == "timestats") {
            pillMethod.setBackgroundResource(R.drawable.bg_pill_accent)
            pillMethod.setTextColor(ContextCompat.getColor(this, R.color.accent_terracotta))
        } else {
            pillMethod.setBackgroundResource(R.drawable.bg_pill_neutral)
            pillMethod.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }

        txtActiveMode.text = s.activeMode?.formatShort() ?: "—"
        txtLockStatus.setText(
            when {
                s.testRunning -> R.string.lock_test
                s.sessionLocked -> R.string.lock_active
                else -> R.string.lock_free
            }
        )
        txtLockStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (s.sessionLocked || s.testRunning) R.color.accent_terracotta else R.color.text_secondary
            )
        )

        val fine = s.fine24pAnalysis
        if (fine != null && fine.estimate != Fine24pEstimate.NONE) {
            txtFine24p.visibility = View.VISIBLE
            when (fine.estimate) {
                Fine24pEstimate.PROBABLY_23976 -> {
                    txtFine24p.text = getString(R.string.fine_24p_23976_fmt, fine.frameCount)
                    txtFine24p.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
                }
                Fine24pEstimate.PROBABLY_24000 -> {
                    txtFine24p.text = getString(R.string.fine_24p_24000_fmt, fine.doublets22Count, fine.frameCount)
                    txtFine24p.setTextColor(ContextCompat.getColor(this, R.color.accent_terracotta))
                }
                Fine24pEstimate.INSUFFICIENT_FRAMES -> {
                    txtFine24p.text = getString(
                        R.string.fine_24p_collecting_fmt,
                        fine.frameCount,
                        FpsDetector.FINE_24P_MIN_INTERVALS
                    )
                    txtFine24p.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
                }
                Fine24pEstimate.NONE -> Unit
            }
        } else {
            txtFine24p.visibility = View.GONE
        }

        if (s.singleModeDisplay) {
            btnMaster.setText(R.string.btn_master_unavailable)
            btnMaster.setBackgroundResource(R.drawable.bg_button_tv)
            btnMaster.isEnabled = false
            btnMaster.alpha = 0.5f
        } else if (s.masterEnabled) {
            btnMaster.setText(R.string.btn_master_on)
            btnMaster.setBackgroundResource(R.drawable.bg_button_accent)
            btnMaster.isEnabled = true
            btnMaster.alpha = 1f
        } else {
            btnMaster.setText(R.string.btn_master_off)
            btnMaster.setBackgroundResource(R.drawable.bg_button_tv)
            btnMaster.isEnabled = true
            btnMaster.alpha = 1f
        }

        btnTest.setText(if (s.testRunning) R.string.btn_test_running else R.string.btn_test)
        btnTest.isEnabled = !s.testRunning && !s.singleModeDisplay
        btnTest.alpha = if (s.singleModeDisplay) 0.5f else 1f

        txtSwitchDelay.text = "${s.switchDelaySec} s"
        txtHandshakeDelay.text = formatSecondsHalfStep(s.handshakeDelayMs)
        txtExitDelay.text = "${s.exitDelaySec} s"

        if (s.lastDetectedFps != null) {
            val targetText = s.lastDetectedTargetFps?.let { " → ${formatFps(it)} Hz" } ?: ""
            txtLastDetection.text =
                "${s.lastDetectedApp} · ${formatFps(s.lastDetectedFps)} fps (${s.lastDetectedMethod.label})$targetText"
            txtLastDetection.setTextColor(ContextCompat.getColor(this, R.color.accent_terracotta))
        } else {
            txtLastDetection.setText(R.string.last_detection_none)
            txtLastDetection.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
        }

        if (s.showFpsToast) {
            btnToggleOsd.setText(R.string.btn_osd_on)
            btnToggleOsd.setBackgroundResource(R.drawable.bg_chip_active)
            btnToggleOsd.setTextColor(ContextCompat.getColor(this, R.color.accent_terracotta))
        } else {
            btnToggleOsd.setText(R.string.btn_osd_off)
            btnToggleOsd.setBackgroundResource(R.drawable.bg_chip_tv)
            btnToggleOsd.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
        }
        btnOsdTimeout.text = timeoutLabel
        btnOsdPosition.text = posLabel
        btnOsdStyle.text = styleLabel
        btnOsdTimeout.isEnabled = s.showFpsToast
        btnOsdPosition.isEnabled = s.showFpsToast
        btnOsdStyle.isEnabled = s.showFpsToast
        btnOsdTimeout.alpha = osdChipsAlpha
        btnOsdPosition.alpha = osdChipsAlpha
        btnOsdStyle.alpha = osdChipsAlpha

        txtAdbHint.text = when {
            s.adbState == AdbState.WAITING_AUTH -> getString(R.string.adb_hint_auth)
            s.adbState == AdbState.ERROR && s.adbDetail.isNotBlank() ->
                getString(R.string.adb_hint_error_fmt, s.adbDetail)
            s.adbState == AdbState.CONNECTED -> getString(R.string.adb_hint_connected)
            else -> getString(R.string.adb_hint_default)
        }
    }

    private fun renderLogs(entries: List<LogEntry>) {
        if (entries.isEmpty()) {
            txtLogs.setText(R.string.logs_empty)
            return
        }
        val colorTs = ContextCompat.getColor(this, R.color.text_muted)
        val colorInfo = ContextCompat.getColor(this, R.color.text_secondary)
        val colorOk = ContextCompat.getColor(this, R.color.status_ok)
        val colorWarn = ContextCompat.getColor(this, R.color.status_warn)
        val colorErr = ContextCompat.getColor(this, R.color.status_err)

        val sb = SpannableStringBuilder()
        entries.forEachIndexed { idx, entry ->
            if (idx > 0) sb.append("\n")
            val tsStart = sb.length
            sb.append(entry.timestamp).append("  ")
            sb.setSpan(ForegroundColorSpan(colorTs), tsStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

            val levelColor = when (entry.level) {
                LogLevel.OK -> colorOk
                LogLevel.WARN -> colorWarn
                LogLevel.ERR -> colorErr
                LogLevel.INFO -> colorInfo
            }
            val msgStart = sb.length
            sb.append(entry.message)
            sb.setSpan(ForegroundColorSpan(levelColor), msgStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        txtLogs.text = sb
        scrollLogs.post { scrollLogs.fullScroll(View.FOCUS_DOWN) }
    }

    private fun osdTimeoutLabel(timeout: OsdTimeout): String = when (timeout) {
        OsdTimeout.ALWAYS -> getString(R.string.osd_timeout_always)
        OsdTimeout.SEC_5 -> getString(R.string.osd_timeout_5s)
        OsdTimeout.SEC_10 -> getString(R.string.osd_timeout_10s)
        OsdTimeout.SEC_15 -> getString(R.string.osd_timeout_15s)
    }

    private fun osdPositionLabel(position: OsdPosition): String = when (position) {
        OsdPosition.BOTTOM -> getString(R.string.osd_pos_bottom)
        OsdPosition.TOP -> getString(R.string.osd_pos_top)
    }

    private fun osdStyleLabel(style: OsdStyle): String = when (style) {
        OsdStyle.COMPACT -> getString(R.string.osd_style_compact)
        OsdStyle.DETAILED -> getString(R.string.osd_style_detailed)
    }
}

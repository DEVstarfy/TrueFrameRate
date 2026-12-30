package com.shield.afr.ui

import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.shield.afr.R
import com.shield.afr.ShieldAfrApp
import com.shield.afr.data.LocaleHelper
import com.shield.afr.data.PrefsStore
import com.shield.afr.data.formatSecondsHalfStep
import com.shield.afr.service.AfrService

/** One remote-friendly list: OK on a row moves to the next value. */
class SettingsActivity : AppCompatActivity() {
    private val prefs get() = ShieldAfrApp.instance.prefs
    private lateinit var list: LinearLayout
    private val refreshers = mutableListOf<() -> Unit>()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(20), dp(32), dp(28))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@SettingsActivity, R.color.bg_canvas))
            addView(list)
        })
        list.addView(label(getString(R.string.settings_title), 22f, R.color.text_primary))

        section(R.string.section_switching)
        row(R.string.set_speed, R.string.set_speed_desc, { SettingLabels.speed(this, prefs.speedPreset) }) {
            prefs.speedPreset = prefs.speedPreset.next()
        }
        row(R.string.set_episodes, R.string.set_episodes_desc, { SettingLabels.episodes(this, prefs.episodePolicy) }) {
            prefs.episodePolicy = prefs.episodePolicy.next()
        }
        row(R.string.set_correct, R.string.set_correct_desc, { SettingLabels.onOff(this, prefs.correctWhilePlaying) }) {
            prefs.correctWhilePlaying = !prefs.correctWhilePlaying
        }
        row(R.string.set_remember, R.string.set_remember_desc, { SettingLabels.onOff(this, prefs.rememberRates) }) {
            prefs.rememberRates = !prefs.rememberRates
        }
        row(R.string.set_forget, R.string.set_forget_desc, { ShieldAfrApp.instance.memory.size.toString() }) {
            ShieldAfrApp.instance.memory.clear()
        }
        row(R.string.set_extra, R.string.set_extra_desc, { SettingLabels.seconds(this, prefs.switchDelaySec) }) {
            prefs.switchDelaySec = (prefs.switchDelaySec + 1) % 11
        }
        row(R.string.set_handshake, R.string.set_handshake_desc, { formatSecondsHalfStep(prefs.handshakeDelayMs) }) {
            val next = prefs.handshakeDelayMs + PrefsStore.HANDSHAKE_STEP_MS
            prefs.handshakeDelayMs = if (next > PrefsStore.MAX_HANDSHAKE_DELAY_MS) PrefsStore.MIN_HANDSHAKE_DELAY_MS else next
        }
        row(R.string.set_exit, R.string.set_exit_desc, { SettingLabels.seconds(this, prefs.exitDelaySec) }) {
            prefs.exitDelaySec = prefs.exitDelaySec % 15 + 1
        }

        section(R.string.section_badge)
        row(R.string.set_badge, R.string.set_badge_desc, { SettingLabels.onOff(this, prefs.showFpsToast) }) {
            prefs.showFpsToast = !prefs.showFpsToast
        }
        badgeRow(R.string.set_when, R.string.set_when_desc, { SettingLabels.whenShown(this, prefs.osdWhen) }) {
            prefs.osdWhen = prefs.osdWhen.next()
        }
        badgeRow(R.string.set_style, R.string.set_style_desc, { SettingLabels.style(this, prefs.osdStyle) }) {
            prefs.osdStyle = prefs.osdStyle.next()
        }
        badgeRow(R.string.set_timeout, R.string.set_timeout_desc, { SettingLabels.timeout(this, prefs.osdTimeout) }) {
            prefs.osdTimeout = prefs.osdTimeout.next()
        }
        badgeRow(R.string.set_position, R.string.set_position_desc, { SettingLabels.position(this, prefs.osdPosition) }) {
            prefs.osdPosition = prefs.osdPosition.next()
        }
        badgeRow(R.string.set_size, R.string.set_size_desc, { SettingLabels.size(this, prefs.osdSize) }) {
            prefs.osdSize = prefs.osdSize.next()
        }
        badgeRow(R.string.set_opacity, R.string.set_opacity_desc, { "${prefs.osdOpacity.percent}%" }) {
            prefs.osdOpacity = prefs.osdOpacity.next()
        }
        badgeRow(R.string.set_badge_delay, R.string.set_badge_delay_desc, { SettingLabels.seconds(this, prefs.osdDelaySec) }) {
            prefs.osdDelaySec = (prefs.osdDelaySec + 1) % 7
        }

        list.addView(label(getString(R.string.about_text), 11.5f, R.color.text_muted).apply { setPadding(0, dp(20), 0, 0) })
        list.getChildAt(2).requestFocus()
    }

    private fun section(title: Int) {
        list.addView(label(getString(title), 11.5f, R.color.accent_terracotta).apply { setPadding(0, dp(20), 0, dp(6)) })
    }

    /** Badge options also show the badge itself, so each change is visible right away. */
    private fun badgeRow(title: Int, summary: Int, value: () -> String, change: () -> Unit) =
        row(title, summary, value) {
            change()
            if (prefs.showFpsToast) AfrService.start(this, AfrService.ACTION_PREVIEW_BADGE)
        }

    private fun row(title: Int, summary: Int, value: () -> String, change: () -> Unit) {
        val valueView = label(value(), 14f, R.color.accent_terracotta).apply { gravity = Gravity.END }
        refreshers += { valueView.text = value() }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(getString(title), 14.5f, R.color.text_primary))
            addView(label(getString(summary), 11.5f, R.color.text_secondary))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            setBackgroundResource(R.drawable.bg_button_tv)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(valueView, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(20) })
            setOnClickListener {
                change()
                refreshers.forEach { it() }
                AfrService.start(this@SettingsActivity, AfrService.ACTION_SETTINGS_CHANGED)
            }
        }
        list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(ContextCompat.getColor(this@SettingsActivity, color))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

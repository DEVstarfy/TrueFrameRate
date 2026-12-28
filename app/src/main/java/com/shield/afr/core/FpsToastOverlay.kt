package com.shield.afr.core

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.shield.afr.data.LogStore
import com.shield.afr.data.OsdPosition
import com.shield.afr.data.OsdStyle

enum class OsdMatch {
    NEUTRAL,
    MATCH,
    MISMATCH
}

/**
 * Floating minimalist OSD pill showing video FPS, TV output resolution, and live TV Hz.
 * Green checkmark (✓) when matching, red cross (✕) when mismatched.
 * Supports top/bottom positioning, compact/detailed styles, and configurable OLED auto-hide
 * (0L = always visible while playback is active).
 */
class FpsToastOverlay(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var activeView: View? = null
    private var dismissRunnable: Runnable? = null

    fun show(
        fpsText: String,
        detailText: String,
        durationMs: Long = 5_000L,
        match: OsdMatch = OsdMatch.NEUTRAL,
        position: OsdPosition = OsdPosition.BOTTOM,
        style: OsdStyle = OsdStyle.DETAILED
    ) {
        if (!Settings.canDrawOverlays(context)) return

        mainHandler.post {
            dismissImmediate()
            try {
                val slideOffset = if (position == OsdPosition.TOP) -dp(10f) else dp(10f)
                val container = buildToastView(fpsText, detailText, match, style).apply {
                    alpha = 0f
                    translationY = slideOffset
                }

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = when (position) {
                        OsdPosition.TOP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        OsdPosition.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    }
                    y = if (position == OsdPosition.TOP) dp(30f).toInt() else dp(44f).toInt()
                    title = "ShieldAFR_FpsOsd"
                }

                windowManager.addView(container, params)
                activeView = container

                container.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220L)
                    .start()

                // durationMs <= 0 means "Always visible" until playback stops or dismiss() is called
                if (durationMs > 0L) {
                    val runnable = Runnable { fadeOutAndRemove(container, position) }
                    dismissRunnable = runnable
                    mainHandler.postDelayed(runnable, durationMs)
                }
            } catch (e: Exception) {
                LogStore.warn("Failed to show FPS OSD: ${e.message}")
                activeView = null
            }
        }
    }

    fun dismiss() {
        mainHandler.post { dismissImmediate() }
    }

    private fun fadeOutAndRemove(view: View, position: OsdPosition) {
        if (activeView !== view) return
        val exitOffset = if (position == OsdPosition.TOP) -dp(6f) else dp(6f)
        view.animate()
            .alpha(0f)
            .translationY(exitOffset)
            .setDuration(300L)
            .withEndAction {
                if (activeView === view) {
                    removeSafely(view)
                    activeView = null
                }
            }
            .start()
    }

    private fun dismissImmediate() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        activeView?.let {
            it.animate().cancel()
            removeSafely(it)
        }
        activeView = null
    }

    private fun removeSafely(view: View) {
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Exception) {
        }
    }

    private fun buildToastView(
        fpsText: String,
        detailText: String,
        match: OsdMatch,
        style: OsdStyle
    ): View {
        val borderColor = when (match) {
            OsdMatch.MATCH -> "#36503B"
            OsdMatch.MISMATCH -> "#5E342E"
            OsdMatch.NEUTRAL -> "#3D3B35"
        }

        val compact = style == OsdStyle.COMPACT
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999f)
            setColor(Color.parseColor(if (compact) "#D91C1B19" else "#E61C1B19"))
            setStroke(dp(1f).toInt().coerceAtLeast(1), Color.parseColor(borderColor))
        }

        val indicator: View = when (match) {
            OsdMatch.MATCH -> buildGlyphBadge("✓", "#84B08A", "#1B261D", compact)
            OsdMatch.MISMATCH -> buildGlyphBadge("✕", "#D07062", "#2A1B19", compact)
            OsdMatch.NEUTRAL -> View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#D97757"))
                }
                val dotSize = dp(if (compact) 7f else 8f).toInt()
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    marginEnd = dp(if (compact) 8f else 10f).toInt()
                }
            }
        }

        val txtFps = TextView(context).apply {
            text = fpsText
            setTextColor(Color.parseColor("#F4F1EA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 13.5f else 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        val sep = TextView(context).apply {
            text = if (compact) " · " else "  ·  "
            setTextColor(Color.parseColor("#6E6A61"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 12f else 13f)
        }

        val txtDetail = TextView(context).apply {
            text = detailText
            setTextColor(Color.parseColor("#B5AFA4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 11.5f else 12.5f)
            typeface = Typeface.MONOSPACE
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            elevation = dp(10f)
            setPadding(
                dp(if (compact) 10f else 14f).toInt(),
                dp(if (compact) 6f else 9f).toInt(),
                dp(if (compact) 14f else 20f).toInt(),
                dp(if (compact) 6f else 9f).toInt()
            )
            addView(indicator)
            addView(txtFps)
            addView(sep)
            addView(txtDetail)
        }
    }

    private fun buildGlyphBadge(symbol: String, fgHex: String, bgHex: String, compact: Boolean): TextView {
        val size = dp(if (compact) 17f else 20f).toInt()
        return TextView(context).apply {
            text = symbol
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 10.5f else 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(bgHex))
            }
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(if (compact) 7f else 10f).toInt()
            }
        }
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)
}

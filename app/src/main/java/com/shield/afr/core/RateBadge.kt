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
import com.shield.afr.data.PrefsStore

/** The small on-screen badge. Every view operation runs on the main thread. */
class RateBadge(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: View? = null
    private var pendingShow: Runnable? = null
    private var pendingHide: Runnable? = null

    fun show(content: BadgeContent, prefs: PrefsStore, delayMs: Long = prefs.osdDelaySec * 1_000L) {
        handler.post {
            cancelPending()
            val job = Runnable {
                pendingShow = null
                showNow(content, prefs)
            }
            pendingShow = job
            handler.postDelayed(job, delayMs)
        }
    }

    fun dismiss() {
        handler.post {
            cancelPending()
            remove()
        }
    }

    private fun showNow(content: BadgeContent, prefs: PrefsStore) {
        remove()
        if (!Settings.canDrawOverlays(context)) return
        val position = prefs.osdPosition
        val slide = dp(if (position.isTop) -8f else 8f)
        val badge = build(content, prefs).apply {
            alpha = 0f
            translationY = slide
        }
        try {
            windows.addView(badge, params(position))
        } catch (e: Exception) {
            LogStore.warn("Couldn't show the badge: ${e.message}")
            return
        }
        view = badge
        badge.animate().alpha(1f).translationY(0f).setDuration(220L).start()
        val duration = prefs.osdTimeout.durationMs
        if (duration > 0L) {
            val hide = Runnable { fadeOut(badge) }
            pendingHide = hide
            handler.postDelayed(hide, duration)
        }
    }

    private fun fadeOut(badge: View) {
        if (view !== badge) return
        badge.animate().alpha(0f).setDuration(350L).withEndAction { if (view === badge) remove() }.start()
    }

    private fun cancelPending() {
        pendingShow?.let(handler::removeCallbacks)
        pendingHide?.let(handler::removeCallbacks)
        pendingShow = null
        pendingHide = null
    }

    private fun remove() {
        val old = view ?: return
        view = null
        old.animate().cancel()
        try {
            windows.removeViewImmediate(old)
        } catch (_: Exception) {
            // Already gone.
        }
    }

    private fun params(position: OsdPosition) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        val vertical = if (position.isTop) Gravity.TOP else Gravity.BOTTOM
        val horizontal = when (position) {
            OsdPosition.TOP_LEFT, OsdPosition.BOTTOM_LEFT -> Gravity.LEFT
            OsdPosition.TOP_CENTER, OsdPosition.BOTTOM_CENTER -> Gravity.CENTER_HORIZONTAL
            OsdPosition.TOP_RIGHT, OsdPosition.BOTTOM_RIGHT -> Gravity.RIGHT
        }
        gravity = vertical or horizontal
        x = if (horizontal == Gravity.CENTER_HORIZONTAL) 0 else dp(32f).toInt()
        y = dp(28f).toInt()
        title = "TrueFrameRate badge"
    }

    private fun build(content: BadgeContent, prefs: PrefsStore): View {
        val scale = prefs.osdSize.scale
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(content.title, 17f * scale, "#F2F2F2", medium = true))
            when (content.glyph) {
                BadgeGlyph.NONE -> Unit
                BadgeGlyph.OK -> addView(glyph("\u2713", "#9CCB7A", scale))
                BadgeGlyph.PROBLEM -> addView(glyph("\u2715", "#F09595", scale))
            }
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(7f * scale)
                setColor(Color.argb(prefs.osdOpacity.percent * 255 / 100, 20, 20, 20))
            }
            val h = dp(13f * scale).toInt()
            val v = dp(8f * scale).toInt()
            setPadding(h, v, h, v)
            addView(row)
            content.detail?.let { addView(text(it, 12f * scale, "#C9C9C9", medium = false)) }
        }
    }

    private fun text(value: String, size: Float, color: String, medium: Boolean) = TextView(context).apply {
        text = value
        includeFontPadding = false
        // Equal-width digits, so the badge doesn't change size between rates.
        fontFeatureSettings = "tnum"
        setTextColor(Color.parseColor(color))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

    private fun glyph(symbol: String, color: String, scale: Float) =
        text(symbol, 16f * scale, color, medium = true).apply { setPadding(dp(8f * scale).toInt(), 0, 0, 0) }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)
}

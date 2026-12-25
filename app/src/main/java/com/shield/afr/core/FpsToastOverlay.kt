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

/**
 * Cartel flotante minimalista (OSD) en la parte inferior de la pantalla
 * para mostrar los FPS detectados al iniciar un vídeo.
 * No roba foco ni bloquea toques/D-pad, e independiente del overlay de preferredDisplayModeId.
 */
class FpsToastOverlay(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var activeView: View? = null
    private var dismissRunnable: Runnable? = null

    fun show(
        fpsText: String,
        detailText: String,
        durationMs: Long = 5_000L
    ) {
        if (!Settings.canDrawOverlays(context)) return

        mainHandler.post {
            dismissImmediate()
            try {
                val container = buildToastView(fpsText, detailText).apply {
                    alpha = 0f
                    translationY = dp(10f)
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
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    y = dp(44f).toInt()
                    title = "ShieldAFR_FpsOsd"
                }

                windowManager.addView(container, params)
                activeView = container

                container.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220L)
                    .start()

                val runnable = Runnable { fadeOutAndRemove(container) }
                dismissRunnable = runnable
                mainHandler.postDelayed(runnable, durationMs)
            } catch (e: Exception) {
                LogStore.warn("No se pudo mostrar cartel FPS: ${e.message}")
                activeView = null
            }
        }
    }

    fun dismiss() {
        mainHandler.post { dismissImmediate() }
    }

    private fun fadeOutAndRemove(view: View) {
        if (activeView !== view) return
        view.animate()
            .alpha(0f)
            .translationY(dp(6f))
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
            // Ya retirada
        }
    }

    private fun buildToastView(fpsText: String, detailText: String): View {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999f)
            setColor(Color.parseColor("#E61C1B19"))
            setStroke(dp(1f).toInt().coerceAtLeast(1), Color.parseColor("#3D3B35"))
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#D97757"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(8f).toInt(), dp(8f).toInt()).apply {
                marginEnd = dp(10f).toInt()
            }
        }

        val txtFps = TextView(context).apply {
            text = fpsText
            setTextColor(Color.parseColor("#F4F1EA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        val sep = TextView(context).apply {
            text = "  ·  "
            setTextColor(Color.parseColor("#6E6A61"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }

        val txtDetail = TextView(context).apply {
            text = detailText
            setTextColor(Color.parseColor("#B5AFA4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.MONOSPACE
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            elevation = dp(10f)
            setPadding(
                dp(18f).toInt(),
                dp(10f).toInt(),
                dp(20f).toInt(),
                dp(10f).toInt()
            )
            addView(dot)
            addView(txtFps)
            addView(sep)
            addView(txtDetail)
        }
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)
}

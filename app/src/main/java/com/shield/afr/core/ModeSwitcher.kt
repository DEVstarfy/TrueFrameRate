package com.shield.afr.core

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.shield.afr.data.LogStore

/**
 * Conmutador HDMI basado en una ventana overlay invisible 1x1 con preferredDisplayModeId.
 * Se ejecuta siempre en el hilo principal.
 */
class ModeSwitcher(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    @Volatile
    private var overlayView: View? = null

    @Volatile
    var appliedModeId: Int? = null
        private set

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun applyMode(modeId: Int, reason: String = ""): Boolean {
        if (!canDrawOverlays()) {
            LogStore.warn("Sin permiso SYSTEM_ALERT_WINDOW para cambiar al modo #$modeId")
            return false
        }
        mainHandler.post {
            try {
                val existing = overlayView
                if (existing != null && appliedModeId == modeId) {
                    return@post
                }
                val params = buildLayoutParams(modeId)
                if (existing != null) {
                    windowManager.updateViewLayout(existing, params)
                } else {
                    val view = View(context).apply {
                        alpha = 0f
                        isClickable = false
                        isFocusable = false
                    }
                    windowManager.addView(view, params)
                    overlayView = view
                }
                appliedModeId = modeId
                val suffix = if (reason.isNotBlank()) " ($reason)" else ""
                LogStore.ok("Overlay HDMI aplicado → modo #$modeId$suffix")
            } catch (e: Exception) {
                LogStore.err("Error al aplicar overlay modo #$modeId: ${e.message}")
                overlayView = null
                appliedModeId = null
            }
        }
        return true
    }

    fun restoreBase(reason: String = "") {
        mainHandler.post {
            val view = overlayView ?: run {
                appliedModeId = null
                return@post
            }
            try {
                windowManager.removeViewImmediate(view)
                val suffix = if (reason.isNotBlank()) " ($reason)" else ""
                LogStore.info("Overlay retirado → modo base restaurado$suffix")
            } catch (e: Exception) {
                LogStore.warn("Error retirando overlay: ${e.message}")
            } finally {
                overlayView = null
                appliedModeId = null
            }
        }
    }

    private fun buildLayoutParams(modeId: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            alpha = 0f
            preferredDisplayModeId = modeId
            title = "ShieldAFR_ModeOverlay"
        }
    }
}

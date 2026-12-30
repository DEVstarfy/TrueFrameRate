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
 * Switches the HDMI mode with an invisible 1x1 overlay window and preferredDisplayModeId.
 * Always runs on the main thread.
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
            LogStore.warn("No overlay permission, so the mode can't change")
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
                LogStore.ok("Requested mode #$modeId$suffix")
            } catch (e: Exception) {
                LogStore.err("Couldn't request mode #$modeId: ${e.message}")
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
                LogStore.info("Back to the TV's normal mode$suffix")
            } catch (e: Exception) {
                LogStore.warn("Couldn't remove the mode request: ${e.message}")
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
            title = "TrueFrameRate mode"
        }
    }
}

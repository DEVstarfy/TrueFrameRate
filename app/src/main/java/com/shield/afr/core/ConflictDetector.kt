package com.shield.afr.core

import android.content.Context
import android.provider.Settings

object ConflictDetector {
    const val REFRESH_RATE_APP_PACKAGE = "mobi.bytearray.refreshrate"

    fun isLegacyRefreshRateActive(context: Context): Boolean {
        return try {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            enabled.contains(REFRESH_RATE_APP_PACKAGE, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }
}

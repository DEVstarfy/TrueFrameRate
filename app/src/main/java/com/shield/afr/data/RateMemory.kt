package com.shield.afr.data

import android.content.Context
import java.security.MessageDigest

/**
 * Remembers which frame-rate family a video had, so the next play can switch at once.
 * Titles are stored only as hashes, on this device.
 */
class RateMemory(context: Context) {
    private val prefs = context.getSharedPreferences("trueframerate_known_rates", Context.MODE_PRIVATE)

    val size: Int get() = prefs.all.size

    fun recall(key: String): FpsFamily? {
        val name = prefs.getString(hash(key), null)?.substringBefore('|')
        return FpsFamily.entries.firstOrNull { it.name == name }
    }

    fun remember(key: String, family: FpsFamily) {
        val edit = prefs.edit().putString(hash(key), "${family.name}|${System.currentTimeMillis()}")
        val all = prefs.all
        if (all.size > MAX) {
            all.entries
                .sortedBy { (it.value as? String)?.substringAfter('|')?.toLongOrNull() ?: 0L }
                .take(all.size - MAX + 50)
                .forEach { edit.remove(it.key) }
        }
        edit.apply()
    }

    fun clear() = prefs.edit().clear().apply()

    private fun hash(key: String): String =
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private companion object {
        const val MAX = 600
    }
}

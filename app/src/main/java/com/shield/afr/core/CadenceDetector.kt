package com.shield.afr.core

import com.shield.afr.data.FpsFamily
import kotlin.math.roundToInt

/**
 * TrueFrameRate: identifies a video's frame-rate family from the *pattern* of screen refreshes per
 * frame instead of an average. On a 60 Hz output each family leaves its own fingerprint:
 *
 *   60 fps -> 1 1 1 1        30 fps -> 2 2 2 2        24 fps -> 2 3 2 3
 *   50 fps -> 1 1 1 1 2      25 fps -> 2 3 2 3 2 (a "2 2" pair about every 5 frames)
 *
 * An average over the first half second confuses 24 with 25; the pattern does not.
 */
object CadenceDetector {
    const val RUN = 12
    private const val AVERAGE_FRAMES = 60
    private const val MAX_GAP_NS = 200_000_000L

    data class Reading(val family: FpsFamily, val fps: Double, val pattern: Boolean, val newestNs: Long)

    fun isPulldownOutput(hz: Double): Boolean = hz in 58.0..62.0

    /** [times] are ascending present times (ns) on an output refreshing at [hz]. */
    fun read(times: List<Long>, hz: Double, allowAverage: Boolean = true): Reading? {
        if (hz <= 0.0 || times.size < RUN + 1) return null
        if (isPulldownOutput(hz)) {
            val k = steps(times.takeLast(RUN + 1), hz)
            val family = k?.let(::pattern)
            if (family != null) return Reading(family, nominal(family), true, times.last())
        }
        if (!allowAverage || times.size < AVERAGE_FRAMES + 1) return null
        val k = steps(times.takeLast(AVERAGE_FRAMES + 1), hz) ?: return null
        val fps = hz / k.average()
        val family = FpsDetector.classifyFamily(fps) ?: return null
        return Reading(family, fps, false, times.last())
    }

    private fun steps(times: List<Long>, hz: Double): List<Int>? {
        val out = ArrayList<Int>(times.size)
        for (i in 1 until times.size) {
            val dt = times[i] - times[i - 1]
            if (dt <= 0L || dt > MAX_GAP_NS) return null
            out.add((dt * hz / 1e9).roundToInt().coerceAtLeast(1))
        }
        return out
    }

    internal fun pattern(k: List<Int>): FpsFamily? {
        if (k.size < RUN) return null
        if (k.all { it == 1 }) return FpsFamily.F60
        if (k.all { it == 2 }) return FpsFamily.F30
        if (k.all { it == 1 || it == 2 }) {
            val twos = k.indices.filter { k[it] == 2 }
            val even = twos.zipWithNext { a, b -> b - a }.all { it == 5 || it == 6 }
            return if (twos.size >= 2 && even) FpsFamily.F50 else null
        }
        if (k.all { it == 2 || it == 3 }) {
            val pairs = k.zipWithNext()
            if (pairs.any { it.first == 3 && it.second == 3 }) return null
            val twoTwo = pairs.count { it.first == 2 && it.second == 2 }
            return when {
                twoTwo == 0 -> FpsFamily.F24
                twoTwo >= 2 -> FpsFamily.F25
                else -> null
            }
        }
        return null
    }

    fun nominal(family: FpsFamily): Double = when (family) {
        FpsFamily.F24 -> 23.976
        FpsFamily.F25 -> 25.0
        FpsFamily.F30 -> 29.97
        FpsFamily.F50 -> 50.0
        FpsFamily.F60 -> 59.94
    }
}

package com.shield.afr

import com.shield.afr.core.CadenceDetector
import com.shield.afr.data.FpsFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CadenceDetectorTest {
    private fun times(fps: Double, hz: Double, frames: Int): List<Long> {
        val out = ArrayList<Long>()
        var vsync = 0L
        var last = -1L
        while (out.size < frames) {
            val frame = (vsync / hz * fps).toLong()
            if (frame != last) out.add((vsync * 1e9 / hz).toLong() + 1_000_000_000L)
            last = frame
            vsync++
        }
        return out
    }

    @Test
    fun namesEveryFamilyFromThirteenFrames() {
        val expected = mapOf(
            23.976 to FpsFamily.F24, 24.0 to FpsFamily.F24, 25.0 to FpsFamily.F25,
            29.97 to FpsFamily.F30, 30.0 to FpsFamily.F30, 50.0 to FpsFamily.F50, 59.94 to FpsFamily.F60
        )
        for ((fps, family) in expected) {
            assertEquals("$fps", family, CadenceDetector.read(times(fps, 59.94, 14).takeLast(13), 59.94)?.family)
        }
    }

    @Test
    fun staysSilentWithoutEnoughOrCleanFrames() {
        assertNull(CadenceDetector.read(times(23.976, 59.94, 12), 59.94))
        val seek = times(23.976, 59.94, 13).mapIndexed { i, t -> if (i > 6) t + 400_000_000L else t }
        assertNull(CadenceDetector.read(seek, 59.94))
    }

    @Test
    fun seesA24FpsMovieOnA30HzOutput() {
        assertEquals(FpsFamily.F24, CadenceDetector.read(times(23.976, 29.97, 80), 29.97)?.family)
    }
}

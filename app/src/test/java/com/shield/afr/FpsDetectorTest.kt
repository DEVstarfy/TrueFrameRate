package com.shield.afr

import com.shield.afr.core.FpsDetector
import com.shield.afr.data.Fine24pEstimate
import com.shield.afr.data.FpsFamily
import com.shield.afr.data.FpsMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FpsDetectorTest {

    @Test
    fun detects23976From3to2PulldownLatency() {
        val vsync = 16_683_333L // 59.94 Hz
        val sb = StringBuilder()
        sb.append(vsync).append('\n')
        // Simula 60 fotogramas reales con cadencia 3:2 (alterna 2 y 3 vsyncs) + ruido 0 / MAX_VALUE
        var t = 1_976_816_365_536_518L
        sb.append("0\t0\t0\n")
        for (i in 0 until 60) {
            val k = if (i % 2 == 0) 2L else 3L
            t += k * vsync
            sb.append("${t - 30_000_000L}\t$t\t${t - 10_000_000L}\n")
        }
        sb.append("0\t${Long.MAX_VALUE}\t0\n")

        val sample = FpsDetector.parseLatencyOutput(sb.toString(), "SurfaceView - com.disney.disneyplus#0")
        assertNotNull(sample)
        assertEquals(FpsMethod.LATENCY, sample!!.method)
        assertEquals(23.976, sample.fps, 0.1)
        assertEquals(FpsFamily.F24, FpsDetector.classifyFamily(sample.fps))
    }

    @Test
    fun rejectsLatencyWindowWithSeekJump() {
        val vsync = 16_683_333L
        val sb = StringBuilder().append(vsync).append('\n')
        var t = 1_000_000_000_000L
        for (i in 0 until 30) {
            t += if (i == 15) 350_000_000L else 2L * vsync
            sb.append("0\t$t\t0\n")
        }
        assertNull(FpsDetector.parseLatencyOutput(sb.toString(), "layer"))
    }

    @Test
    fun parsesTimeStatsFallback() {
        val dump = """
layerName = SurfaceView - com.disney.disneyplus/com.bamtechmedia.dominguez.player.ui.playback.PlaybackActivity#0
packageName = 
totalFrames = 9521
droppedFrames = 0
averageFPS = 24.096
        """.trimIndent()
        val layer = "SurfaceView - com.disney.disneyplus/com.bamtechmedia.dominguez.player.ui.playback.PlaybackActivity#0"
        val sample = FpsDetector.parseTimeStatsOutput(dump, layer)
        assertNotNull(sample)
        assertEquals(FpsMethod.TIMESTATS, sample!!.method)
        assertEquals(24.096, sample.fps, 0.001)
        assertEquals(9521, sample.frameCount)
        assertEquals(FpsFamily.F24, FpsDetector.classifyFamily(sample.fps))
    }

    @Test
    fun classifiesFamiliesStrictly() {
        assertEquals(FpsFamily.F24, FpsDetector.classifyFamily(23.0))
        assertEquals(FpsFamily.F24, FpsDetector.classifyFamily(24.45))
        assertEquals(FpsFamily.F25, FpsDetector.classifyFamily(24.46))
        assertEquals(FpsFamily.F25, FpsDetector.classifyFamily(25.6))
        assertNull(FpsDetector.classifyFamily(27.0))
        assertEquals(FpsFamily.F30, FpsDetector.classifyFamily(29.97))
        assertEquals(FpsFamily.F30, FpsDetector.classifyFamily(30.8))
        assertEquals(FpsFamily.F50, FpsDetector.classifyFamily(50.0))
        assertEquals(FpsFamily.F60, FpsDetector.classifyFamily(59.94))
        assertEquals(FpsFamily.F60, FpsDetector.classifyFamily(62.0))
        assertNull(FpsDetector.classifyFamily(15.0))
    }

    @Test
    fun checksVideoFpsMatchesTvHz() {
        assertEquals(com.shield.afr.core.OsdMatch.MATCH, FpsDetector.isFpsMatchingTv(23.895, 23.976025))
        assertEquals(com.shield.afr.core.OsdMatch.MATCH, FpsDetector.isFpsMatchingTv(24.058, 24.0))
        assertEquals(com.shield.afr.core.OsdMatch.MISMATCH, FpsDetector.isFpsMatchingTv(23.895, 59.94006))
        assertEquals(com.shield.afr.core.OsdMatch.MATCH, FpsDetector.isFpsMatchingTv(25.0, 50.0))
        assertEquals(com.shield.afr.core.OsdMatch.MISMATCH, FpsDetector.isFpsMatchingTv(25.0, 23.976025))
        assertEquals(com.shield.afr.core.OsdMatch.MATCH, FpsDetector.isFpsMatchingTv(29.97, 29.97003))
        assertEquals(com.shield.afr.core.OsdMatch.MISMATCH, FpsDetector.isFpsMatchingTv(29.97, 59.94006))
        assertEquals(com.shield.afr.core.OsdMatch.MATCH, FpsDetector.isFpsMatchingTv(59.94, 59.94006))
        assertEquals(com.shield.afr.core.OsdMatch.NEUTRAL, FpsDetector.isFpsMatchingTv(23.976, null))
    }

    @Test
    fun fine24pDetectsPure23976Pulldown() {
        val vsync = 16_683_333L // 59.94 Hz
        val sb = StringBuilder().append(vsync).append('\n')
        var t = 1_000_000_000_000L
        sb.append("0\t$t\t0\n")
        // 420 intervals of pure 2-3-2-3 cadence (zero 2-2 doublets)
        for (i in 0 until 420) {
            val k = if (i % 2 == 0) 2L else 3L
            t += k * vsync
            sb.append("0\t$t\t0\n")
        }
        val analysis = FpsDetector.analyzeFine24p(sb.toString())
        assertNotNull(analysis)
        assertEquals(Fine24pEstimate.PROBABLY_23976, analysis!!.estimate)
        assertEquals(0, analysis.doublets22Count)
        assertEquals(420, analysis.frameCount)
    }

    @Test
    fun fine24pDetects24000FromPeriodic22Doublet() {
        val vsync = 16_683_333L // 59.94 Hz
        val sb = StringBuilder().append(vsync).append('\n')
        var t = 1_000_000_000_000L
        sb.append("0\t$t\t0\n")
        // 420 intervals with a single real 2-2 doublet around frame 400 (signature of 24.000 on 59.94 Hz):
        // ... 2, 3, 2, 2, 3, 2, 3 ... (phase flips cleanly after the doublet)
        var nextK = 2L
        for (i in 0 until 420) {
            val k = if (i == 399) {
                nextK = 3L
                2L
            } else {
                val cur = nextK
                nextK = if (cur == 2L) 3L else 2L
                cur
            }
            t += k * vsync
            sb.append("0\t$t\t0\n")
        }
        val analysis = FpsDetector.analyzeFine24p(sb.toString())
        assertNotNull(analysis)
        assertEquals(Fine24pEstimate.PROBABLY_24000, analysis!!.estimate)
        assertEquals(1, analysis.doublets22Count)
        assertEquals(0, analysis.doublets33Count)
    }

    @Test
    fun fine24pReportsInsufficientFramesOnShortBuffer() {
        val vsync = 16_683_333L // 59.94 Hz
        val sb = StringBuilder().append(vsync).append('\n')
        var t = 1_000_000_000_000L
        sb.append("0\t$t\t0\n")
        for (i in 0 until 100) {
            t += (if (i % 2 == 0) 2L else 3L) * vsync
            sb.append("0\t$t\t0\n")
        }
        val analysis = FpsDetector.analyzeFine24p(sb.toString())
        assertNotNull(analysis)
        assertEquals(Fine24pEstimate.INSUFFICIENT_FRAMES, analysis!!.estimate)
    }

    @Test
    fun fine24pIgnoresNon60HzDisplay() {
        val vsync24 = 41_708_333L // 23.976 Hz
        val sb = StringBuilder().append(vsync24).append('\n')
        var t = 1_000_000_000_000L
        for (i in 0 until 60) {
            t += vsync24
            sb.append("0\t$t\t0\n")
        }
        assertNull(FpsDetector.analyzeFine24p(sb.toString()))
    }
}

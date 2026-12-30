package com.shield.afr

import com.shield.afr.core.FpsDetector
import com.shield.afr.data.FpsFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FpsDetectorTest {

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

    // Captured on a real Shield (mdarcy) by the ShieldAFR project.
    private val realDump = """
layerName = SurfaceView - com.disney.disneyplus/com.bamtechmedia.dominguez.player.ui.playback.PlaybackActivity#0
packageName = 
totalFrames = 9521
droppedFrames = 0
averageFPS = 24.096
    """.trimIndent()

    @Test
    fun readsRealCountersIncludingDroppedFrames() {
        val stats = FpsDetector.parseAllLayerTimeStats(realDump).values.single()
        assertEquals(9521, stats.totalFrames)
        assertEquals(0, stats.droppedFrames)
        assertEquals(FpsFamily.F24, FpsDetector.classifyFamily(stats.averageFps))
    }

    @Test
    fun missingDroppedFramesIsReportedAsUnknown() {
        val stats = FpsDetector.parseAllLayerTimeStats(realDump.replace("droppedFrames = 0\n", "")).values.single()
        assertEquals(-1, stats.droppedFrames)
    }

    @Test
    fun ignoresUnusableLatencyRows() {
        val out = "16683333\n0\t0\t0\n1\t500\t1\n1\t${Long.MAX_VALUE}\t1\n1\t900\t1\n"
        assertEquals(listOf(500L, 900L), FpsDetector.parseLatencyBuffer(out)!!.timestamps)
        assertNull(FpsDetector.parseLatencyBuffer("16683333\n"))
    }

    @Test
    fun matchesOnlyTheAppsOwnLayers() {
        assertTrue(FpsDetector.isVideoLayer("SurfaceView - com.app/x#0", "com.app"))
        assertFalse(FpsDetector.isVideoLayer("SurfaceView - com.app.other/x#0", "com.app"))
        assertFalse(FpsDetector.isVideoLayer("com.app/x#0", "com.app"))
    }

    @Test
    fun layerNamesCannotRunCommands() {
        assertEquals("'SurfaceView - a#\$(reboot)`id`'", FpsDetector.shellQuote("SurfaceView - a#\$(reboot)`id`"))
        assertEquals("'a'\\''b'", FpsDetector.shellQuote("a'b"))
    }
}

package com.shield.afr

import com.shield.afr.core.DisplayModeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayModeParserTest {

    // Salida real de dumpsys display capturada en NVIDIA Shield TV (mdarcy, Android 11)
    private val mdarcySample = """
  DisplayDeviceInfo{"Pantalla integrada": uniqueId="local:0", 3840 x 2160, modeId 120, defaultModeId 120, supportedModes [{id=18, width=1280, height=720, fps=60.000004}, {id=102, width=3840, height=2160, fps=29.97003}, {id=103, width=3840, height=2160, fps=23.976025}]}
    mActiveModeId=120
      DisplayModeRecord{mMode={id=18, width=1280, height=720, fps=60.000004}}
      DisplayModeRecord{mMode={id=102, width=3840, height=2160, fps=29.97003}}
      DisplayModeRecord{mMode={id=103, width=3840, height=2160, fps=23.976025}}
      DisplayModeRecord{mMode={id=104, width=1920, height=1080, fps=29.97003}}
      DisplayModeRecord{mMode={id=105, width=1920, height=1080, fps=23.976025}}
      DisplayModeRecord{mMode={id=108, width=3840, height=2160, fps=50.0}}
      DisplayModeRecord{mMode={id=109, width=3840, height=2160, fps=60.000004}}
      DisplayModeRecord{mMode={id=110, width=3840, height=2160, fps=25.0}}
      DisplayModeRecord{mMode={id=111, width=3840, height=2160, fps=24.000002}}
      DisplayModeRecord{mMode={id=119, width=3840, height=2160, fps=30.000002}}
      DisplayModeRecord{mMode={id=120, width=3840, height=2160, fps=59.94006}}
    """.trimIndent()

    @Test
    fun parsesMdarcyModesKeeping4KResolution() {
        val snap = DisplayModeParser.parse(mdarcySample)
        assertEquals(120, snap.activeModeId)
        assertEquals(120, snap.defaultModeId)
        assertNotNull(snap.activeMode)
        assertEquals(3840, snap.activeMode!!.width)
        assertEquals(2160, snap.activeMode!!.height)

        assertEquals(103, snap.findMode(23.976)?.id)
        assertEquals(111, snap.findMode(24.0)?.id)
        assertEquals(110, snap.findMode(25.0)?.id)
        assertEquals(102, snap.findMode(29.97)?.id)
        assertEquals(119, snap.findMode(30.0)?.id)
        assertEquals(108, snap.findMode(50.0)?.id)
        assertEquals(120, snap.findMode(59.94)?.id)
        assertEquals(109, snap.findMode(60.0)?.id)
        assertNull(snap.findMode(48.0))
        assertFalse(snap.isSingleModeDisplay)
        // 8 modes grouped into 5 nominal refresh-rate families (24, 25, 30, 50, 60)
        assertEquals(5, snap.supportedRefreshRateCount)
    }

    @Test
    fun detectsSingleModeSmartTvDisplay() {
        // Typical integrated Smart TV (e.g. MiTV-MOOQ0 / TCL P635) exposing only 1 mode @ 60 Hz
        val miTvSample = """
  DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", 1920 x 1080, modeId 1, defaultModeId 1, supportedModes [{id=1, width=1920, height=1080, fps=60.000004}]}
    mActiveModeId=1
      DisplayModeRecord{mMode={id=1, width=1920, height=1080, fps=60.000004}}
        """.trimIndent()
        val snap = DisplayModeParser.parse(miTvSample)
        assertTrue(snap.isSingleModeDisplay)
        assertEquals(1, snap.supportedRefreshRateCount)
        assertEquals("1080p", snap.activeMode?.formatResolutionShort())
    }

    @Test
    fun treatsMultipleResolutionsWithSingleRefreshRateAsSingleModeForAfr() {
        val sample = """
    mActiveModeId=1
      DisplayModeRecord{mMode={id=1, width=1920, height=1080, fps=60.0}}
      DisplayModeRecord{mMode={id=2, width=1280, height=720, fps=60.0}}
      DisplayModeRecord{mMode={id=3, width=1920, height=1080, fps=59.94}}
        """.trimIndent()
        val snap = DisplayModeParser.parse(sample)
        assertTrue(snap.isSingleModeDisplay)
        assertEquals(1, snap.supportedRefreshRateCount)
    }
}

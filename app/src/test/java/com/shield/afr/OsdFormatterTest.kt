package com.shield.afr

import com.shield.afr.core.OsdFormatter
import com.shield.afr.data.DisplayModeInfo
import com.shield.afr.data.OsdPosition
import com.shield.afr.data.OsdStyle
import com.shield.afr.data.OsdTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OsdFormatterTest {

    private val mode4k5994 = DisplayModeInfo(120, 3840, 2160, 59.94006)
    private val mode4k23976 = DisplayModeInfo(103, 3840, 2160, 23.976025)
    private val mode1080p50 = DisplayModeInfo(117, 1920, 1080, 50.0)

    @Test
    fun formatsResolutionShortTags() {
        assertEquals("4K", mode4k5994.formatResolutionShort())
        assertEquals("1080p", mode1080p50.formatResolutionShort())
        assertEquals("720p", DisplayModeInfo(18, 1280, 720, 60.0).formatResolutionShort())
    }

    @Test
    fun formatsCompactAndDetailedWithTvResolutionOnly() {
        val compact = OsdFormatter.format(
            style = OsdStyle.COMPACT,
            timeout = OsdTimeout.SEC_5,
            videoFps = 23.976,
            videoLabelPrefix = "Video",
            tvMode = mode4k5994,
            targetHz = 23.976,
            methodLabel = "latency"
        )
        assertEquals("23.976 fps", compact.titleText)
        assertEquals("4K 59.940→23.976 Hz", compact.detailText)
        assertEquals(5_000L, compact.timeoutMs)

        val detailed = OsdFormatter.format(
            style = OsdStyle.DETAILED,
            timeout = OsdTimeout.ALWAYS,
            videoFps = 23.976,
            videoLabelPrefix = "Video",
            tvMode = mode4k23976,
            methodLabel = "latency"
        )
        assertEquals("Video 23.976 fps", detailed.titleText)
        assertEquals("TV 4K · 23.976 Hz · latency", detailed.detailText)
        assertEquals(0L, detailed.timeoutMs)
        // Ensure no misleading video resolution (like 3840x2160 or 1080p stream) appears in title
        assertFalse(detailed.titleText.contains("4K"))
        assertFalse(detailed.titleText.contains("1080"))
    }

    @Test
    fun cyclesOsdEnumsCleanly() {
        assertEquals(OsdTimeout.SEC_5, OsdTimeout.ALWAYS.next())
        assertEquals(OsdTimeout.SEC_10, OsdTimeout.SEC_5.next())
        assertEquals(OsdTimeout.SEC_15, OsdTimeout.SEC_10.next())
        assertEquals(OsdTimeout.ALWAYS, OsdTimeout.SEC_15.next())
        assertEquals(10_000L, OsdTimeout.SEC_10.durationMs)
        assertEquals(15_000L, OsdTimeout.SEC_15.durationMs)

        assertEquals(OsdPosition.TOP, OsdPosition.BOTTOM.next())
        assertEquals(OsdPosition.BOTTOM, OsdPosition.TOP.next())
        assertEquals(OsdStyle.COMPACT, OsdStyle.DETAILED.next())
        assertEquals(OsdStyle.DETAILED, OsdStyle.COMPACT.next())
    }

    @Test
    fun detectsWhenTimedOsdShouldReshow() {
        // Same FPS, same HDMI mode -> no reshow
        assertFalse(OsdFormatter.shouldReshowOsd(23.976, 23.980, 103, 103))
        // HDMI mode changed -> reshow
        assertTrue(OsdFormatter.shouldReshowOsd(23.976, 23.976, 120, 103))
        // FPS changed noticeably -> reshow
        assertTrue(OsdFormatter.shouldReshowOsd(23.976, 25.0, 120, 120))
        // First FPS reading -> reshow
        assertTrue(OsdFormatter.shouldReshowOsd(null, 23.976, 120, 120))
    }
}

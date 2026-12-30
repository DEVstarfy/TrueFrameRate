package com.shield.afr

import com.shield.afr.core.BadgeContent
import com.shield.afr.core.BadgeEvent
import com.shield.afr.core.BadgeFormatter
import com.shield.afr.core.BadgeGlyph
import com.shield.afr.data.OsdStyle
import com.shield.afr.data.OsdWhen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BadgeFormatterTest {
    private fun f(e: BadgeEvent, s: OsdStyle = OsdStyle.EXACT, w: OsdWhen = OsdWhen.EVERY_VIDEO) =
        BadgeFormatter.format(e, s, w, "4K") { "Video is $it fps" }

    // The Shield reports 23.976025 and 59.94006, not round numbers.
    private val matched = BadgeEvent.Matched(23.976025, changed = true)
    private val switching = BadgeEvent.Switching(59.94006, 23.976025)
    private val problem = BadgeEvent.Problem(59.94006, 23.976)

    @Test
    fun matchesTheAgreedDesign() {
        assertEquals(BadgeContent("23.976 Hz", BadgeGlyph.OK), f(matched))
        assertEquals(BadgeContent("59.940 \u2192 23.976", BadgeGlyph.NONE), f(switching))
        assertEquals(BadgeContent("59.940 Hz", BadgeGlyph.PROBLEM, "Video is 24 fps"), f(problem))
    }

    @Test
    fun otherLooks() {
        assertEquals("24 Hz", f(matched, OsdStyle.ROUNDED)?.title)
        assertEquals("60 \u2192 24", f(switching, OsdStyle.ROUNDED)?.title)
        assertEquals("4K", f(matched, OsdStyle.DETAILED)?.detail)
    }

    @Test
    fun respectsWhenToShow() {
        assertNull(f(BadgeEvent.Matched(59.94, changed = false), w = OsdWhen.CHANGES))
        assertNotNull(f(matched, w = OsdWhen.CHANGES))
        assertNull(f(matched, w = OsdWhen.PROBLEMS))
        assertNull(f(switching, w = OsdWhen.PROBLEMS))
        assertNotNull(f(problem, w = OsdWhen.PROBLEMS))
    }
}

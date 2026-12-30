package com.shield.afr.core

import com.shield.afr.data.OsdStyle
import com.shield.afr.data.OsdWhen
import com.shield.afr.data.formatFps
import kotlin.math.roundToInt

enum class BadgeGlyph { NONE, OK, PROBLEM }

data class BadgeContent(val title: String, val glyph: BadgeGlyph, val detail: String? = null)

/** Turns engine events into badge text. Pure Kotlin, so it can be tested. */
object BadgeFormatter {
    fun format(event: BadgeEvent, style: OsdStyle, whenToShow: OsdWhen, resolution: String?, videoIs: (String) -> String): BadgeContent? {
        fun hz(value: Double) = if (style == OsdStyle.ROUNDED) value.roundToInt().toString() else formatFps(value)
        return when (event) {
            is BadgeEvent.Switching ->
                if (whenToShow == OsdWhen.PROBLEMS) null
                else BadgeContent("${hz(event.fromHz)} \u2192 ${hz(event.toHz)}", BadgeGlyph.NONE)
            is BadgeEvent.Matched ->
                if (whenToShow == OsdWhen.PROBLEMS || whenToShow == OsdWhen.CHANGES && !event.changed) null
                else BadgeContent("${hz(event.hz)} Hz", BadgeGlyph.OK, resolution.takeIf { style == OsdStyle.DETAILED })
            is BadgeEvent.Problem ->
                BadgeContent("${hz(event.hz)} Hz", BadgeGlyph.PROBLEM, videoIs(event.videoFps.roundToInt().toString()))
        }
    }
}

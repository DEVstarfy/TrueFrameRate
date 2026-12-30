package com.shield.afr.ui

import android.content.Context
import com.shield.afr.R
import com.shield.afr.data.EpisodePolicy
import com.shield.afr.data.OsdPosition
import com.shield.afr.data.OsdSize
import com.shield.afr.data.OsdStyle
import com.shield.afr.data.OsdTimeout
import com.shield.afr.data.OsdWhen
import com.shield.afr.data.SpeedPreset

internal object SettingLabels {
    fun seconds(c: Context, value: Int): String =
        if (value == 0) c.getString(R.string.value_none) else c.getString(R.string.value_seconds_fmt, value)

    fun onOff(c: Context, on: Boolean): String = c.getString(if (on) R.string.value_on else R.string.value_off)

    fun timeout(c: Context, v: OsdTimeout): String =
        if (v == OsdTimeout.ALWAYS) c.getString(R.string.osd_timeout_always) else seconds(c, (v.durationMs / 1000).toInt())

    fun position(c: Context, v: OsdPosition): String = c.getString(
        when (v) {
            OsdPosition.TOP_LEFT -> R.string.pos_top_left
            OsdPosition.TOP_CENTER -> R.string.pos_top_center
            OsdPosition.TOP_RIGHT -> R.string.pos_top_right
            OsdPosition.BOTTOM_LEFT -> R.string.pos_bottom_left
            OsdPosition.BOTTOM_CENTER -> R.string.pos_bottom_center
            OsdPosition.BOTTOM_RIGHT -> R.string.pos_bottom_right
        }
    )

    fun style(c: Context, v: OsdStyle): String = c.getString(
        when (v) {
            OsdStyle.EXACT -> R.string.style_exact
            OsdStyle.ROUNDED -> R.string.style_rounded
            OsdStyle.DETAILED -> R.string.style_detailed
        }
    )

    fun size(c: Context, v: OsdSize): String = c.getString(
        when (v) {
            OsdSize.SMALL -> R.string.size_small
            OsdSize.MEDIUM -> R.string.size_medium
            OsdSize.LARGE -> R.string.size_large
        }
    )

    fun whenShown(c: Context, v: OsdWhen): String = c.getString(
        when (v) {
            OsdWhen.EVERY_VIDEO -> R.string.when_every
            OsdWhen.CHANGES -> R.string.when_changes
            OsdWhen.PROBLEMS -> R.string.when_problems
        }
    )

    fun speed(c: Context, v: SpeedPreset): String = c.getString(
        when (v) {
            SpeedPreset.FAST -> R.string.speed_fast
            SpeedPreset.BALANCED -> R.string.speed_balanced
            SpeedPreset.LIGHT -> R.string.speed_light
        }
    )

    fun episodes(c: Context, v: EpisodePolicy): String = c.getString(
        when (v) {
            EpisodePolicy.SMART -> R.string.episodes_smart
            EpisodePolicy.ALWAYS_MEASURE -> R.string.episodes_always
        }
    )
}

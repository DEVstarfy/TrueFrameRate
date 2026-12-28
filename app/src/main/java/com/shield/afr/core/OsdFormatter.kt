package com.shield.afr.core

import com.shield.afr.data.DisplayModeInfo
import com.shield.afr.data.OsdStyle
import com.shield.afr.data.OsdTimeout
import com.shield.afr.data.formatFps
import kotlin.math.abs

data class OsdContent(
    val titleText: String,
    val detailText: String,
    val timeoutMs: Long
)

/**
 * Pure-Kotlin formatter and auto-hide helper for the floating OSD banner.
 * Always displays real TV output resolution from dumpsys display (e.g. 4K / 1080p).
 * Video stream resolution is intentionally omitted until verified on DRM layers.
 */
object OsdFormatter {

    fun format(
        style: OsdStyle,
        timeout: OsdTimeout,
        videoFps: Double?,
        videoLabelPrefix: String,
        appLabel: String? = null,
        tvMode: DisplayModeInfo?,
        targetHz: Double? = null,
        methodLabel: String? = null,
        tag: String? = null,
        tvPrefix: String = "TV",
        noSwitchLabel: String? = null,
        noModeLabel: String? = null,
        fixedLabel: String? = null
    ): OsdContent {
        val resTag = tvMode?.formatResolutionShort()
        val tvHz = tvMode?.let { formatFps(it.fps) } ?: "—"
        val targetStr = targetHz?.let { formatFps(it) }

        val title = when {
            videoFps == null && !appLabel.isNullOrBlank() -> appLabel
            videoFps == null -> "—"
            style == OsdStyle.COMPACT -> "${formatFps(videoFps)} fps"
            else -> "$videoLabelPrefix ${formatFps(videoFps)} fps"
        }

        val detail = when (style) {
            OsdStyle.COMPACT -> buildCompactDetail(resTag, tvHz, targetStr, tag, fixedLabel, noSwitchLabel, noModeLabel)
            OsdStyle.DETAILED -> buildDetailedDetail(
                tvPrefix, resTag, tvHz, targetStr, methodLabel, tag, fixedLabel, noSwitchLabel, noModeLabel
            )
        }

        return OsdContent(
            titleText = title,
            detailText = detail,
            timeoutMs = timeout.durationMs
        )
    }

    private fun buildCompactDetail(
        resTag: String?,
        tvHz: String,
        targetStr: String?,
        tag: String?,
        fixedLabel: String?,
        noSwitchLabel: String?,
        noModeLabel: String?
    ): String {
        val resPart = resTag?.let { "$it " } ?: ""
        val hzPart = if (targetStr != null) "$tvHz→$targetStr Hz" else "$tvHz Hz"
        val extra = when {
            !fixedLabel.isNullOrBlank() -> " · $fixedLabel"
            !noModeLabel.isNullOrBlank() -> " · $noModeLabel"
            !noSwitchLabel.isNullOrBlank() -> " · $noSwitchLabel"
            !tag.isNullOrBlank() -> " · $tag"
            else -> ""
        }
        return "$resPart$hzPart$extra"
    }

    private fun buildDetailedDetail(
        tvPrefix: String,
        resTag: String?,
        tvHz: String,
        targetStr: String?,
        methodLabel: String?,
        tag: String?,
        fixedLabel: String?,
        noSwitchLabel: String?,
        noModeLabel: String?
    ): String {
        val resPart = resTag?.let { "$it · " } ?: ""
        val hzPart = if (targetStr != null) "$tvHz → $targetStr Hz" else "$tvHz Hz"
        val statusSuffix = when {
            !fixedLabel.isNullOrBlank() -> " · $fixedLabel"
            !noModeLabel.isNullOrBlank() -> " ($noModeLabel)"
            !noSwitchLabel.isNullOrBlank() -> " ($noSwitchLabel)"
            !tag.isNullOrBlank() -> " ($tag)"
            else -> ""
        }
        val methodSuffix = if (!methodLabel.isNullOrBlank()) " · $methodLabel" else ""
        return "$tvPrefix $resPart$hzPart$statusSuffix$methodSuffix"
    }

    /**
     * Determines whether a timed OSD should briefly re-show because FPS or HDMI mode changed.
     */
    fun shouldReshowOsd(
        previousFps: Double?,
        newFps: Double?,
        previousModeId: Int?,
        newModeId: Int?,
        fpsThreshold: Double = 0.08
    ): Boolean {
        if (newModeId != null && previousModeId != newModeId) return true
        if (newFps != null) {
            if (previousFps == null) return true
            if (abs(newFps - previousFps) >= fpsThreshold) return true
        }
        return false
    }
}

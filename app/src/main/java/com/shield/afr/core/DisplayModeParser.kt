package com.shield.afr.core

import com.shield.afr.data.DisplayModeInfo
import kotlin.math.abs

data class DisplaySnapshot(
    val activeModeId: Int?,
    val defaultModeId: Int?,
    val modes: List<DisplayModeInfo>
) {
    val activeMode: DisplayModeInfo?
        get() = modes.firstOrNull { it.id == activeModeId }

    val baseMode: DisplayModeInfo?
        get() = modes.firstOrNull { it.id == defaultModeId } ?: activeMode

    /**
     * Busca el modeId que mantiene la resolución actual y más se aproxima a [targetFps]
     * dentro de una tolerancia estricta (0.15 Hz).
     */
    fun findMode(targetFps: Double, width: Int? = null, height: Int? = null): DisplayModeInfo? {
        val ref = activeMode ?: baseMode ?: return null
        val targetW = width ?: ref.width
        val targetH = height ?: ref.height
        return modes
            .filter { it.width == targetW && it.height == targetH }
            .minByOrNull { abs(it.fps - targetFps) }
            ?.takeIf { abs(it.fps - targetFps) <= 0.15 }
    }
}

object DisplayModeParser {
    private val activeModeRegex = Regex("""mActiveModeId=(\d+)""")
    private val deviceInfoModeRegex = Regex("""modeId\s+(\d+),\s*defaultModeId\s+(\d+)""")
    private val baseInfoModeRegex = Regex("""mode\s+(\d+),\s*defaultMode\s+(\d+)""")
    private val modeRecordRegex = Regex(
        """id=(\d+),\s*width=(\d+),\s*height=(\d+),\s*fps=([0-9]+(?:\.[0-9]+)?)"""
    )

    fun parse(dumpsysDisplay: String): DisplaySnapshot {
        var activeModeId: Int? = activeModeRegex.find(dumpsysDisplay)?.groupValues?.get(1)?.toIntOrNull()
        var defaultModeId: Int? = null

        deviceInfoModeRegex.find(dumpsysDisplay)?.let { match ->
            if (activeModeId == null) activeModeId = match.groupValues[1].toIntOrNull()
            defaultModeId = match.groupValues[2].toIntOrNull()
        }
        if (defaultModeId == null || activeModeId == null) {
            baseInfoModeRegex.find(dumpsysDisplay)?.let { match ->
                if (activeModeId == null) activeModeId = match.groupValues[1].toIntOrNull()
                if (defaultModeId == null) defaultModeId = match.groupValues[2].toIntOrNull()
            }
        }

        val byId = linkedMapOf<Int, DisplayModeInfo>()
        for (match in modeRecordRegex.findAll(dumpsysDisplay)) {
            val id = match.groupValues[1].toIntOrNull() ?: continue
            val width = match.groupValues[2].toIntOrNull() ?: continue
            val height = match.groupValues[3].toIntOrNull() ?: continue
            val fps = match.groupValues[4].toDoubleOrNull() ?: continue
            byId.putIfAbsent(id, DisplayModeInfo(id, width, height, fps))
        }

        return DisplaySnapshot(
            activeModeId = activeModeId,
            defaultModeId = defaultModeId,
            modes = byId.values.toList()
        )
    }
}

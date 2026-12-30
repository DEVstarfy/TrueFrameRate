package com.shield.afr.core

import com.shield.afr.data.FpsFamily

/**
 * Parsers for SurfaceFlinger's --latency and --timestats output, from ShieldAFR.
 * TrueFrameRate changes: detection itself moved to CadenceDetector and RateEngine, layer names are
 * quoted safely, and dropped frames are read so a too-slow output can be noticed.
 */
object FpsDetector {

    data class LatencyBuffer(
        val vsyncPeriodNs: Long,
        val timestamps: List<Long>
    ) {
        val vsyncHz: Double
            get() = 1_000_000_000.0 / vsyncPeriodNs.toDouble()
    }

    fun parseLatencyBuffer(output: String): LatencyBuffer? {
        val lines = output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.size < 2) return null

        val vsyncPeriodNs = lines[0].toLongOrNull() ?: return null
        if (vsyncPeriodNs <= 0L) return null

        val presentTimes = HashSet<Long>()
        for (i in 1 until lines.size) {
            val cols = lines[i].split(whitespaceRegex)
            if (cols.size < 3) continue
            val actualPresent = cols[1].toLongOrNull() ?: continue
            if (actualPresent <= 0L || actualPresent == Long.MAX_VALUE) continue
            presentTimes.add(actualPresent)
        }
        if (presentTimes.isEmpty()) return null
        return LatencyBuffer(vsyncPeriodNs, presentTimes.toList().sorted())
    }

    fun findSurfaceViewLayers(surfaceFlingerList: String, packageName: String): List<String> {
        return surfaceFlingerList
            .lineSequence()
            .map { it.trimEnd('\r').trim() }
            .filter { isVideoLayer(it, packageName) }
            .distinct()
            .toList()
    }

    fun isVideoLayer(layerName: String, packageName: String): Boolean {
        val rest = layerName.removePrefix("SurfaceView - $packageName")
        return rest != layerName && (rest.isEmpty() || rest[0] == '/' || rest[0] == '#')
    }

    /** Layer names come from other apps, so they must never be interpreted by the shell. */
    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    data class LayerTimeStats(
        val layerName: String,
        val totalFrames: Int,
        val averageFps: Double,
        /** -1 when this Android version doesn't report it. */
        val droppedFrames: Int = -1
    )

    fun parseAllLayerTimeStats(output: String): Map<String, LayerTimeStats> {
        val result = mutableMapOf<String, LayerTimeStats>()
        var currentLayer: String? = null
        var totalFrames = 0
        var avgFps = 0.0
        var dropped = -1

        fun flush() {
            val name = currentLayer ?: return
            result[name] = LayerTimeStats(name, totalFrames, avgFps, dropped)
            currentLayer = null
            totalFrames = 0
            avgFps = 0.0
            dropped = -1
        }

        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.startsWith("layerName = ") -> {
                    flush()
                    currentLayer = line.removePrefix("layerName = ").trim()
                }
                currentLayer != null && line.startsWith("totalFrames = ") -> {
                    totalFrames = line.removePrefix("totalFrames = ").trim().toIntOrNull() ?: 0
                }
                currentLayer != null && line.startsWith("droppedFrames = ") -> {
                    dropped = line.removePrefix("droppedFrames = ").trim().toIntOrNull() ?: -1
                }
                currentLayer != null && line.startsWith("averageFPS = ") -> {
                    avgFps = line.removePrefix("averageFPS = ").trim().toDoubleOrNull() ?: 0.0
                }
            }
        }
        flush()
        return result
    }

    /**
     * Sorts an average into a frame-rate family.
     */
    fun classifyFamily(fps: Double): FpsFamily? = when {
        fps in 23.0..24.45 -> FpsFamily.F24
        fps > 24.45 && fps <= 25.6 -> FpsFamily.F25
        fps in 28.8..30.8 -> FpsFamily.F30
        fps in 48.5..51.5 -> FpsFamily.F50
        fps in 58.0..62.0 -> FpsFamily.F60
        else -> null
    }

    private val whitespaceRegex = Regex("""\s+""")
}

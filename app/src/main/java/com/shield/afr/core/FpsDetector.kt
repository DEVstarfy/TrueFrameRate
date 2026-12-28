package com.shield.afr.core

import com.shield.afr.adb.LocalAdbClient
import com.shield.afr.data.Fine24pAnalysis
import com.shield.afr.data.Fine24pEstimate
import com.shield.afr.data.FpsFamily
import com.shield.afr.data.FpsMethod
import com.shield.afr.data.FpsSample
import kotlin.math.max
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

/**
 * Detector de FPS sin logcat:
 * 1) Principal: dumpsys SurfaceFlinger --latency "<layerName>"
 * 2) Fallback automático (tunneled/HDR): dumpsys SurfaceFlinger --timestats
 * Clasificación estricta por familia de frecuencia (no por distancia bruta).
 */
object FpsDetector {
    private const val MAX_DELTA_NS = 200_000_000L // 200 ms (ignora seek/buffering)
    private const val MIN_VALID_FRAMES = 12
    private const val WINDOW_FRAMES = 60
    const val FINE_24P_MIN_INTERVALS = 300
    const val FINE_24P_MAX_TIMESTAMPS = 480

    data class LatencyBuffer(
        val vsyncPeriodNs: Long,
        val timestamps: List<Long>
    ) {
        val vsyncHz: Double
            get() = 1_000_000_000.0 / vsyncPeriodNs.toDouble()
    }

    suspend fun detect(adb: LocalAdbClient, packageName: String): FpsSample? {
        val listOut = adb.shell("dumpsys SurfaceFlinger --list").getOrNull() ?: return null
        val candidates = findSurfaceViewLayers(listOut, packageName)
        if (candidates.isEmpty()) return null

        val chosenLayer = if (candidates.size == 1) {
            candidates.first()
        } else {
            val statsOut = adb.shell("dumpsys SurfaceFlinger --timestats -dump").getOrNull().orEmpty()
            pickMostActiveLayer(candidates, statsOut)
        }

        // Método principal: --latency
        val escapedLayer = chosenLayer.replace("\"", "\\\"")
        val latencyOut = adb.shell("dumpsys SurfaceFlinger --latency \"$escapedLayer\"").getOrNull()
        if (!latencyOut.isNullOrBlank()) {
            val parsed = parseLatencyOutput(latencyOut, chosenLayer)
            if (parsed != null) return parsed
        }

        // Fallback automático: --timestats (ventana de 3 s)
        adb.shell("dumpsys SurfaceFlinger --timestats -clear -enable")
        delay(3_000L)
        val tsOut = adb.shell("dumpsys SurfaceFlinger --timestats -dump").getOrNull() ?: return null
        return parseTimeStatsOutput(tsOut, chosenLayer)
    }

    suspend fun sampleLatencyBuffer(adb: LocalAdbClient, packageName: String): LatencyBuffer? {
        val listOut = adb.shell("dumpsys SurfaceFlinger --list").getOrNull() ?: return null
        val candidates = findSurfaceViewLayers(listOut, packageName)
        if (candidates.isEmpty()) return null
        val chosenLayer = if (candidates.size == 1) {
            candidates.first()
        } else {
            val statsOut = adb.shell("dumpsys SurfaceFlinger --timestats -dump").getOrNull().orEmpty()
            pickMostActiveLayer(candidates, statsOut)
        }
        val escapedLayer = chosenLayer.replace("\"", "\\\"")
        val latencyOut = adb.shell("dumpsys SurfaceFlinger --latency \"$escapedLayer\"").getOrNull() ?: return null
        return parseLatencyBuffer(latencyOut)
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
        val marker = "SurfaceView - $packageName"
        return surfaceFlingerList
            .lineSequence()
            .map { it.trimEnd('\r').trim() }
            .filter { it.startsWith(marker) }
            .distinct()
            .toList()
    }

    fun pickMostActiveLayer(candidates: List<String>, timeStatsDump: String): String {
        val statsMap = parseAllLayerTimeStats(timeStatsDump)
        return candidates.maxByOrNull { statsMap[it]?.totalFrames ?: 0 } ?: candidates.first()
    }

    /**
     * Analiza la salida de `dumpsys SurfaceFlinger --latency "<layer>"`:
     * - Línea 1: vsyncPeriodNs
     * - Resto: 3 columnas; se usa la central (actualPresentTime), descartando 0 y Long.MAX_VALUE.
     * - Deduplica, ordena y toma los últimos 48–60 fotogramas válidos.
     * - Descarta la muestra si algún Δt > 200 ms.
     * - Convierte cada Δt a múltiplos de vsync (k = round(Δt / vsyncPeriodNs)) y calcula fps = vsyncHz / mean(k).
     */
    fun parseLatencyOutput(output: String, layerName: String): FpsSample? {
        val buffer = parseLatencyBuffer(output) ?: return null
        val sorted = buffer.timestamps
        if (sorted.size < MIN_VALID_FRAMES) return null

        val vsyncPeriodNs = buffer.vsyncPeriodNs
        val vsyncHz = buffer.vsyncHz
        val window = if (sorted.size > WINDOW_FRAMES) {
            sorted.subList(sorted.size - WINDOW_FRAMES, sorted.size)
        } else {
            sorted
        }

        var sumK = 0L
        var count = 0
        for (i in 1 until window.size) {
            val dt = window[i] - window[i - 1]
            if (dt <= 0L) continue
            if (dt > MAX_DELTA_NS) {
                // Seek o buffering detectado en la ventana: ignorar muestra
                return null
            }
            val k = max(1L, (dt.toDouble() / vsyncPeriodNs.toDouble()).roundToLong())
            sumK += k
            count++
        }

        if (count < MIN_VALID_FRAMES - 1) return null
        val meanK = sumK.toDouble() / count.toDouble()
        val fps = vsyncHz / meanK
        if (!fps.isFinite() || fps <= 1.0) return null

        return FpsSample(
            fps = fps,
            method = FpsMethod.LATENCY,
            frameCount = count,
            layerName = layerName
        )
    }

    /**
     * Passive fine 24p analysis on a full ~59.94 Hz pulldown buffer (~400 frames / ~17 s):
     * - Pure 2-3-2-3 cadence (zero 2-2 doublets) => 23.976 probable
     * - Occasional 2-2 doublet (~once every 400 frames) => 24.000 probable
     * Returns null when the display vsync is not in the 59.94/60 Hz range or cadence is not 24p.
     */
    fun analyzeFine24p(output: String): Fine24pAnalysis? {
        val buffer = parseLatencyBuffer(output) ?: return null
        return analyzeFine24pFromTimestamps(buffer.vsyncPeriodNs, buffer.timestamps)
    }

    fun analyzeFine24pFromTimestamps(
        vsyncPeriodNs: Long,
        sortedTimestamps: List<Long>,
        minIntervals: Int = FINE_24P_MIN_INTERVALS
    ): Fine24pAnalysis? {
        if (vsyncPeriodNs <= 0L || sortedTimestamps.size < 20) return null
        val vsyncHz = 1_000_000_000.0 / vsyncPeriodNs.toDouble()
        // Only meaningful on a ~59.94 Hz / 60 Hz display producing 3:2 pulldown
        if (vsyncHz !in 58.0..62.0) return null

        // Keep the longest jump-free contiguous run of vsync multiples
        var bestRun = mutableListOf<Long>()
        var currentRun = mutableListOf<Long>()
        for (i in 1 until sortedTimestamps.size) {
            val dt = sortedTimestamps[i] - sortedTimestamps[i - 1]
            if (dt <= 0L) continue
            if (dt > MAX_DELTA_NS) {
                if (currentRun.size > bestRun.size) bestRun = currentRun
                currentRun = mutableListOf()
                continue
            }
            currentRun.add(max(1L, (dt.toDouble() / vsyncPeriodNs.toDouble()).roundToLong()))
        }
        if (currentRun.size > bestRun.size) bestRun = currentRun
        if (bestRun.size < 18) return null

        val meanK = bestRun.average()
        val impliedFps = vsyncHz / meanK
        if (classifyFamily(impliedFps) != FpsFamily.F24) return null

        val count2or3 = bestRun.count { it == 2L || it == 3L }
        val ratio2or3 = count2or3.toDouble() / bestRun.size.toDouble()
        if (ratio2or3 < 0.90) return null

        var doublets22 = 0
        var doublets33 = 0
        for (i in 0 until bestRun.size - 1) {
            val a = bestRun[i]
            val b = bestRun[i + 1]
            if (a == 2L && b == 2L) doublets22++
            if (a == 3L && b == 3L) doublets33++
        }

        val isCleanCadence = ratio2or3 >= 0.95 && (doublets22 + doublets33) <= max(3, bestRun.size / 80)
        val estimate = when {
            isCleanCadence && doublets22 >= 1 && doublets33 == 0 -> Fine24pEstimate.PROBABLY_24000
            bestRun.size < minIntervals -> Fine24pEstimate.INSUFFICIENT_FRAMES
            isCleanCadence && doublets22 == 0 -> Fine24pEstimate.PROBABLY_23976
            doublets22 >= 1 && doublets22 > doublets33 -> Fine24pEstimate.PROBABLY_24000
            else -> Fine24pEstimate.INSUFFICIENT_FRAMES
        }

        return Fine24pAnalysis(
            estimate = estimate,
            frameCount = bestRun.size,
            doublets22Count = doublets22,
            doublets33Count = doublets33,
            vsyncHz = vsyncHz
        )
    }

    data class LayerTimeStats(
        val layerName: String,
        val totalFrames: Int,
        val averageFps: Double
    )

    fun parseAllLayerTimeStats(output: String): Map<String, LayerTimeStats> {
        val result = mutableMapOf<String, LayerTimeStats>()
        var currentLayer: String? = null
        var totalFrames = 0
        var avgFps = 0.0

        fun flush() {
            val name = currentLayer ?: return
            result[name] = LayerTimeStats(name, totalFrames, avgFps)
            currentLayer = null
            totalFrames = 0
            avgFps = 0.0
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
                currentLayer != null && line.startsWith("averageFPS = ") -> {
                    avgFps = line.removePrefix("averageFPS = ").trim().toDoubleOrNull() ?: 0.0
                }
            }
        }
        flush()
        return result
    }

    fun parseTimeStatsOutput(output: String, layerName: String): FpsSample? {
        val all = parseAllLayerTimeStats(output)
        val match = all[layerName]
            ?: all.values.firstOrNull { it.layerName.contains(layerName) }
            ?: return null
        if (match.totalFrames < 10 || match.averageFps <= 1.0) return null
        return FpsSample(
            fps = match.averageFps,
            method = FpsMethod.TIMESTATS,
            frameCount = match.totalFrames,
            layerName = match.layerName
        )
    }

    /**
     * Clasificación por familia de FPS (NO por distancia bruta al modo más cercano).
     */
    fun classifyFamily(fps: Double): FpsFamily? = when {
        fps in 23.0..24.45 -> FpsFamily.F24
        fps > 24.45 && fps <= 25.6 -> FpsFamily.F25
        fps in 28.8..30.8 -> FpsFamily.F30
        fps in 48.5..51.5 -> FpsFamily.F50
        fps in 58.0..62.0 -> FpsFamily.F60
        else -> null
    }

    /**
     * Comprueba si los FPS medidos del vídeo coinciden con los Hz activos de la TV
     * (por familia: 24↔23.976/24, 25↔25/50, 30↔29.97/30, 50↔50, 60↔59.94/60).
     */
    fun isFpsMatchingTv(videoFps: Double, tvHz: Double?): OsdMatch {
        if (tvHz == null || tvHz <= 0.0) return OsdMatch.NEUTRAL
        val family = classifyFamily(videoFps) ?: return if (kotlin.math.abs(videoFps - tvHz) <= 0.15) {
            OsdMatch.MATCH
        } else {
            OsdMatch.MISMATCH
        }
        val matches = when (family) {
            FpsFamily.F24 -> tvHz in 23.85..24.15
            FpsFamily.F25 -> tvHz in 24.85..25.15 || tvHz in 49.85..50.15
            FpsFamily.F30 -> tvHz in 29.8..30.15
            FpsFamily.F50 -> tvHz in 49.85..50.15
            FpsFamily.F60 -> tvHz in 59.8..60.15
        }
        return if (matches) OsdMatch.MATCH else OsdMatch.MISMATCH
    }

    private val whitespaceRegex = Regex("""\s+""")
}

package com.shield.afr

import com.shield.afr.core.EngineSettings
import com.shield.afr.data.EpisodePolicy
import com.shield.afr.data.SwitchMode
import kotlin.math.abs
import kotlin.math.round
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RateEngineTest {
    private val movie = 23.976
    private val auto = EngineSettings(rules = rule())
    private val gone = "com.launcher"

    private fun SimShield.hz() = hz.getValue(mode)
    private fun SimShield.play(seconds: Double, s: EngineSettings = auto) = apply { run(seconds, s) }

    @Test
    fun switchesOnceWithinTwoSeconds() {
        val s = SimShield(listOf(Clip(1.0, "Movie", 3, movie))).play(60.0)
        assertEquals(1, s.sw.size)
        assertTrue(s.sw[0].first < 3.0)
        assertEquals(movie, s.hz(), 0.001)
        assertTrue(s.keys.isEmpty())
    }

    @Test
    fun nextEpisodeWithoutAGapIsNotStuck() {
        for (policy in EpisodePolicy.entries) {
            val s = SimShield(listOf(Clip(1.0, "E1", 3, movie), Clip(20.0, "E2", 3, 29.97, true, 2)))
                .play(60.0, auto.copy(episodes = policy))
            assertEquals("$policy", 29.97, s.hz(), 0.001)
        }
    }

    @Test
    fun sameRateEpisodesCauseNoExtraBlackScreen() {
        val s = SimShield((0..4).map { Clip(1.0 + it * 200, "E$it", 3, movie, true, it) }).play(1_000.0)
        assertEquals(1, s.sw.size)
    }

    @Test
    fun anAdDoesNotDecideTheMovie() {
        for (ad in listOf(29.97, 59.94)) {
            val s = SimShield(listOf(Clip(1.0, "M", 3, ad), Clip(16.0, "M", 3, movie))).play(60.0)
            assertEquals("ad $ad", movie, s.hz(), 0.001)
        }
    }

    @Test
    fun aMidMovieAdDoesNotFlipTheTv() {
        val s = SimShield(listOf(Clip(1.0, "M", 3, movie), Clip(300.0, "M", 3, 29.97), Clip(360.0, "M", 3, movie))).play(500.0)
        assertEquals(1, s.sw.size)
    }

    @Test
    fun reopensOnlyOnceHoweverSlowlyItLoads() {
        for (load in listOf(2.0, 5.0, 12.0, 20.0)) {
            val s = SimShield(listOf(Clip(1.0, "M", 3, movie)), load = load).play(120.0, EngineSettings(rules = rule(SwitchMode.REOPEN)))
            assertEquals("load $load", listOf(4, 23), s.keys.map { it.second })
            assertEquals(movie, s.hz(), 0.001)
        }
    }

    @Test
    fun fixedPlusReopenHandlesAFasterVideo() {
        val s = SimShield(listOf(Clip(1.0, "M", 3, 29.97))).play(90.0, EngineSettings(rules = rule(SwitchMode.REOPEN, 23.976)))
        assertEquals(59.94, s.hz(), 0.001)
        assertEquals(listOf(4, 23), s.keys.map { it.second })
    }

    @Test
    fun neverPressesPlayAfterThePersonLeft() {
        for (at in listOf(2.2, 2.6, 3.0, 4.0)) {
            val s = SimShield(listOf(Clip(1.0, "M", 3, movie), Clip(at, "", 0, 0.0, false, 1, gone)))
                .play(40.0, EngineSettings(rules = rule(SwitchMode.PAUSE)))
            assertTrue(s.keys.none { it.second == 126 || it.second == 23 })
            assertEquals(59.94, s.hz(), 0.001)
        }
    }

    @Test
    fun dontSwitchStaysQuiet() {
        val s = SimShield(listOf(Clip(1.0, "Live", 3, 59.94))).play(60.0, EngineSettings(rules = rule(p60 = null)))
        assertTrue(s.sw.isEmpty())
        assertTrue(s.badges.size <= 1)
    }

    @Test
    fun backupCounterWorksAlone() {
        val s = SimShield(listOf(Clip(1.0, "M", 3, movie)), latOK = false).play(60.0)
        assertEquals(movie, s.hz(), 0.001)
        assertEquals(1, s.sw.size)
    }

    @Test
    fun pausingKeepsTheRateAndLeavingRestoresIt() {
        val s = SimShield(
            listOf(Clip(1.0, "M", 3, movie), Clip(30.0, "M", 2, 0.0), Clip(90.0, "M", 3, movie), Clip(120.0, "", 0, 0.0, false, 1, gone))
        ).play(140.0)
        assertEquals(2, s.sw.size)
        assertEquals(59.94, s.hz(), 0.001)
    }

    /** Random viewing sessions at US frame rates: whatever happens, end up right and clean up after. */
    @Test
    fun randomSessions() {
        val rates = listOf(movie, movie, 24.0, 29.97, 59.94)
        var videos = 0
        var wrong = 0
        repeat(300) { seed ->
            val r = Random(seed)
            val clips = ArrayList<Clip>()
            val windows = ArrayList<Triple<Double, Double, Double>>()
            var t = 1.0
            repeat(4) { n ->
                val fps = rates.random(r)
                if (r.nextInt(5) == 0) {
                    clips += Clip(t, "T$n", 3, 29.97, true, n)
                    t += 15.0
                }
                val end = t + 90 + r.nextDouble() * 60
                clips += Clip(t, "T$n", 3, fps, true, n)
                windows += Triple(t, end, fps)
                t = end
                if (r.nextBoolean()) {
                    clips += Clip(t, "", 0, 0.0, false, n)
                    t += r.nextDouble() * 9
                }
            }
            clips += Clip(t, "", 0, 0.0, false, 9, gone)
            val s = SimShield(clips, cmd = listOf(0.03, 0.08, 0.2).random(r), seed = seed, late = listOf(0.0, 0.005).random(r), rough = r.nextBoolean())
            s.play(t + 15)
            assertEquals("seed $seed", 59.94, s.hz(), 0.001)
            assertTrue(s.keys.isEmpty())
            for ((from, to, fps) in windows) {
                videos++
                val last = s.history.last { it.first < to - 1 }.third / fps
                if (abs(last - round(last)) > 0.02) wrong++
                assertTrue(s.sw.count { it.first > from && it.first < to } <= 4)
            }
        }
        assertTrue("$wrong of $videos videos ended at the wrong rate", wrong * 100 <= videos)
    }
}

package com.shield.afr

import com.shield.afr.core.PlaybackMonitor
import com.shield.afr.core.ResumedActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackMonitorTest {

    // Salida real de dumpsys media_session capturada en mdarcy con Disney+ reproduciendo
    private val disneySample = """
MEDIA SESSION SERVICE (dumpsys media_session)

User Records:
Record for full_user=0
  Media button session is com.disney.disneyplus/Disney+ Media Session (userId=0)
  Sessions Stack - have 1 sessions:
    Disney+ Media Session com.disney.disneyplus/Disney+ Media Session (userId=0)
      ownerPid=28799, ownerUid=10257, userId=0
      package=com.disney.disneyplus
      active=true
      state=PlaybackState {state=3, position=221000, buffered position=0, speed=1.0, updated=1976433480, actions=879}
      metadata: size=3, description=La Guardia del León, null, null
Audio playback (lastly played comes first)
  uid=10257 packages=com.disney.disneyplus
    """.trimIndent()

    @Test
    fun parsesActivePlayingDisneySession() {
        val enabled = setOf("com.disney.disneyplus")
        val session = PlaybackMonitor.selectPrimarySession(disneySample, enabled)
        assertNotNull(session)
        assertEquals("com.disney.disneyplus", session!!.packageName)
        assertTrue(session.isPlayingStable)
        assertEquals(3, session.state)
        assertEquals(1.0f, session.speed, 0.001f)
        assertEquals("La Guardia del León", session.description)
    }

    @Test
    fun rejectsUnstableSpeed() {
        val ffwd = disneySample.replace("speed=1.0", "speed=2.0")
        val session = PlaybackMonitor.selectPrimarySession(ffwd, setOf("com.disney.disneyplus"))
        assertNotNull(session)
        assertFalse(session!!.isPlayingStable)
    }

    @Test
    fun parsesResumedActivity() {
        val out12 = "  topResumedActivity=ActivityRecord{e7b32ff u0 com.disney.disneyplus/com.bamtechmedia.dominguez.player.ui.playback.PlaybackActivity t1298}"
        assertEquals("com.disney.disneyplus", PlaybackMonitor.parseResumedPackage(out12))
        val out11 = "    mResumedActivity: ActivityRecord{e7b32ff u0 com.disney.disneyplus/com.bamtechmedia.dominguez.player.ui.playback.PlaybackActivity t1298}"
        assertEquals("com.disney.disneyplus", PlaybackMonitor.parseResumedPackage(out11))
        val parsed = PlaybackMonitor.parseResumedActivity(out11)
        assertNotNull(parsed)
        assertEquals("com.bamtechmedia.dominguez.player.ui.playback.PlaybackActivity", parsed!!.className)
        assertTrue(parsed.isPlaybackActivity)
    }

    @Test
    fun guardsReopenBackAgainstExitingPlaybackOrEpisodeTransition() {
        val session = PlaybackMonitor.selectPrimarySession(disneySample, setOf("com.disney.disneyplus"))!!
        val playbackAct = ResumedActivityInfo(
            "com.disney.disneyplus",
            "com.bamtechmedia.dominguez.player.ui.playback.PlaybackActivity"
        )
        val detailsAct = ResumedActivityInfo(
            "com.disney.disneyplus",
            "com.bamtechmedia.dominguez.main.MainActivity"
        )
        val otherAppAct = ResumedActivityInfo("com.google.android.tvlauncher", ".MainActivity")

        // Safe when inside PlaybackActivity with same stable session
        assertTrue(
            PlaybackMonitor.isSafeToSendBackForReopen("com.disney.disneyplus", session.sessionKey, playbackAct, session, false)
        )
        // Unsafe when Disney+ already exited PlaybackActivity
        assertFalse(
            PlaybackMonitor.isSafeToSendBackForReopen("com.disney.disneyplus", session.sessionKey, detailsAct, session, false)
        )
        // Unsafe when user left the app
        assertFalse(
            PlaybackMonitor.isSafeToSendBackForReopen("com.disney.disneyplus", session.sessionKey, otherAppAct, session, false)
        )
        // Unsafe during episode transition cooldown
        assertFalse(
            PlaybackMonitor.isSafeToSendBackForReopen("com.disney.disneyplus", session.sessionKey, playbackAct, session, true)
        )
        // Unsafe when sessionKey changed (auto-next episode started)
        assertFalse(
            PlaybackMonitor.isSafeToSendBackForReopen("com.disney.disneyplus", "com.disney.disneyplus|Other Episode", playbackAct, session, false)
        )
        // Unsafe when session is buffering/stopped
        assertFalse(
            PlaybackMonitor.isSafeToSendBackForReopen("com.disney.disneyplus", session.sessionKey, playbackAct, session.copy(state = 6), false)
        )
    }
}

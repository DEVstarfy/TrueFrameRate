package com.shield.afr

import com.shield.afr.core.PlaybackMonitor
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
    }
}

package io.github.bayraminadresi.app_mixer

import io.github.bayraminadresi.app_mixer.MixerService.Companion.Playback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plain logic of the mixer: volume to gain, and reading `dumpsys audio`. */
class MixerLogicTest {

    private fun line(uid: Int, state: String, session: Int) =
        "  AudioPlaybackConfiguration piid:39 deviceIds:[2] type:android.media.AudioTrack " +
            "u/pid:$uid/2838 state:$state attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC " +
            "flags=0x800 tags= bundle=null sessionId:$session mutedState:none"

    @Test
    fun `100 percent leaves the sound alone`() = assertEquals(0f, MixerService.gainDb(1f), 0.001f)

    @Test
    fun `200 percent and 50 percent are 6 dB up and down`() {
        assertEquals(6.02f, MixerService.gainDb(2f), 0.01f)
        assertEquals(-6.02f, MixerService.gainDb(0.5f), 0.01f)
    }

    @Test
    fun `silence is a finite gain and nothing goes below it`() {
        assertEquals(-90f, MixerService.gainDb(0f), 0f)
        assertEquals(-90f, MixerService.gainDb(-1f), 0f)
        assertTrue(MixerService.gainDb(0.002f) >= -90f)
    }

    @Test
    fun `reads apps that play and apps that are paused`() {
        val text = "Audio event log:\n" + line(10209, "started", 31921) + "\n" + line(10300, "paused", 40001)
        assertEquals(
            mapOf(31921 to Playback(10209, true), 40001 to Playback(10300, false)),
            MixerService.parseDumpsys(text, myUid = 10999),
        )
    }

    @Test
    fun `leaves out system sounds, released players, session 0 and itself`() {
        val text = listOf(
            line(1000, "started", 1),
            line(10209, "released", 2),
            line(10209, "started", 0),
            line(10999, "started", 3),
        ).joinToString("\n")
        assertEquals(emptyMap<Int, Playback>(), MixerService.parseDumpsys(text, myUid = 10999))
    }

    @Test
    fun `a session with two players plays when either one does`() {
        val started = line(10209, "started", 7)
        val paused = line(10209, "paused", 7)
        for (text in listOf("$started\n$paused", "$paused\n$started")) {
            assertEquals(mapOf(7 to Playback(10209, true)), MixerService.parseDumpsys(text, myUid = 1))
        }
    }

    @Test
    fun `other text and Windows line ends do no harm`() {
        assertEquals(emptyMap<Int, Playback>(), MixerService.parseDumpsys("", 1))
        assertEquals(
            emptyMap<Int, Playback>(),
            MixerService.parseDumpsys("AudioPlaybackConfiguration broken\nu/pid:10209/1 state:started sessionId:5", 1),
        )
        assertEquals(1, MixerService.parseDumpsys(line(10209, "started", 5) + "\r\n", 1).size)
    }
}

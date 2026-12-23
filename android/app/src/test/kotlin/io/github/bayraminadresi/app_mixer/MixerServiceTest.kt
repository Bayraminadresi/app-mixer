package io.github.bayraminadresi.app_mixer

import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import java.time.Duration

/** The mixer service: which sessions it holds, the gain it sets on them, and when it stops. */
@RunWith(RobolectricTestRunner::class)
class MixerServiceTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private lateinit var controller: ServiceController<MixerService>
    private lateinit var mixer: MixerService
    private var alive = false

    @Before
    fun setUp() {
        controller = Robolectric.buildService(MixerService::class.java).create()
        mixer = controller.get()
        alive = true
        shadowOf(app.packageManager).setPackagesForUid(10209, "com.music")
        shadowOf(app.packageManager).setPackagesForUid(10300, "com.game")
        settle()
    }

    @After
    fun tearDown() = destroy()

    private fun destroy() {
        if (alive) controller.destroy()
        alive = false
    }

    private fun settle() {
        shadowOf(app.mainLooper).idle()
        shadowOf(mixer.handler.looper).idle()
    }

    private fun announce(action: String, session: Int, pkg: String) {
        app.sendBroadcast(
            Intent(action)
                .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, pkg)
        )
        settle()
    }

    private fun open(session: Int, pkg: String) =
        announce(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION, session, pkg)

    private fun close(session: Int, pkg: String) =
        announce(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, session, pkg)

    private fun dump(vararg players: Triple<Int, String, Int>) = players.joinToString("\n") { (uid, state, id) ->
        "AudioPlaybackConfiguration piid:1 u/pid:$uid/55 state:$state attr:x sessionId:$id"
    }

    private fun gain(session: Int): Float {
        val effect = MixerService.sessions[session]?.effect
        assertNotNull("no effect on session $session", effect)
        assertTrue("effect is off", effect!!.enabled)
        return effect.getInputGainByChannelIndex(0)
    }

    @Test
    fun `a music player that announces itself gets its saved volume`() {
        MixerService.setVolume(app, "com.music", 0.5f)
        open(11, "com.music")
        assertEquals(setOf(11), MixerService.sessions.keys.toSet())
        assertEquals(-6.02f, gain(11), 0.01f)
    }

    @Test
    fun `an app without a saved volume stays at 100 percent`() {
        open(11, "com.music")
        assertEquals(0f, gain(11), 0.001f)
    }

    @Test
    fun `changing a volume reaches every session of that app and no other`() {
        open(11, "com.music")
        open(12, "com.music")
        open(20, "com.game")
        MixerService.setVolume(app, "com.music", 2f)
        assertEquals(6.02f, gain(11), 0.01f)
        assertEquals(6.02f, gain(12), 0.01f)
        assertEquals(0f, gain(20), 0.001f)
    }

    @Test
    fun `volume stays between 0 and 200 percent`() {
        MixerService.setVolume(app, "com.music", 9f)
        assertEquals(2f, MixerService.volumeOf(app, "com.music"), 0f)
        MixerService.setVolume(app, "com.music", -1f)
        assertEquals(0f, MixerService.volumeOf(app, "com.music"), 0f)
    }

    @Test
    fun `a closed session is let go`() {
        open(11, "com.music")
        close(11, "com.music")
        assertTrue(MixerService.sessions.isEmpty())
    }

    @Test
    fun `its own sound and session 0 are ignored`() {
        open(11, app.packageName)
        open(0, "com.music")
        assertTrue(MixerService.sessions.isEmpty())
    }

    @Test
    fun `a scan adds, updates and removes apps`() {
        MixerService.setVolume(app, "com.game", 0f)
        mixer.applyScan(dump(Triple(10209, "started", 11), Triple(10300, "started", 20)))
        assertEquals("com.music", MixerService.sessions[11]?.pkg)
        assertEquals(-90f, gain(20), 0.01f)

        mixer.applyScan(dump(Triple(10209, "paused", 11)))
        assertEquals(setOf(11), MixerService.sessions.keys.toSet())
        assertFalse(MixerService.sessions[11]!!.playing)
    }

    @Test
    fun `a scan keeps the effect of a session it already holds`() {
        mixer.applyScan(dump(Triple(10209, "started", 11)))
        val before = MixerService.sessions[11]!!.effect
        mixer.applyScan(dump(Triple(10209, "started", 11)))
        assertTrue(before === MixerService.sessions[11]!!.effect)
    }

    @Test
    fun `a scan does not drop a player that announced itself`() {
        open(11, "com.music")
        mixer.applyScan("")
        assertEquals(setOf(11), MixerService.sessions.keys.toSet())
    }

    @Test
    fun `a scan skips a uid no app belongs to`() {
        mixer.applyScan(dump(Triple(10777, "started", 11)))
        assertTrue(MixerService.sessions.isEmpty())
    }

    @Test
    fun `stops by itself after ten silent minutes, not before`() {
        val looper = shadowOf(mixer.handler.looper)
        looper.idleFor(Duration.ofMinutes(9))
        assertFalse(shadowOf(mixer).isStoppedBySelf)
        looper.idleFor(Duration.ofMinutes(2))
        assertTrue(shadowOf(mixer).isStoppedBySelf)
    }

    @Test
    fun `keeps running while music plays or a call is on`() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        shadowOf(am).setIsMusicActive(true)
        shadowOf(mixer.handler.looper).idleFor(Duration.ofMinutes(15))
        shadowOf(am).setIsMusicActive(false)
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        shadowOf(mixer.handler.looper).idleFor(Duration.ofMinutes(15))
        assertFalse(shadowOf(mixer).isStoppedBySelf)
    }

    @Test
    fun `Stop in the notification stops it and Android does not restart it`() {
        assertEquals(Service.START_NOT_STICKY, mixer.onStartCommand(null, 0, 1))
        assertFalse(shadowOf(mixer).isStoppedBySelf)
        mixer.onStartCommand(Intent().setAction(MixerService.ACTION_STOP), 0, 2)
        assertTrue(shadowOf(mixer).isStoppedBySelf)
    }

    @Test
    fun `turning it off clears the sessions but not the saved volumes`() {
        assertTrue(MixerService.running)
        MixerService.setVolume(app, "com.music", 0.3f)
        open(11, "com.music")
        destroy()
        assertFalse(MixerService.running)
        assertTrue(MixerService.sessions.isEmpty())
        assertEquals(0.3f, MixerService.volumeOf(app, "com.music"), 0f)
    }
}

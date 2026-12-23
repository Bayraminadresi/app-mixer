package io.github.bayraminadresi.app_mixer

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAccessibilityService
import java.time.Duration

/** Robolectric has no accessibility connection, so this keeps the service info Android would hold. */
@Implements(AccessibilityService::class)
class ShadowConnectedAccessibilityService : ShadowAccessibilityService() {
    private var info: AccessibilityServiceInfo? = AccessibilityServiceInfo()

    @Implementation
    protected fun getServiceInfo(): AccessibilityServiceInfo? = info

    @Implementation
    protected fun setServiceInfo(value: AccessibilityServiceInfo?) {
        info = value
    }
}

/** The volume keys and the panel they open. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowConnectedAccessibilityService::class])
class VolumeKeyServiceTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private lateinit var keys: VolumeKeyService
    private lateinit var keysController: ServiceController<VolumeKeyService>
    private var mixer: ServiceController<MixerService>? = null

    @Before
    fun setUp() {
        keysController = Robolectric.buildService(VolumeKeyService::class.java).create()
        keys = keysController.get()
        call("onServiceConnected")
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        startMixer()
    }

    @After
    fun tearDown() {
        stopMixer()
        keysController.destroy()
    }

    private fun startMixer() {
        mixer = Robolectric.buildService(MixerService::class.java).create()
        settle()
    }

    private fun stopMixer() {
        mixer?.destroy()
        mixer = null
        settle()
    }

    private fun settle() {
        shadowOf(app.mainLooper).idle()
        mixer?.let { shadowOf(it.get().handler.looper).idle() }
    }

    /** Android calls these; they are protected in AccessibilityService. */
    private fun call(name: String) {
        VolumeKeyService::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(keys)
    }

    private fun key(action: Int, code: Int = KeyEvent.KEYCODE_VOLUME_UP): Boolean {
        val m = VolumeKeyService::class.java.getDeclaredMethod("onKeyEvent", KeyEvent::class.java)
        m.isAccessible = true
        val used = m.invoke(keys, KeyEvent(action, code)) as Boolean
        settle()
        return used
    }

    private fun press(code: Int = KeyEvent.KEYCODE_VOLUME_UP): Boolean {
        val down = key(KeyEvent.ACTION_DOWN, code)
        assertEquals("press and release must go to the same place", down, key(KeyEvent.ACTION_UP, code))
        return down
    }

    private fun play(session: Int, pkg: String) {
        app.sendBroadcast(
            Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, pkg)
        )
        settle()
    }

    private val panel: ViewGroup?
        get() = VolumeKeyService::class.java.getDeclaredField("root").apply { isAccessible = true }.get(keys) as ViewGroup?

    private val musicVolume get() = am.getStreamVolume(AudioManager.STREAM_MUSIC)

    private inline fun <reified T : View> column(i: Int): T {
        val col = panel!!.getChildAt(i) as ViewGroup
        return (0 until col.childCount).map { col.getChildAt(it) }.filterIsInstance<T>().first()
    }

    @Test
    fun `volume keys change the media volume and open the panel`() {
        assertTrue(press())
        assertEquals(6, musicVolume)
        assertNotNull(panel)
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertEquals(5, musicVolume)
    }

    @Test
    fun `other keys are left alone`() {
        assertFalse(press(KeyEvent.KEYCODE_BACK))
        assertNull(panel)
    }

    @Test
    fun `while the mixer is off the keys belong to the phone`() {
        stopMixer()
        assertFalse(press())
        assertEquals(5, musicVolume)
        assertNull(panel)
    }

    @Test
    fun `in a call the keys belong to the phone`() {
        for (mode in listOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_RINGTONE)) {
            am.mode = mode
            assertFalse("mode $mode", press())
        }
        assertEquals(5, musicVolume)
    }

    @Test
    fun `on the lock screen the keys belong to the phone`() {
        shadowOf(app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).setKeyguardLocked(true)
        assertFalse(press())
        assertEquals(5, musicVolume)
    }

    @Test
    fun `with the screen off the keys belong to the phone`() {
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).turnScreenOn(false)
        assertFalse(press())
        assertEquals(5, musicVolume)
    }

    @Test
    fun `the panel has the media slider and one slider for each playing app`() {
        play(11, "com.music")
        play(20, "com.game")
        press()
        assertEquals(3, panel!!.childCount)
    }

    @Test
    fun `the app button mutes and brings the sound back`() {
        play(11, "com.music")
        press()
        column<CircleButton>(1).performClick()
        assertEquals(0f, MixerService.volumeOf(app, "com.music"), 0f)
        column<CircleButton>(1).performClick()
        assertEquals(1f, MixerService.volumeOf(app, "com.music"), 0f)
    }

    @Test
    fun `an app slider shows that app's volume`() {
        MixerService.setVolume(app, "com.music", 1.5f)
        play(11, "com.music")
        press()
        assertEquals(0.75f, column<PillSlider>(1).level, 0.001f)
        assertEquals("150%", column<PillSlider>(1).caption)
    }

    @Test
    fun `the panel goes away after three seconds`() {
        press()
        shadowOf(app.mainLooper).idleFor(Duration.ofMillis(2500))
        assertNotNull(panel)
        shadowOf(app.mainLooper).idleFor(Duration.ofMillis(1000))
        assertNull(panel)
    }

    @Test
    fun `the panel closes when the mixer stops`() {
        press()
        stopMixer()
        assertNull(panel)
    }

    @Test
    fun `asks for the keys only while the mixer is on`() {
        assertEquals(AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS, keys.serviceInfo.flags)
        stopMixer()
        assertEquals(0, keys.serviceInfo.flags)
        assertEquals(0, keys.serviceInfo.eventTypes)
        startMixer()
        assertEquals(AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS, keys.serviceInfo.flags)
    }

    @Test
    fun `knows whether its switch in Accessibility is on`() {
        fun enabled(list: String?): Boolean {
            Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list)
            return VolumeKeyService.isEnabled(app)
        }
        val mine = "${app.packageName}/io.github.bayraminadresi.app_mixer.VolumeKeyService"
        assertFalse(enabled(null))
        assertFalse(enabled("com.other/com.other.VolumeKeyService"))
        assertTrue(enabled(mine))
        assertTrue(enabled("com.other/.Reader:$mine"))
    }
}

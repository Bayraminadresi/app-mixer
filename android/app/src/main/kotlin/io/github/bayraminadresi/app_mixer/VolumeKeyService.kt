package io.github.bayraminadresi.app_mixer

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import kotlin.math.roundToInt

/**
 * Takes over the volume keys (outside calls) and shows a Nothing-style panel:
 * the media slider first, then one slider per app that is playing sound.
 */
class VolumeKeyService : AccessibilityService() {

    companion object {
        private const val HIDE_MS = 3000L

        fun isEnabled(ctx: Context): Boolean {
            val list = Settings.Secure.getString(
                ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return list.split(':').any {
                it.startsWith(ctx.packageName + "/") && it.endsWith("VolumeKeyService")
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var am: AudioManager
    private lateinit var wm: WindowManager
    private var root: View? = null
    private var mediaSlider: PillSlider? = null
    private var ringerButton: CircleButton? = null
    private val appSliders = LinkedHashMap<String, PillSlider>()
    private var shownApps: List<String> = emptyList()
    private val hide = Runnable { hidePanel() }
    private val refresh = object : Runnable {
        override fun run() {
            if (root == null) return
            if (currentApps() != shownApps) build() else syncLevels()
            main.postDelayed(this, 700)
        }
    }

    override fun onServiceConnected() {
        am = getSystemService(AudioManager::class.java)
        wm = getSystemService(WindowManager::class.java)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        hidePanel()
        return super.onUnbind(intent)
    }

    private var consuming = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) consuming = shouldHandle()
        if (!consuming) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0)
            main.post { showPanel() }
        }
        return true
    }

    /** Calls, ringing, screen off and lock screen keep the normal system behaviour. */
    private fun shouldHandle(): Boolean {
        if (am.mode != AudioManager.MODE_NORMAL) return false
        if (!getSystemService(PowerManager::class.java).isInteractive) return false
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        return true
    }

    private fun currentApps(): List<String> {
        if (!MixerService.running) return emptyList()
        val playing = MixerService.sessions.values.filter { it.playing && it.effect != null }
            .map { it.pkg }.toSet()
        // Same stable order as the app's list.
        val order = getSharedPreferences("mixer_order", MODE_PRIVATE).getString("order", "")!!
            .split('\n')
        return playing.sortedBy { p -> order.indexOf(p).let { if (it < 0) Int.MAX_VALUE else it } }
    }

    private fun showPanel() {
        if (root == null) build() else syncLevels()
        main.removeCallbacks(hide)
        main.postDelayed(hide, HIDE_MS)
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, 700)
    }

    private fun keepOpen() {
        main.removeCallbacks(hide)
        main.postDelayed(hide, HIDE_MS)
    }

    private fun hidePanel() {
        main.removeCallbacks(hide)
        main.removeCallbacks(refresh)
        val r = root ?: return
        root = null
        r.animate().alpha(0f).translationX(-r.width * 0.3f).setDuration(160)
            .withEndAction { try { wm.removeView(r) } catch (_: Exception) {} }.start()
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()

    private fun build() {
        val colors = PanelColors(this)
        val apps = currentApps()
        shownApps = apps
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8f), dp(8f), dp(12f), dp(12f))
            clipToPadding = false
            clipChildren = false
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) hidePanel()
                false
            }
        }

        fun column(top: View, slider: PillSlider) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(top, LinearLayout.LayoutParams(dp(57f), dp(57f)))
            addView(slider, LinearLayout.LayoutParams(dp(57f), dp(277f)).apply { topMargin = dp(9f) })
        }

        // Media column: ringer button + media slider, as in the Nothing panel.
        val ringer = CircleButton(this, colors).apply {
            setOnClickListener {
                keepOpen()
                try {
                    am.ringerMode = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL)
                        AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
                } catch (_: SecurityException) {}
                syncLevels()
            }
        }
        ringerButton = ringer
        val media = PillSlider(
            this, colors, getDrawable(R.drawable.ic_music)?.mutate(), showChevron = true, markAt = null,
            onChange = { f ->
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (f * max).roundToInt(), 0)
            },
            onTouch = { keepOpen() },
            onChevron = {
                hidePanel()
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
        )
        mediaSlider = media
        row.addView(column(ringer, media))

        appSliders.clear()
        for (pkg in apps) {
            val icon = CircleButton(this, colors).apply {
                tintIcon = false
                icon = try { packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null }
                setOnClickListener {
                    keepOpen()
                    val v = MixerService.volumeOf(this@VolumeKeyService, pkg)
                    MixerService.setVolume(this@VolumeKeyService, pkg, if (v == 0f) 1f else 0f)
                    syncLevels()
                }
            }
            val s = PillSlider(
                this, colors, null, showChevron = false, markAt = 0.5f,
                onChange = { f ->
                    MixerService.setVolume(this, pkg, f * MixerService.MAX_VOLUME)
                    appSliders[pkg]?.caption = "${(f * MixerService.MAX_VOLUME * 100).roundToInt()}%"
                },
                onTouch = { keepOpen() },
                onChevron = {},
            )
            appSliders[pkg] = s
            row.addView(column(icon, s), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(10f)
            })
        }
        syncLevels()

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = dp(160f)
        }
        val old = root
        root = row
        if (old != null) {
            try { wm.removeView(old) } catch (_: Exception) {}
            wm.addView(row, lp)
        } else {
            row.alpha = 0f
            row.translationX = -dp(40f).toFloat()
            wm.addView(row, lp)
            row.animate().alpha(1f).translationX(0f).setDuration(180).start()
        }
    }

    private fun syncLevels() {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        if (mediaSlider?.dragging != true) mediaSlider?.level = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        ringerButton?.icon = getDrawable(
            when (am.ringerMode) {
                AudioManager.RINGER_MODE_VIBRATE -> R.drawable.ic_vibrate
                AudioManager.RINGER_MODE_SILENT -> R.drawable.ic_vol_off
                else -> R.drawable.ic_vol_up
            }
        )?.mutate()
        for ((pkg, s) in appSliders) {
            if (s.dragging) continue
            val v = MixerService.volumeOf(this, pkg)
            s.level = v / MixerService.MAX_VOLUME
            s.caption = "${(v * 100).roundToInt()}%"
        }
    }
}

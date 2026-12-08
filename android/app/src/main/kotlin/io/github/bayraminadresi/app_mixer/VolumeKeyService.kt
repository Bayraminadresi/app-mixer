package io.github.bayraminadresi.app_mixer

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.ComponentName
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
import android.widget.Space
import kotlin.math.roundToInt

/**
 * Takes over the volume keys (outside calls) and shows a Nothing-style panel.
 * Collapsed: the open app's icon on top, the media slider, then one slider per app playing sound.
 * Expanded (">"): media plus ring, notification, alarm and call volume, like the Nothing panel.
 */
class VolumeKeyService : AccessibilityService() {

    companion object {
        private const val HIDE_MS = 3000L
        private const val HIDE_EXPANDED_MS = 6000L

        private var instance: VolumeKeyService? = null

        /** Called by the mixer when it starts or stops. */
        fun mixerStateChanged() {
            instance?.let { svc -> svc.main.post { svc.applyMode() } }
        }

        fun isEnabled(ctx: Context): Boolean {
            val list = Settings.Secure.getString(
                ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return list.split(':').any {
                it.startsWith(ctx.packageName + "/") && it.endsWith("VolumeKeyService")
            }
        }
    }

    private class StreamDef(val stream: Int, val icon: Int)

    private val extraStreams = listOf(
        StreamDef(AudioManager.STREAM_RING, R.drawable.ic_bell),
        StreamDef(AudioManager.STREAM_NOTIFICATION, R.drawable.ic_message),
        StreamDef(AudioManager.STREAM_ALARM, R.drawable.ic_alarm),
        StreamDef(AudioManager.STREAM_VOICE_CALL, R.drawable.ic_call),
    )

    private val main = Handler(Looper.getMainLooper())
    private lateinit var am: AudioManager
    private lateinit var wm: WindowManager
    private var root: View? = null
    private var expanded = false
    private var foregroundPkg: String? = null
    private var shownForeground: String? = null
    private var mediaSlider: PillSlider? = null
    private var ringerButton: CircleButton? = null
    private val streamSliders = LinkedHashMap<Int, PillSlider>()
    private val appSliders = LinkedHashMap<String, PillSlider>()
    private var shownApps: List<String> = emptyList()
    private val hide = Runnable { hidePanel() }
    private val refresh = object : Runnable {
        override fun run() {
            if (root == null) return
            val dragging = appSliders.values.any { it.dragging } || mediaSlider?.dragging == true
            if (!dragging && !expanded && (currentApps() != shownApps || foregroundPkg != shownForeground)) build()
            else syncLevels()
            main.postDelayed(this, 700)
        }
    }

    override fun onServiceConnected() {
        am = getSystemService(AudioManager::class.java)
        wm = getSystemService(WindowManager::class.java)
        instance = this
        applyMode()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * While the mixer is off the service sleeps: no key filtering, no window events,
     * so the volume keys open the normal Nothing panel and nothing runs in the background.
     */
    private fun applyMode() {
        val on = MixerService.running
        val info = serviceInfo ?: return
        info.flags = if (on) AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS else 0
        info.eventTypes = if (on) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED else 0
        serviceInfo = info
        if (!on) {
            hidePanel()
            foregroundPkg = null
        }
    }

    /** Remembers the app in front, using only window-change events (no screen content). */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") return
        val isActivity = try {
            packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true
        } catch (_: Exception) { false }
        if (isActivity) foregroundPkg = pkg
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        hidePanel()
        return super.onUnbind(intent)
    }

    private var consuming = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (!MixerService.running) return false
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

    /** Playing apps, the open app first, then the app list's stable order. */
    private fun currentApps(): List<String> {
        if (!MixerService.running) return emptyList()
        val playing = MixerService.sessions.values.filter { it.playing && it.effect != null }
            .map { it.pkg }.toSet()
        val order = getSharedPreferences("mixer_order", MODE_PRIVATE).getString("order", "")!!
            .split('\n')
        return playing.sortedWith(compareBy<String> { if (it == foregroundPkg) 0 else 1 }
            .thenBy { p -> order.indexOf(p).let { if (it < 0) Int.MAX_VALUE else it } })
    }

    private fun showPanel() {
        if (root == null) { expanded = false; build() } else syncLevels()
        keepOpen()
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, 700)
    }

    private fun keepOpen() {
        main.removeCallbacks(hide)
        main.postDelayed(hide, if (expanded) HIDE_EXPANDED_MS else HIDE_MS)
    }

    private fun hidePanel() {
        main.removeCallbacks(hide)
        main.removeCallbacks(refresh)
        val r = root ?: return
        root = null
        r.animate().alpha(0f).translationX(-r.width * 0.3f).setDuration(160)
            .withEndAction { try { wm.removeView(r) } catch (_: Exception) {} }.start()
    }

    private fun pct(v: Float): String {
        val n = (v * 100).roundToInt()
        return if (MixerService.isTurkish(this)) "%$n" else "$n%"
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()

    private fun appIcon(pkg: String?) =
        pkg?.let { try { packageManager.getApplicationIcon(it) } catch (_: Exception) { null } }

    private fun toggleMute(pkg: String) {
        val v = MixerService.volumeOf(this, pkg)
        MixerService.setVolume(this, pkg, if (v == 0f) 1f else 0f)
        syncLevels()
    }

    private fun setStream(stream: Int, f: Float) {
        val min = if (stream == AudioManager.STREAM_VOICE_CALL || stream == AudioManager.STREAM_ALARM)
            am.getStreamMinVolume(stream) else 0
        val max = am.getStreamMaxVolume(stream)
        try {
            am.setStreamVolume(stream, maxOf(min, (f * max).roundToInt()), 0)
        } catch (_: SecurityException) {
            // Do Not Disturb can forbid changing ring/notification volume.
        }
    }

    private fun build() {
        val colors = PanelColors(this)
        // Nothing's size on a tall screen; shorter sliders when the phone is turned sideways.
        val screenDp = resources.configuration.screenHeightDp.toFloat()
        val topDp = if (screenDp < 600f) 8f else 160f
        val pillDp = (screenDp - topDp - 57f * 2 - 18f - 40f).coerceIn(120f, 277f)
        val apps = if (expanded) emptyList() else currentApps()
        shownApps = if (expanded) shownApps else apps
        shownForeground = foregroundPkg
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

        fun column(top: View?, slider: PillSlider, bottom: View? = null) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(top ?: Space(context), LinearLayout.LayoutParams(dp(57f), dp(57f)))
            addView(slider, LinearLayout.LayoutParams(dp(57f), dp(pillDp)).apply { topMargin = dp(9f) })
            if (bottom != null) {
                addView(bottom, LinearLayout.LayoutParams(dp(57f), dp(57f)).apply { topMargin = dp(9f) })
            }
        }
        fun addColumn(col: View, first: Boolean = false) = row.addView(
            col,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { if (!first) leftMargin = dp(10f) }
        )

        // Top of the panel: the app that is open right now. Tap mutes it if it plays sound.
        val fg = foregroundPkg
        val top = CircleButton(this, colors).apply {
            tintIcon = false
            icon = appIcon(fg) ?: getDrawable(R.drawable.ic_vol_up)?.mutate().also { tintIcon = true }
            setOnClickListener {
                keepOpen()
                if (fg != null && MixerService.sessions.values.any { it.pkg == fg && it.effect != null }) toggleMute(fg)
            }
        }
        val media = PillSlider(
            this, colors, getDrawable(R.drawable.ic_music)?.mutate(), showChevron = true, markAt = null,
            onChange = { f -> setStream(AudioManager.STREAM_MUSIC, f) },
            onTouch = { keepOpen() },
            onChevron = {
                expanded = !expanded
                build()
                keepOpen()
            },
        ).apply { chevronFlipped = expanded }
        mediaSlider = media
        val settings = CircleButton(this, colors).apply {
            icon = getDrawable(R.drawable.ic_tune)?.mutate()
            setOnClickListener {
                hidePanel()
                startActivity(
                    Intent(this@VolumeKeyService, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            }
        }
        addColumn(column(top, media, settings), first = true)

        streamSliders.clear()
        ringerButton = null
        appSliders.clear()
        if (expanded) {
            for (def in extraStreams) {
                val s = PillSlider(
                    this, colors, getDrawable(def.icon)?.mutate(), showChevron = false, markAt = null,
                    onChange = { f -> setStream(def.stream, f) },
                    onTouch = { keepOpen() },
                    onChevron = {},
                )
                streamSliders[def.stream] = s
                // Ringer mode (sound / vibrate) sits above the ring slider.
                val head = if (def.stream == AudioManager.STREAM_RING) CircleButton(this, colors).apply {
                    setOnClickListener {
                        keepOpen()
                        try {
                            am.ringerMode = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL)
                                AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
                        } catch (_: SecurityException) {}
                        syncLevels()
                    }
                }.also { ringerButton = it } else null
                addColumn(column(head, s))
            }
        } else {
            for (pkg in apps) {
                val icon = CircleButton(this, colors).apply {
                    tintIcon = false
                    icon = appIcon(pkg)
                    setOnClickListener { keepOpen(); toggleMute(pkg) }
                }
                val s = PillSlider(
                    this, colors, null, showChevron = false, markAt = 0.5f,
                    onChange = { f ->
                        MixerService.setVolume(this, pkg, f * MixerService.MAX_VOLUME)
                        appSliders[pkg]?.caption = pct(f * MixerService.MAX_VOLUME)
                    },
                    onTouch = { keepOpen() },
                    onChevron = {},
                )
                appSliders[pkg] = s
                addColumn(column(icon, s))
            }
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
            y = dp(topDp)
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

    private fun level(stream: Int): Float {
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        return am.getStreamVolume(stream).toFloat() / max
    }

    private fun syncLevels() {
        mediaSlider?.let { if (!it.dragging) it.level = level(AudioManager.STREAM_MUSIC) }
        for ((stream, s) in streamSliders) if (!s.dragging) s.level = level(stream)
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
            s.caption = pct(v)
        }
    }
}

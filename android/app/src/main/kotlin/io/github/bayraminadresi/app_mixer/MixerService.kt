package io.github.bayraminadresi.app_mixer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log10
import kotlin.math.max

/**
 * Keeps a DynamicsProcessing effect on every audio session of other apps and sets its
 * input gain from the per-app volume. Sessions come from two sources:
 *  - ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION broadcasts (music players; no setup needed)
 *  - `dumpsys audio` (every app; needs android.permission.DUMP granted once over USB adb)
 */
class MixerService : Service() {

    data class Session(val id: Int, val pkg: String, val fromBroadcast: Boolean, var playing: Boolean, val effect: DynamicsProcessing?)

    companion object {
        private const val TAG = "AppMixer"
        private const val CHANNEL = "mixer"
        private const val PREFS = "mixer_volumes"
        private const val POLL_MS = 1500L
        const val MAX_VOLUME = 2.0f

        @Volatile var running = false
            private set
        val sessions = ConcurrentHashMap<Int, Session>()
        @Volatile var lastError: String? = null

        fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun volumeOf(ctx: Context, pkg: String) = prefs(ctx).getFloat(pkg, 1f)

        fun hasDump(ctx: Context) =
            ctx.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED

        fun setVolume(ctx: Context, pkg: String, value: Float) {
            val v = value.coerceIn(0f, MAX_VOLUME)
            prefs(ctx).edit().putFloat(pkg, v).apply()
            sessions.values.filter { it.pkg == pkg }.forEach { applyGain(it.effect, v) }
        }

        fun gainDb(v: Float): Float = if (v <= 0.001f) -90f else max(-90f, 20f * log10(v))

        fun applyGain(effect: DynamicsProcessing?, v: Float) {
            if (effect == null) return
            try {
                effect.setInputGainAllChannelsTo(gainDb(v))
                effect.enabled = true
            } catch (e: Exception) {
                Log.w(TAG, "applyGain", e)
            }
        }
    }

    private lateinit var worker: HandlerThread
    private lateinit var handler: Handler

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: return
            if (id == 0 || pkg == packageName) return
            when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION ->
                    handler.post { attach(id, pkg, fromBroadcast = true, playing = true) }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION ->
                    handler.post { detach(id) }
            }
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (hasDump(this@MixerService)) scanDumpsys()
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        worker = HandlerThread("mixer").also { it.start() }
        handler = Handler(worker.looper)
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(receiver, filter)
        running = true
        handler.post(poll)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        handler.removeCallbacksAndMessages(null)
        handler.post {
            sessions.keys.toList().forEach { detach(it) }
            worker.quitSafely()
        }
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "App Mixer", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val tr = resources.configuration.locales[0].language == "tr"
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_mixer)
            .setContentTitle(if (tr) "Ses mikseri açık" else "App Mixer is on")
            .setContentText(if (tr) "Uygulama sesleri ayrı ayrı ayarlanıyor" else "Per-app volumes are applied")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    private fun attach(id: Int, pkg: String, fromBroadcast: Boolean, playing: Boolean) {
        val existing = sessions[id]
        if (existing != null) {
            existing.playing = playing
            return
        }
        val effect = try {
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                false, 0, false, 0, false, 0, true
            ).build()
            DynamicsProcessing(1000, id, cfg).also { dp ->
                // Limiter keeps boosted (>100%) audio from clipping.
                dp.setLimiterAllChannelsTo(
                    DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f)
                )
            }
        } catch (e: Exception) {
            lastError = "$pkg: ${e.message}"
            Log.w(TAG, "attach $pkg/$id", e)
            null
        }
        val s = Session(id, pkg, fromBroadcast, playing, effect)
        sessions[id] = s
        applyGain(effect, volumeOf(this, pkg))
    }

    private fun detach(id: Int) {
        val s = sessions.remove(id) ?: return
        try { s.effect?.release() } catch (_: Exception) {}
    }

    // Line example: "AudioPlaybackConfiguration piid:39 ... u/pid:10209/2838 state:started ... sessionId:31921 ..."
    private val lineRe = Regex("""u/pid:(\d+)/\d+\s+state:(\w+).*?sessionId:(\d+)""")

    private fun scanDumpsys() {
        val text = try {
            val p = ProcessBuilder("dumpsys", "audio").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out
        } catch (e: Exception) {
            lastError = "dumpsys: ${e.message}"
            return
        }
        val myUid = applicationInfo.uid
        val seen = HashMap<Int, Pair<String, Boolean>>()
        for (line in text.lineSequence()) {
            if (!line.contains("AudioPlaybackConfiguration")) continue
            val m = lineRe.find(line) ?: continue
            val uid = m.groupValues[1].toInt()
            val state = m.groupValues[2]
            val id = m.groupValues[3].toInt()
            if (id == 0 || uid < 10000 || uid == myUid || state == "released") continue
            val pkg = packageManager.getPackagesForUid(uid)?.firstOrNull() ?: continue
            val playing = state == "started"
            val prev = seen[id]
            seen[id] = pkg to (playing || prev?.second == true)
        }
        for ((id, v) in seen) attach(id, v.first, fromBroadcast = false, playing = v.second)
        // Sessions that disappeared from the dump are gone, unless a player announced them.
        for (s in sessions.values.toList()) {
            if (!s.fromBroadcast && !seen.containsKey(s.id)) detach(s.id)
        }
    }
}

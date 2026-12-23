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
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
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
        /** Safety re-scan; real scans are triggered by Android's playback-change callback. */
        private const val POLL_MS = 10_000L
        /** The mixer turns itself off after this long with no app playing sound. */
        const val IDLE_STOP_MS = 10 * 60_000L
        const val ACTION_STOP = "io.github.bayraminadresi.app_mixer.STOP"
        const val MAX_VOLUME = 2.0f

        @Volatile var running = false
            private set
        val sessions = ConcurrentHashMap<Int, Session>()
        @Volatile var lastError: String? = null

        fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun volumeOf(ctx: Context, pkg: String) = prefs(ctx).getFloat(pkg, 1f)

        /** App language chosen in the app (stored by Flutter's shared_preferences), else the phone's. */
        fun isTurkish(ctx: Context): Boolean {
            val lang = ctx.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
                .getString("flutter.lang", null)
            return (lang ?: ctx.resources.configuration.locales[0].language) == "tr"
        }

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

        /** One audio session in the output of `dumpsys audio`. */
        internal data class Playback(val uid: Int, val playing: Boolean)

        // Line example: "AudioPlaybackConfiguration piid:39 ... u/pid:10209/2838 state:started ... sessionId:31921 ..."
        private val lineRe = Regex("""u/pid:(\d+)/\d+\s+state:(\w+).*?sessionId:(\d+)""")

        /** Sessions of other apps by id. System sounds, released players and [myUid] are left out. */
        internal fun parseDumpsys(text: String, myUid: Int): Map<Int, Playback> {
            val seen = HashMap<Int, Playback>()
            for (line in text.lineSequence()) {
                if (!line.contains("AudioPlaybackConfiguration")) continue
                val m = lineRe.find(line) ?: continue
                val uid = m.groupValues[1].toInt()
                val state = m.groupValues[2]
                val id = m.groupValues[3].toInt()
                if (id == 0 || uid < 10000 || uid == myUid || state == "released") continue
                seen[id] = Playback(uid, state == "started" || seen[id]?.playing == true)
            }
            return seen
        }
    }

    private lateinit var worker: HandlerThread
    internal lateinit var handler: Handler
        private set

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

    // Time since boot, so changing the phone's clock cannot stop the mixer early or keep it on.
    private var lastSound = SystemClock.elapsedRealtime()

    private val poll = object : Runnable {
        override fun run() {
            if (hasDump(this@MixerService)) scanDumpsys()
            val am = getSystemService(AudioManager::class.java)
            if (am.isMusicActive || am.mode != AudioManager.MODE_NORMAL || sessions.values.any { it.playing && !it.fromBroadcast }) {
                lastSound = SystemClock.elapsedRealtime()
            }
            if (SystemClock.elapsedRealtime() - lastSound > IDLE_STOP_MS) {
                Log.i(TAG, "idle, stopping")
                stopSelf()
                return
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    private val scanNow = Runnable { if (hasDump(this@MixerService)) scanDumpsys() }

    // Fires whenever any app starts, pauses or stops playing: scan only then, not on a fast timer.
    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            handler.removeCallbacks(scanNow)
            handler.postDelayed(scanNow, 250)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lastError = null
        startAsForeground()
        worker = HandlerThread("mixer").also { it.start() }
        handler = Handler(worker.looper)
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(receiver, filter)
        getSystemService(AudioManager::class.java).registerAudioPlaybackCallback(playbackCallback, handler)
        running = true
        handler.post(poll)
        VolumeKeyService.mixerStateChanged()
    }

    // Not sticky: if Android stops the mixer it stays off until the user turns it on again.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        VolumeKeyService.mixerStateChanged()
        try { getSystemService(AudioManager::class.java).unregisterAudioPlaybackCallback(playbackCallback) } catch (_: Exception) {}
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        handler.removeCallbacksAndMessages(null)
        // Take this run's sessions now, so a quick restart cannot have its new sessions released.
        val old = sessions.values.toList()
        sessions.clear()
        handler.post {
            old.forEach { try { it.effect?.release() } catch (_: Exception) {} }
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
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MixerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val tr = isTurkish(this)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_mixer)
            .setContentTitle(if (tr) "App Mixer açık" else "App Mixer is on")
            .setContentText(
                if (tr) "10 dakika ses olmazsa kendini kapatır" else "Turns itself off after 10 minutes of silence"
            )
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, if (tr) "Durdur" else "Stop", stop).build())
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
        applyScan(text)
    }

    /** Brings [sessions] in line with a fresh `dumpsys audio` output. */
    internal fun applyScan(text: String) {
        val seen = HashMap<Int, Pair<String, Boolean>>()
        for ((id, p) in parseDumpsys(text, applicationInfo.uid)) {
            val pkg = packageManager.getPackagesForUid(p.uid)?.firstOrNull() ?: continue
            seen[id] = pkg to p.playing
        }
        for ((id, v) in seen) attach(id, v.first, fromBroadcast = false, playing = v.second)
        // Sessions that disappeared from the dump are gone, unless a player announced them.
        for (s in sessions.values.toList()) {
            if (!s.fromBroadcast && !seen.containsKey(s.id)) detach(s.id)
        }
    }
}

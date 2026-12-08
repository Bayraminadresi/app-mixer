package io.github.bayraminadresi.app_mixer

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayOutputStream

class MainActivity : FlutterActivity() {

    private val iconCache = HashMap<String, ByteArray?>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "app_mixer/control")
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "status" -> result.success(
                        mapOf(
                            "running" to MixerService.running,
                            "dump" to MixerService.hasDump(this),
                            "package" to packageName,
                            "error" to MixerService.lastError,
                            "earpiece" to earpiece(),
                            "panel" to VolumeKeyService.isEnabled(this),
                        )
                    )
                    "start" -> {
                        startForegroundService(Intent(this, MixerService::class.java))
                        result.success(true)
                    }
                    "stop" -> {
                        stopService(Intent(this, MixerService::class.java))
                        result.success(true)
                    }
                    "apps" -> result.success(apps())
                    "version" -> result.success(
                        packageManager.getPackageInfo(packageName, 0).versionName
                    )
                    "openUrl" -> {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(call.argument<String>("url"))))
                        } catch (_: Exception) {}
                        result.success(true)
                    }
                    "openAccessibility" -> {
                        openAccessibility()
                        result.success(true)
                    }
                    "setVolume" -> {
                        val pkg = call.argument<String>("pkg")!!
                        val v = call.argument<Double>("value")!!.toFloat()
                        MixerService.setVolume(this, pkg, v)
                        result.success(true)
                    }
                    "forget" -> {
                        val pkg = call.argument<String>("pkg")!!
                        MixerService.prefs(this).edit().remove(pkg).apply()
                        MixerService.setVolume(this, pkg, 1f)
                        MixerService.prefs(this).edit().remove(pkg).apply()
                        result.success(true)
                    }
                    "icon" -> result.success(icon(call.argument<String>("pkg")!!))
                    else -> result.notImplemented()
                }
            }
    }

    /** True when a call/meeting app has put audio in communication mode and routed it to the earpiece. */
    private fun earpiece(): Boolean {
        val am = getSystemService(AudioManager::class.java)
        val inCall = am.mode == AudioManager.MODE_IN_COMMUNICATION || am.mode == AudioManager.MODE_IN_CALL
        if (!inCall || Build.VERSION.SDK_INT < 31) return false
        return am.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
    }

    // Apps keep the place they first appeared in, so rows never jump around.
    private fun stableOrder(pkgs: Collection<String>): List<String> {
        val p = getSharedPreferences("mixer_order", MODE_PRIVATE)
        val order = p.getString("order", "")!!.split('\n').filter { it.isNotEmpty() }.toMutableList()
        val added = pkgs.filter { it !in order }
        if (added.isNotEmpty()) {
            order += added
            p.edit().putString("order", order.joinToString("\n")).apply()
        }
        return order.filter { it in pkgs }
    }

    /** Straight to this app's switch where Android allows it, else the Accessibility list. */
    private fun openAccessibility() {
        val component = ComponentName(this, VolumeKeyService::class.java).flattenToString()
        val details = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .putExtra(Intent.EXTRA_COMPONENT_NAME, component)
        try {
            startActivity(details)
        } catch (_: Exception) {
            // Highlights this app's row in the list where Settings supports it.
            startActivity(
                Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .putExtra(":settings:fragment_args_key", component)
                    .putExtra(":settings:show_fragment_args", android.os.Bundle().apply {
                        putString(":settings:fragment_args_key", component)
                    })
            )
        }
    }

    private fun apps(): List<Map<String, Any?>> {
        val byPkg = MixerService.sessions.values.groupBy { it.pkg }
        val saved = MixerService.prefs(this).all.keys
        return stableOrder((byPkg.keys + saved).toSet()).map { pkg ->
            val list = byPkg[pkg].orEmpty()
            mapOf(
                "pkg" to pkg,
                "label" to label(pkg),
                "volume" to MixerService.volumeOf(this, pkg).toDouble(),
                "active" to list.isNotEmpty(),
                "playing" to list.any { it.playing },
                "controlled" to list.any { it.effect != null },
            )
        }
    }

    private fun label(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    private fun icon(pkg: String): ByteArray? = iconCache.getOrPut(pkg) {
        try {
            val d = packageManager.getApplicationIcon(pkg)
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, size, size)
            d.draw(Canvas(bmp))
            ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } catch (_: Exception) {
            null
        }
    }
}

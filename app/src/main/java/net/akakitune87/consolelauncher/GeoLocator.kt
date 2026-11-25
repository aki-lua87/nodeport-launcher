package net.akakitune87.consolelauncher

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject

/**
 * 位置情報の 1 回取得（↑ GEO ノードに入った時・RESCAN・登録時のみ呼ばれる）。
 * 常時監視やバックグラウンド取得はしない。結果は "location" イベントで JS へ返す。
 */
class GeoLocator(private val act: HomeActivity) {

    companion object {
        const val REQ_LOCATION = 4201
        private const val TIMEOUT_MS = 12_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private var waitingPermission = false
    private var busy = false

    fun fetch() = main.post {
        if (!hasPermission()) {
            waitingPermission = true
            act.requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQ_LOCATION
            )
            return@post
        }
        fetchNow()
    }

    fun onPermissionResult(granted: Boolean) {
        if (!waitingPermission) return
        waitingPermission = false
        if (granted) fetchNow() else emitError("denied")
    }

    private fun hasPermission() =
        act.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            act.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun fetchNow() {
        if (busy) return
        val lm = act.getSystemService(LocationManager::class.java)
        if (!lm.isLocationEnabled) { emitError("disabled"); return }

        val provider = when {
            Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> LocationManager.GPS_PROVIDER
        }
        busy = true
        act.emit("location", JSONObject().put("state", "locating"))
        var done = false
        val timeout = Runnable {
            if (done) return@Runnable
            done = true; busy = false
            val last = lastKnown(lm)
            if (last != null) emitLocation(last, stale = true) else emitError("timeout")
        }
        main.postDelayed(timeout, TIMEOUT_MS)
        try {
            val consumer = java.util.function.Consumer<Location?> { loc ->
                if (done) return@Consumer
                done = true; busy = false
                main.removeCallbacks(timeout)
                val l = loc ?: lastKnown(lm)
                if (l != null) emitLocation(l, stale = loc == null) else emitError("unavailable")
            }
            if (Build.VERSION.SDK_INT >= 31) {
                // 半径 100m でも使えるよう高精度で 1 回だけ測る
                val req = android.location.LocationRequest.Builder(0L)
                    .setQuality(android.location.LocationRequest.QUALITY_HIGH_ACCURACY)
                    .setDurationMillis(TIMEOUT_MS)
                    .build()
                lm.getCurrentLocation(provider, req, null, act.mainExecutor, consumer)
            } else {
                lm.getCurrentLocation(provider, null, act.mainExecutor, consumer)
            }
        } catch (e: Exception) {
            done = true; busy = false
            main.removeCallbacks(timeout)
            emitError("error: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(lm: LocationManager): Location? =
        lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }

    private fun emitLocation(l: Location, stale: Boolean) {
        act.emit("location", JSONObject()
            .put("state", "ok")
            .put("lat", l.latitude).put("lng", l.longitude)
            .put("acc", if (l.hasAccuracy()) l.accuracy.toDouble() else -1.0)
            .put("time", l.time)
            .put("provider", l.provider ?: "")
            .put("stale", stale))
    }

    private fun emitError(reason: String) {
        act.emit("location", JSONObject().put("state", "error").put("error", reason))
    }
}

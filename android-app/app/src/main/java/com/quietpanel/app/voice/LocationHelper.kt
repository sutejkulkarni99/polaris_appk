package com.quietpanel.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.quietpanel.app.data.PanelPrefs
import java.util.Locale

/**
 * Location without Google services.
 *  - Fixed position (wall panel): set once in setup (best GPS fix or an address); sensors are not used afterwards.
 *  - Follow device: only fixes with good accuracy (<= 60 m) replace the stored one; poor fixes are ignored
 *    unless the stored fix is older than 2 hours.
 * Coordinates are rounded to ~10 m and only sent to Polaris.
 */
class LocationHelper(private val context: Context, private val prefs: PanelPrefs) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val main = Handler(Looper.getMainLooper())
    private var lastStoredMs = 0L

    var onLocationUpdated: (() -> Unit)? = null

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    fun hasPermission(): Boolean = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun storeFixed(lat: Double, lon: Double, acc: Float, label: String) {
        val prevLat = prefs.lastLat.toDoubleOrNull()
        val prevLon = prefs.lastLon.toDoubleOrNull()
        val dist = if (prevLat != null && prevLon != null) distanceMeters(prevLat, prevLon, lat, lon) else Double.MAX_VALUE

        val latStr = String.format(Locale.US, "%.5f", lat)
        val lonStr = String.format(Locale.US, "%.5f", lon)
        prefs.lastLat = latStr
        prefs.lastLon = lonStr
        prefs.standaloneLat = latStr
        prefs.standaloneLon = lonStr
        prefs.lastAcc = acc
        prefs.posLabel = label

        if (dist > 400.0) prefs.cachedGeoCity = ""
        if (dist > 200.0) main.post { onLocationUpdated?.invoke() }
    }

    private fun accept(loc: Location?) {
        if (loc == null) return
        val acc = if (loc.hasAccuracy()) loc.accuracy else 999f
        val needsBootstrap = prefs.fixedPosition && (prefs.lastLat.isBlank() || prefs.lastLon.isBlank())
        if (prefs.fixedPosition && !needsBootstrap) return
        if (needsBootstrap && acc > 100f) return

        val stale = System.currentTimeMillis() - lastStoredMs > 2 * 3600_000L
        if (needsBootstrap || acc <= 60f || prefs.lastLat.isBlank() || (stale && acc <= 500f)) {
            val prevLat = prefs.lastLat.toDoubleOrNull()
            val prevLon = prefs.lastLon.toDoubleOrNull()
            val dist = if (prevLat != null && prevLon != null) {
                distanceMeters(prevLat, prevLon, loc.latitude, loc.longitude)
            } else Double.MAX_VALUE

            val latStr = String.format(Locale.US, "%.4f", loc.latitude)
            val lonStr = String.format(Locale.US, "%.4f", loc.longitude)
            prefs.lastLat = latStr
            prefs.lastLon = lonStr
            prefs.standaloneLat = latStr
            prefs.standaloneLon = lonStr
            prefs.lastAcc = acc
            lastStoredMs = System.currentTimeMillis()

            if (dist > 400.0) prefs.cachedGeoCity = ""
            if (dist > 200.0) main.post { onLocationUpdated?.invoke() }
        }
    }

    /** Periodic refresh (follow-device mode, or initial bootstrap if panel has no coords yet). */
    @SuppressLint("MissingPermission")
    fun refresh() {
        val needsBootstrap = prefs.fixedPosition && (prefs.lastLat.isBlank() || prefs.lastLon.isBlank())
        if (!prefs.useLocation || (!needsBootstrap && prefs.fixedPosition) || !hasPermission() || lm == null) return
        try {
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            providers.mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
                .filter { System.currentTimeMillis() - it.time < 30 * 60_000L }
                .minByOrNull { if (it.hasAccuracy()) it.accuracy else 999f }
                ?.let { accept(it) }
            bestFix(25_000L, { _ -> }) { loc -> accept(loc) }
        } catch (_: Exception) {
        }
    }

    /**
     * Listen to GPS + network for up to [timeoutMs]; reports progress and finishes early at <= 12 m accuracy.
     * Calls [done] with the most accurate fix (or null).
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun bestFix(timeoutMs: Long, progress: (Location) -> Unit, done: (Location?) -> Unit) {
        val mgr = lm
        if (mgr == null || !hasPermission()) { done(null); return }
        var best: Location? = null
        var finished = false
        val listeners = mutableListOf<LocationListener>()
        fun finish() {
            if (finished) return
            finished = true
            listeners.forEach { try { mgr.removeUpdates(it) } catch (_: Exception) {} }
            done(best)
        }
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val b = best
                if (b == null || (location.hasAccuracy() && location.accuracy < (if (b.hasAccuracy()) b.accuracy else 999f))) best = location
                best?.let { progress(it) }
                if ((best?.accuracy ?: 999f) <= 12f) main.post { finish() }
            }
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        listeners.add(l)
        var any = false
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (mgr.isProviderEnabled(p)) { mgr.requestLocationUpdates(p, 1000L, 0f, l, Looper.getMainLooper()); any = true }
            } catch (_: Exception) {}
        }
        if (!any) { finish(); return }
        main.postDelayed({ finish() }, timeoutMs)
    }

    companion object {
        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dy = (lat2 - lat1) * 111320.0
            val dx = (lon2 - lon1) * 111320.0 * kotlin.math.cos(Math.toRadians(lat1))
            return kotlin.math.hypot(dx, dy)
        }
    }
}

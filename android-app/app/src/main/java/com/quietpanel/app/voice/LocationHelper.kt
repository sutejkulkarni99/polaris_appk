package com.quietpanel.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.quietpanel.app.data.PanelPrefs
import java.util.Locale

/** Coarse location (network provider, no Google services), rounded to ~1 km, stored in prefs. */
class LocationHelper(private val context: Context, private val prefs: PanelPrefs) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun store(loc: Location?) {
        if (loc == null) return
        prefs.lastLat = String.format(Locale.US, "%.2f", loc.latitude)
        prefs.lastLon = String.format(Locale.US, "%.2f", loc.longitude)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun refresh() {
        if (!prefs.useLocation || !hasPermission() || lm == null) return
        try {
            val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
            val last = providers.mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
                .maxByOrNull { it.time }
            store(last)
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, object : LocationListener {
                    override fun onLocationChanged(location: Location) { store(location) }
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }, Looper.getMainLooper())
            }
        } catch (_: Exception) {
        }
    }
}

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

/** Device location (network/GPS, no Google services), rounded to ~10 m, stored in prefs. Sent only to Polaris. */
class LocationHelper(private val context: Context, private val prefs: PanelPrefs) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    fun hasPermission(): Boolean = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    private val fine: Boolean get() = granted(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun store(loc: Location?) {
        if (loc == null) return
        prefs.lastLat = String.format(Locale.US, "%.4f", loc.latitude)
        prefs.lastLon = String.format(Locale.US, "%.4f", loc.longitude)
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
            val provider = when {
                fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) && (last == null || (last.accuracy > 100f)) -> LocationManager.GPS_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> null
            }
            if (provider != null) {
                lm.requestSingleUpdate(provider, object : LocationListener {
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

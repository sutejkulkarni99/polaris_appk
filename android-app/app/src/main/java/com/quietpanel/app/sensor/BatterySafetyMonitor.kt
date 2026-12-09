package com.quietpanel.app.sensor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

class BatterySafetyMonitor(
    private val context: Context,
    private val onBatteryChanged: (BatteryState) -> Unit
) {

    data class BatteryState(
        val levelPct: Int = 100,
        val tempC: Float = 25.0f,
        val voltageMv: Int = 0,
        val isPlugged: Boolean = false
    )

    var latestState: BatteryState = BatteryState()
        private set

    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else latestState.levelPct
            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 250)
            val tempC = tempTenths / 10f
            val volt = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0

            latestState = BatteryState(
                levelPct = pct,
                tempC = tempC,
                voltageMv = volt,
                isPlugged = plugged
            )
            onBatteryChanged(latestState)
        }
    }

    fun start() {
        if (!registered) {
            val sticky = context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (sticky != null) receiver.onReceive(context, sticky)
            registered = true
        }
    }

    fun stop() {
        if (registered) {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
            registered = false
        }
    }
}

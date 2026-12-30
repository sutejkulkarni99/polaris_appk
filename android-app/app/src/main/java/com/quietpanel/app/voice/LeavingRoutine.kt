package com.quietpanel.app.voice

import android.os.Handler
import android.os.Looper
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import java.util.Locale

class LeavingRoutine(
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val onChanged: () -> Unit,
    private val onNotice: (String, String) -> Unit,
    private val onAllOffResult: (ok: Boolean, count: Int, err: String?) -> Unit = { _, _, _ -> }
) {
    private val main = Handler(Looper.getMainLooper())
    private var firing = false

    val isActive: Boolean get() = prefs.leaveLightsAtMs > System.currentTimeMillis()
    val isFiring: Boolean get() = firing

    fun start(delaySec: Int) {
        val safeSec = delaySec.coerceAtLeast(1)
        firing = false
        prefs.leaveLightsAtMs = System.currentTimeMillis() + safeSec * 1000L
        onChanged()
    }

    fun cancel(silent: Boolean = false) {
        firing = false
        prefs.leaveLightsAtMs = 0L
        onChanged()
        if (!silent) onNotice("Leaving", "Lights stay on.")
    }

    fun leaveNow() {
        if (firing) return
        prefs.leaveLightsAtMs = 0L
        onChanged()
        executeAllOff()
    }

    fun tick() {
        val target = prefs.leaveLightsAtMs
        if (target != 0L && System.currentTimeMillis() >= target && !firing) {
            prefs.leaveLightsAtMs = 0L
            onChanged()
            executeAllOff()
        }
    }

    private fun executeAllOff() {
        if (firing) return
        firing = true
        repository.allLightsOffAsync { ok, count, err ->
            main.post {
                firing = false
                if (!ok) {
                    onNotice("Leaving", err ?: "Couldn't turn lights off")
                } else {
                    onNotice("Leaving", "Lights off ($count).")
                }
                onAllOffResult(ok, count, err)
                onChanged()
            }
        }
    }

    fun remainingSeconds(): Int? {
        val remMs = prefs.leaveLightsAtMs - System.currentTimeMillis()
        if (remMs <= 0L) return null
        return ((remMs + 999L) / 1000L).toInt().coerceAtLeast(1)
    }

    fun formattedCountdown(): String? {
        val remSec = remainingSeconds() ?: return null
        val mins = remSec / 60
        val secs = remSec % 60
        return String.format(Locale.US, "%d:%02d", mins, secs)
    }

    fun label(): String? {
        val remSec = remainingSeconds() ?: return null
        return if (remSec < 60) {
            "Lights off in $remSec s · tap to cancel"
        } else {
            val remMin = (remSec + 59) / 60
            "Lights off in $remMin min · tap to cancel"
        }
    }
}

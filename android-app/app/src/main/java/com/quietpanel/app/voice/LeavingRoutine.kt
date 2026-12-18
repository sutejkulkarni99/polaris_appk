package com.quietpanel.app.voice

import android.os.Handler
import android.os.Looper
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository

class LeavingRoutine(
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val onChanged: () -> Unit,
    private val onNotice: (String, String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())

    val isActive: Boolean get() = prefs.leaveLightsAtMs > System.currentTimeMillis()

    fun start(delaySec: Int) {
        val safeSec = delaySec.coerceAtLeast(1)
        prefs.leaveLightsAtMs = System.currentTimeMillis() + safeSec * 1000L
        onChanged()
    }

    fun cancel(silent: Boolean = false) {
        prefs.leaveLightsAtMs = 0L
        onChanged()
        if (!silent) onNotice("Leaving", "Lights stay on.")
    }

    fun tick() {
        val target = prefs.leaveLightsAtMs
        if (target != 0L && System.currentTimeMillis() >= target) {
            prefs.leaveLightsAtMs = 0L
            repository.allLightsOffAsync { ok, count, err ->
                main.post {
                    onNotice(
                        "Leaving",
                        if (ok) "Lights off ($count)." else "Couldn't turn lights off: ${err ?: "error"}"
                    )
                    onChanged()
                }
            }
        }
    }

    fun label(): String? {
        val remMs = prefs.leaveLightsAtMs - System.currentTimeMillis()
        if (remMs <= 0L) return null
        val remSec = ((remMs + 999L) / 1000L).toInt()
        return if (remSec < 60) {
            "Lights off in $remSec s · tap to cancel"
        } else {
            val remMin = (remSec + 59) / 60
            "Lights off in $remMin min · tap to cancel"
        }
    }
}

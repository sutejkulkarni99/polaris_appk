package com.quietpanel.app.ui

import android.graphics.Color
import java.util.Locale

/** Shared formatting & color helpers to prevent duplication across UI views. */
object PanelFormatters {

    fun transitModeColor(mode: String): Int = when (mode) {
        "train" -> Color.parseColor("#3F6FB5")
        "tram" -> Color.parseColor("#B5473F")
        "subway" -> Color.parseColor("#2E7D5B")
        "bus" -> Color.parseColor("#7A4FA3")
        else -> Color.parseColor("#555B66")
    }

    fun formatTimerCountdown(leftMs: Long, paused: Boolean, pausePrefix: String = "PAUSED "): String {
        val sec = ((leftMs + 999L) / 1000L).coerceAtLeast(0L)
        val formatted = if (sec >= 3600L) {
            String.format(Locale.US, "%d:%02d:%02d", sec / 3600L, (sec % 3600L) / 60L, sec % 60L)
        } else {
            String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
        }
        return if (paused) "$pausePrefix$formatted" else formatted
    }
}

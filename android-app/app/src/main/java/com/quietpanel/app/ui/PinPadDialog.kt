package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import java.util.Locale

class PinPadDialog(
    private val context: Context,
    private val prefs: PanelPrefs,
    private val onUnlocked: () -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        var unlocked = false
        var entered = ""
        val sheet = PanelSheet.create(
            context = context,
            autoCloseMs = 30_000L,
            onDismissed = { if (!unlocked) onDismissed() }
        )

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = "Unlock Settings",
                subtitle = "Enter 4-digit PIN",
                onClose = { sheet.dismiss() }
            )
        )

        val dotsView = TextView(context).apply {
            textSize = 24f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setTextColor(col(R.color.fg_primary))
            setPadding(0, dp(8), 0, dp(6))
        }
        val statusView = TextView(context).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(col(R.color.danger_text))
            setPadding(0, 0, 0, dp(10))
        }

        fun isLockedOut(): Boolean = System.currentTimeMillis() < prefs.pinLockoutUntilMs

        fun updateDisplay(errorText: String = "") {
            if (isLockedOut()) {
                val remSec = ((prefs.pinLockoutUntilMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(1L)
                val min = remSec / 60L
                val sec = remSec % 60L
                statusView.text = String.format(Locale.US, "Locked · try again in %d:%02d", min, sec)
            } else {
                statusView.text = errorText
            }
            val filled = "●".repeat(entered.length)
            val empty = "○".repeat((4 - entered.length).coerceAtLeast(0))
            dotsView.text = (filled + empty).toCharArray().joinToString("  ")
        }

        sheet.container.addView(dotsView)
        sheet.container.addView(statusView)

        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("Clear", "0", "⌫")
        )

        keys.forEach { rowItems ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            }
            rowItems.forEachIndexed { idx, label ->
                val btn = TextView(context).apply {
                    text = label
                    textSize = if (label.length == 1) 18f else 13f
                    typeface = Typeface.MONOSPACE
                    gravity = Gravity.CENTER
                    setTextColor(col(R.color.fg_primary))
                    setBackgroundResource(R.drawable.bg_tile)
                    layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                        if (idx < rowItems.lastIndex) marginEnd = dp(8)
                    }
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        sheet.armAutoClose()
                        if (isLockedOut()) {
                            updateDisplay()
                            return@setOnClickListener
                        }
                        when (label) {
                            "Clear" -> {
                                entered = ""
                                updateDisplay()
                            }
                            "⌫" -> {
                                if (entered.isNotEmpty()) entered = entered.dropLast(1)
                                updateDisplay()
                            }
                            else -> {
                                if (entered.length < 4) {
                                    entered += label
                                    updateDisplay()
                                }
                                if (entered.length == 4) {
                                    if (entered == prefs.settingsPin) {
                                        prefs.pinFailCount = 0
                                        prefs.pinLockoutUntilMs = 0L
                                        unlocked = true
                                        sheet.dismiss()
                                        onUnlocked()
                                    } else {
                                        val fails = prefs.pinFailCount + 1
                                        prefs.pinFailCount = fails
                                        entered = ""
                                        if (fails >= 5) {
                                            prefs.pinFailCount = 0
                                            prefs.pinLockoutUntilMs = System.currentTimeMillis() + 5 * 60_000L
                                            updateDisplay()
                                        } else {
                                            val left = 5 - fails
                                            updateDisplay("Wrong PIN · $left tries left")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                row.addView(btn)
            }
            sheet.container.addView(row)
        }

        updateDisplay()
        sheet.dialog.show()
    }
}

package com.quietpanel.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R
import com.quietpanel.app.voice.TimeKeeper
import java.util.Locale

class TimerDialog(
    private val context: Context,
    private val keeper: TimeKeeper,
    private val onChanged: () -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private val handler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null
    private lateinit var clearBtn: TextView
    private lateinit var listContainer: LinearLayout
    private val timerUpdaters = mutableListOf<(Long) -> Unit>()

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (keeper.items.any { !it.paused && it.endAt <= now }) {
                activeSheet?.dismiss()
                return
            }
            timerUpdaters.forEach { it(now) }
            handler.postDelayed(this, 1000L)
        }
    }

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        activeSheet?.dismiss()
        lateinit var sheet: PanelSheet.SheetHandle
        sheet = PanelSheet.create(
            context = context,
            autoCloseMs = 25_000L,
            onDismissed = {
                handler.removeCallbacks(tickRunnable)
                timerUpdaters.clear()
                activeSheet = null
                onDismissed()
            }
        )
        activeSheet = sheet

        clearBtn = PanelSheet.pill(context, "Clear all", active = false) {
            keeper.cancelTimers("")
            onChanged()
            sheet.armAutoClose()
            rebuildList()
        }.apply {
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
        }

        sheet.container.addView(
            PanelSheet.header(
                context = context,
                title = "Timers & Alarms",
                subtitle = "On-device countdowns",
                trailingViews = listOf(clearBtn),
                onClose = { sheet.dismiss() }
            )
        )

        // Preset row
        val presets = listOf(
            Triple("+ 3m Tea", 180L, "tea"),
            Triple("+ 5m", 300L, ""),
            Triple("+ 10m", 600L, ""),
            Triple("+ 15m", 900L, ""),
            Triple("+ 25m Focus", 1500L, "focus")
        )
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        presets.forEachIndexed { idx, (labelTxt, secs, itemLabel) ->
            val p = PanelSheet.pill(context, labelTxt, active = false) {
                keeper.addTimer(secs, itemLabel)
                onChanged()
                sheet.armAutoClose()
                rebuildList()
            }
            presetRow.addView(
                p,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (idx < presets.lastIndex) marginEnd = dp(6)
                }
            )
        }
        val presetScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(presetRow)
        }
        sheet.container.addView(
            presetScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )

        // Custom quick start row
        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        val editMin = EditText(context).apply {
            hint = "Min"
            textSize = 13f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
        }
        val editLabel = EditText(context).apply {
            hint = "Label"
            textSize = 13f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
        }
        val btnStart = PanelSheet.pill(context, "+ Start", active = true) {
            val mins = editMin.text.toString().trim().toIntOrNull()
            if (mins == null || mins !in 1..720) {
                Toast.makeText(context, "Enter 1–720 min", Toast.LENGTH_SHORT).show()
                sheet.armAutoClose()
                return@pill
            }
            keeper.addTimer(mins * 60L, editLabel.text.toString())
            editMin.setText("")
            editLabel.setText("")
            onChanged()
            sheet.armAutoClose()
            rebuildList()
        }.apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), 0, dp(14), 0)
        }
        inputRow.addView(editMin, LinearLayout.LayoutParams(dp(72), dp(38)).apply { marginEnd = dp(6) })
        inputRow.addView(editLabel, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) })
        inputRow.addView(btnStart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        sheet.container.addView(inputRow)

        listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        sheet.container.addView(listContainer)

        rebuildList()
        sheet.dialog.show()
        handler.postDelayed(tickRunnable, 1000L)
    }

    private fun rebuildList() {
        listContainer.removeAllViews()
        timerUpdaters.clear()
        val now = System.currentTimeMillis()
        val timers = keeper.items.filter { it.kind == TimeKeeper.Kind.TIMER }.sortedBy { it.leftMs(now) }
        val alerts = keeper.items.filter { it.kind != TimeKeeper.Kind.TIMER }.sortedBy { it.endAt }

        clearBtn.visibility = if (timers.isNotEmpty()) View.VISIBLE else View.GONE

        if (timers.isEmpty() && alerts.isEmpty()) {
            listContainer.addView(
                TextView(context).apply {
                    text = "No active timers or alarms."
                    textSize = 13f
                    setTextColor(col(R.color.fg_muted))
                    setPadding(0, dp(6), 0, dp(4))
                }
            )
            return
        }

        timers.forEach { item ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_tile)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            }

            val countdownTv = TextView(context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 18f
                setSingleLine(true)
            }
            val updateCountdown: (Long) -> Unit = { ts ->
                val sec = ((item.leftMs(ts) + 999L) / 1000L).coerceAtLeast(0L)
                val formatted = if (sec >= 3600L) {
                    String.format(Locale.US, "%d:%02d:%02d", sec / 3600L, (sec % 3600L) / 60L, sec % 60L)
                } else {
                    String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
                }
                countdownTv.text = if (item.paused) "⏸ $formatted" else formatted
                countdownTv.setTextColor(col(if (item.paused) R.color.fg_muted else R.color.accent))
            }
            updateCountdown(now)
            timerUpdaters.add(updateCountdown)

            val labelText = if (item.label.isBlank()) "Timer" else item.label.replaceFirstChar { it.uppercase() }
            val labelTv = TextView(context).apply {
                text = labelText
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col(R.color.fg_primary))
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }

            topRow.addView(countdownTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(12) })
            topRow.addView(labelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(topRow)

            val controlsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            fun rowPill(txt: String, marginEndDp: Int = 6, weight: Float = 1f, action: () -> Unit) {
                val pill = TextView(context).apply {
                    text = txt
                    textSize = 12f
                    setTextColor(col(R.color.fg_soft))
                    setBackgroundResource(R.drawable.bg_pill)
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        action()
                        onChanged()
                        activeSheet?.armAutoClose()
                        rebuildList()
                    }
                }
                controlsRow.addView(
                    pill,
                    LinearLayout.LayoutParams(0, dp(32), weight).apply {
                        if (marginEndDp > 0) marginEnd = dp(marginEndDp)
                    }
                )
            }

            rowPill(if (item.paused) "Resume" else "Pause") { keeper.togglePauseById(item.id) }
            rowPill("+1m") { keeper.adjustById(item.id, 60L) }
            rowPill("+5m") { keeper.adjustById(item.id, 300L) }
            rowPill("✕", marginEndDp = 0, weight = 0.6f) { keeper.removeById(item.id) }

            card.addView(controlsRow)
            listContainer.addView(card)
        }

        alerts.forEach { item ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_tile)
                setPadding(dp(12), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(6)
                }
            }
            val iconRes = if (item.kind == TimeKeeper.Kind.ALARM) R.drawable.ic_timer else R.drawable.ic_calendar
            row.addView(
                ImageView(context).apply {
                    setImageResource(iconRes)
                    ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(col(R.color.accent)))
                },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }
            )
            val timeTv = TextView(context).apply {
                text = TimeKeeper.hm(item.endAt)
                typeface = Typeface.MONOSPACE
                textSize = 15f
                setTextColor(col(R.color.accent))
                setSingleLine(true)
            }
            val desc = when (item.kind) {
                TimeKeeper.Kind.ALARM -> buildString {
                    append(item.label.ifBlank { "Alarm" })
                    if (item.repeat.isNotBlank()) append(" · ${item.repeat}")
                }
                else -> item.text.ifBlank { item.label.ifBlank { "Reminder" } }
            }
            val descTv = TextView(context).apply {
                text = desc
                textSize = 14f
                setTextColor(col(R.color.fg_primary))
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }
            val delBtn = PanelSheet.pill(context, "✕", active = false) {
                keeper.removeById(item.id)
                onChanged()
                activeSheet?.armAutoClose()
                rebuildList()
            }.apply {
                textSize = 12f
                setPadding(dp(10), dp(5), dp(10), dp(5))
            }
            row.addView(timeTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) })
            row.addView(descTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            row.addView(delBtn)
            listContainer.addView(row)
        }
    }
}

package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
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
    private var dialog: Dialog? = null
    private lateinit var clearBtn: TextView
    private lateinit var listContainer: LinearLayout
    private val timerUpdaters = mutableListOf<(Long) -> Unit>()

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (keeper.items.any { !it.paused && it.endAt <= now }) {
                dialog?.dismiss()
                return
            }
            timerUpdaters.forEach { it(now) }
            handler.postDelayed(this, 1000L)
        }
    }

    private val autoCloseRunnable = Runnable { dialog?.dismiss() }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        dialog?.dismiss()
        val d = Dialog(context, R.style.Theme_QuietPanel_Dialog)
        dialog = d

        val frame = FrameLayout(context).apply {
            setPadding(dp(12), 0, dp(12), 0)
        }
        val scroll = ScrollView(context).apply {
            setBackgroundResource(R.drawable.bg_sheet)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        scroll.addView(root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        frame.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

        // 1. Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        header.addView(
            TextView(context).apply {
                text = "Timers & Alarms"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col(R.color.fg_primary))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        clearBtn = TextView(context).apply {
            text = "Clear timers"
            textSize = 12f
            setTextColor(col(R.color.fg_soft))
            setBackgroundResource(R.drawable.bg_pill)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                keeper.cancelTimers("")
                onChanged()
                armAutoClose()
                rebuildList()
            }
        }
        header.addView(
            clearBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
        )
        val closeBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            setBackgroundResource(R.drawable.bg_pill)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Close timers"
            setOnClickListener { d.dismiss() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(36), dp(34)))
        root.addView(header)

        // 2. Preset strip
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
            val p = TextView(context).apply {
                text = labelTxt
                textSize = 12.5f
                setTextColor(col(R.color.fg_soft))
                setBackgroundResource(R.drawable.bg_pill)
                gravity = Gravity.CENTER
                setSingleLine(true)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    keeper.addTimer(secs, itemLabel)
                    onChanged()
                    armAutoClose()
                    rebuildList()
                }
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
        root.addView(
            presetScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )

        // 3. Custom input row
        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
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
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
        }
        val btnStart = TextView(context).apply {
            text = "+ Start"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col(R.color.accent))
            setBackgroundResource(R.drawable.bg_pill_active)
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener {
                val mins = editMin.text.toString().trim().toIntOrNull()
                if (mins == null || mins !in 1..720) {
                    Toast.makeText(context, "Enter 1–720 min", Toast.LENGTH_SHORT).show()
                    armAutoClose()
                    return@setOnClickListener
                }
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                keeper.addTimer(mins * 60L, editLabel.text.toString())
                editMin.setText("")
                editLabel.setText("")
                onChanged()
                armAutoClose()
                rebuildList()
            }
        }
        inputRow.addView(editMin, LinearLayout.LayoutParams(dp(72), dp(38)).apply { marginEnd = dp(6) })
        inputRow.addView(editLabel, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) })
        inputRow.addView(btnStart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        root.addView(
            inputRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        // 4. Active items container
        listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(listContainer)

        rebuildList()

        d.setContentView(frame)
        d.setCanceledOnTouchOutside(true)
        d.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.TOP)
        }
        d.setOnDismissListener {
            handler.removeCallbacks(tickRunnable)
            handler.removeCallbacks(autoCloseRunnable)
            timerUpdaters.clear()
            dialog = null
            onDismissed()
        }
        d.show()
        handler.postDelayed(tickRunnable, 1000L)
        armAutoClose()
    }

    private fun armAutoClose() {
        handler.removeCallbacks(autoCloseRunnable)
        handler.postDelayed(autoCloseRunnable, 25_000L)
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
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_tile)
                setPadding(dp(12), dp(10), dp(10), dp(10))
            }

            val countdownTv = TextView(context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 16f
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
                setTextColor(col(R.color.fg_primary))
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }

            row.addView(countdownTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) })
            row.addView(labelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

            fun rowPill(txt: String, marginEndDp: Int = 5, action: () -> Unit): TextView {
                return TextView(context).apply {
                    text = txt
                    textSize = 12f
                    setTextColor(col(R.color.fg_soft))
                    setBackgroundResource(R.drawable.bg_pill)
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    setPadding(dp(9), dp(5), dp(9), dp(5))
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        action()
                        onChanged()
                        armAutoClose()
                        rebuildList()
                    }
                }.also { v ->
                    row.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (marginEndDp > 0) marginEnd = dp(marginEndDp)
                    })
                }
            }

            rowPill(if (item.paused) "Resume" else "Pause") { keeper.togglePauseById(item.id) }
            rowPill("+1m") { keeper.adjustById(item.id, 60L) }
            rowPill("+5m") { keeper.adjustById(item.id, 300L) }
            rowPill("✕", marginEndDp = 0) { keeper.removeById(item.id) }

            listContainer.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            )
        }

        alerts.forEach { item ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_tile)
                setPadding(dp(12), dp(10), dp(10), dp(10))
            }
            val prefix = if (item.kind == TimeKeeper.Kind.ALARM) "⏰" else "🔔"
            val timeTv = TextView(context).apply {
                text = "$prefix ${TimeKeeper.hm(item.endAt)}"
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
            val delBtn = TextView(context).apply {
                text = "✕"
                textSize = 12f
                setTextColor(col(R.color.fg_soft))
                setBackgroundResource(R.drawable.bg_pill)
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(5), dp(9), dp(5))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    keeper.removeById(item.id)
                    onChanged()
                    armAutoClose()
                    rebuildList()
                }
            }
            row.addView(timeTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) })
            row.addView(descTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            row.addView(delBtn)

            listContainer.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            )
        }
    }
}

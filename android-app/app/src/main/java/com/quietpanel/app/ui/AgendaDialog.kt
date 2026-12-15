package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.CalendarEvent

class AgendaDialog(
    private val context: Context,
    private val onPlanCommute: (String) -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private var dialog: Dialog? = null

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show(events: List<CalendarEvent>) {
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

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        header.addView(
            TextView(context).apply {
                text = "Upcoming Schedule"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col(R.color.fg_primary))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(
            ImageButton(context).apply {
                setImageResource(R.drawable.ic_close)
                setBackgroundResource(R.drawable.bg_pill)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(8), dp(8), dp(8), dp(8))
                contentDescription = "Close schedule"
                setOnClickListener { d.dismiss() }
            },
            LinearLayout.LayoutParams(dp(36), dp(34))
        )
        root.addView(header)

        if (events.isEmpty()) {
            root.addView(
                TextView(context).apply {
                    text = "No upcoming events today."
                    textSize = 13.5f
                    setTextColor(col(R.color.fg_muted))
                    setPadding(0, dp(4), 0, dp(4))
                }
            )
        } else {
            events.forEachIndexed { idx, ev ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_tile)
                    setPadding(dp(12), dp(10), dp(10), dp(10))
                }
                row.addView(
                    TextView(context).apply {
                        text = ev.timeLabel.ifBlank { "—" }
                        textSize = 13.5f
                        typeface = Typeface.MONOSPACE
                        setTextColor(col(R.color.accent))
                        setSingleLine(true)
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(10)
                    }
                )
                val infoCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                infoCol.addView(
                    TextView(context).apply {
                        text = ev.title
                        textSize = 14f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(col(R.color.fg_primary))
                        setSingleLine(true)
                        ellipsize = TextUtils.TruncateAt.END
                    }
                )
                if (ev.location.isNotBlank()) {
                    infoCol.addView(
                        TextView(context).apply {
                            text = "📍 ${ev.location}"
                            textSize = 12f
                            setTextColor(col(R.color.fg_muted))
                            setSingleLine(true)
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(2), 0, 0)
                        }
                    )
                }
                row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

                if (ev.location.isNotBlank()) {
                    row.addView(
                        TextView(context).apply {
                            text = "🚆 Leave?"
                            textSize = 12f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(col(R.color.accent))
                            setBackgroundResource(R.drawable.bg_pill_active)
                            gravity = Gravity.CENTER
                            setSingleLine(true)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            setOnClickListener {
                                d.dismiss()
                                onPlanCommute(ev.location)
                            }
                        }
                    )
                }

                root.addView(
                    row,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (idx < events.lastIndex) bottomMargin = dp(6)
                    }
                )
            }
        }

        d.setContentView(frame)
        d.setCanceledOnTouchOutside(true)
        d.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.TOP)
        }
        d.setOnDismissListener {
            dialog = null
            onDismissed()
        }
        d.show()
    }
}

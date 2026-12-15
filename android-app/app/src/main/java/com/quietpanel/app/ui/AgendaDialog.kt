package com.quietpanel.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.CalendarEvent

class AgendaDialog(
    private val context: Context,
    private val onPlanCommute: (String) -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private var activeSheet: PanelSheet.SheetHandle? = null

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show(events: List<CalendarEvent>) {
        activeSheet?.dismiss()
        lateinit var sheet: PanelSheet.SheetHandle
        sheet = PanelSheet.create(
            context = context,
            onDismissed = {
                activeSheet = null
                onDismissed()
            }
        )
        activeSheet = sheet

        sheet.container.addView(
            PanelSheet.header(
                context = context,
                title = "Upcoming Schedule",
                onClose = { sheet.dismiss() }
            )
        )

        if (events.isEmpty()) {
            sheet.container.addView(
                TextView(context).apply {
                    text = "No upcoming events today."
                    textSize = 13.5f
                    setTextColor(col(R.color.fg_muted))
                    setPadding(0, dp(4), 0, dp(4))
                }
            )
        } else {
            val now = System.currentTimeMillis()
            events.forEachIndexed { idx, ev ->
                val isSoon = ev.startMs > 0L && (ev.startMs - now) <= 45 * 60_000L && (ev.endMs == 0L || ev.endMs >= now)
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_tile)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (idx < events.lastIndex) bottomMargin = dp(8)
                    }
                }

                // 3dp vertical timeline accent pill on the left edge
                val accentPill = View(context).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(2).toFloat()
                        setColor(col(if (isSoon) R.color.accent else R.color.fg_soft))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(3), dp(34)).apply {
                        marginEnd = dp(10)
                    }
                }
                row.addView(accentPill)

                row.addView(
                    TextView(context).apply {
                        text = ev.timeLabel.ifBlank { "—" }
                        textSize = 13.5f
                        typeface = Typeface.MONOSPACE
                        setTextColor(col(if (isSoon) R.color.accent else R.color.fg_soft))
                        setSingleLine(true)
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(10)
                    }
                )

                val infoCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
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
                    val locRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(2), 0, 0)
                    }
                    locRow.addView(
                        ImageView(context).apply {
                            setImageResource(R.drawable.ic_walk)
                            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(col(R.color.fg_muted)))
                        },
                        LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(4) }
                    )
                    locRow.addView(
                        TextView(context).apply {
                            text = ev.location
                            textSize = 12f
                            setTextColor(col(R.color.fg_muted))
                            setSingleLine(true)
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    )
                    infoCol.addView(locRow)
                }
                row.addView(infoCol)

                if (ev.location.isNotBlank()) {
                    val leaveBtn = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundResource(R.drawable.bg_pill_active)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        setOnClickListener {
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            sheet.dismiss()
                            onPlanCommute(ev.location)
                        }
                    }
                    leaveBtn.addView(
                        ImageView(context).apply {
                            setImageResource(R.drawable.ic_train)
                            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(col(R.color.accent)))
                        },
                        LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(5) }
                    )
                    leaveBtn.addView(
                        TextView(context).apply {
                            text = "Leave?"
                            textSize = 12f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(col(R.color.accent))
                            setSingleLine(true)
                        }
                    )
                    row.addView(leaveBtn)
                }

                sheet.container.addView(row)
            }
        }

        sheet.dialog.show()
    }
}

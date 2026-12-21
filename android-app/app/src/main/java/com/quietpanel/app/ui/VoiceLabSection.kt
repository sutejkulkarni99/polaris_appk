package com.quietpanel.app.ui

import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.LabChoice
import com.quietpanel.app.data.LabOption
import com.quietpanel.app.data.PanelRepository
import org.json.JSONObject

class VoiceLabSection(
    private val context: Context,
    private val repository: PanelRepository,
    private val onNotice: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())

    fun cancel() {
        main.removeCallbacksAndMessages(null)
    }

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun build(container: LinearLayout) {
        container.addView(PanelSheet.sectionTitle(context, "Voice Lab"))
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val statusTv = TextView(context).apply {
            text = "Loading models…"
            textSize = 13f
            setTextColor(col(R.color.fg_muted))
        }
        card.addView(statusTv)
        container.addView(card)

        repository.fetchLabModelsAsync { models, err ->
            main.post {
                if (err != null || models == null) {
                    statusTv.text = "Voice Lab unavailable: ${err ?: "unknown error"}"
                    return@post
                }

                lateinit var render: (LabChoice) -> Unit

                fun saveChange(body: JSONObject, prev: LabChoice) {
                    repository.setLabConfigAsync(body) { updated, errMsg ->
                        main.post {
                            if (updated != null) {
                                render(updated)
                                onNotice("Saved · session ${updated.sessionId}")
                            } else {
                                onNotice("Couldn't save: ${errMsg ?: "error"}")
                                render(prev)
                            }
                        }
                    }
                }

                fun rowLabel(title: String): TextView = TextView(context).apply {
                    text = title
                    textSize = 12f
                    setTextColor(col(R.color.fg_muted))
                    setPadding(0, dp(6), 0, dp(4))
                }

                fun optionRow(
                    options: List<LabOption>,
                    activeId: String,
                    prev: LabChoice,
                    includeOff: Boolean = false,
                    onPick: (String) -> Unit
                ): HorizontalScrollView {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    fun addPill(label: String, id: String, available: Boolean) {
                        val active = id == activeId
                        val p = PanelSheet.pill(context, label, active = active) {
                            if (id != activeId) onPick(id)
                        }.apply {
                            if (!available) {
                                alpha = 0.4f
                                isEnabled = false
                                setOnClickListener(null)
                            }
                        }
                        row.addView(
                            p,
                            LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                marginEnd = dp(6)
                            }
                        )
                    }
                    if (includeOff) {
                        addPill("Off", "", true)
                    }
                    options.forEach { opt ->
                        val lbl = opt.label + if (!opt.available) " ·" else ""
                        addPill(lbl, opt.id, opt.available)
                    }
                    return HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        addView(row)
                    }
                }

                render = { choice ->
                    card.removeAllViews()

                    card.addView(rowLabel("Brain").apply { setPadding(0, 0, 0, dp(4)) })
                    card.addView(optionRow(models.brains, choice.brain, choice) { id ->
                        saveChange(JSONObject().put("brain", id), choice)
                    })

                    card.addView(rowLabel("Speech"))
                    card.addView(optionRow(models.stt, choice.stt, choice) { id ->
                        saveChange(JSONObject().put("stt", id), choice)
                    })

                    card.addView(rowLabel("Shadow speech"))
                    card.addView(optionRow(models.stt, choice.shadow, choice, includeOff = true) { id ->
                        saveChange(JSONObject().put("shadow", id), choice)
                    })

                    val swSave = SwitchCompat(context).apply {
                        text = "Save audio clips for testing"
                        isChecked = choice.saveAudio
                        textSize = 13f
                        setTextColor(col(R.color.fg_soft))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = dp(8)
                        }
                        setOnCheckedChangeListener { _, checked ->
                            saveChange(JSONObject().put("save_audio", checked), choice)
                        }
                    }
                    card.addView(swSave)

                    card.addView(TextView(context).apply {
                        text = "Session ${choice.sessionId}" +
                            if (choice.sessionNote.isNotBlank()) " · ${choice.sessionNote}" else ""
                        textSize = 12f
                        setTextColor(col(R.color.fg_muted))
                        setPadding(0, dp(8), 0, dp(8))
                    })

                    card.addView(PanelSheet.pill(context, "New test session…", active = false) {
                        val input = EditText(context).apply {
                            hint = "note, e.g. TV on, kitchen"
                            setSingleLine(true)
                            inputType = InputType.TYPE_CLASS_TEXT
                        }
                        AlertDialog.Builder(context)
                            .setTitle("New test session")
                            .setView(input)
                            .setPositiveButton("Start") { _, _ ->
                                val note = input.text.toString().trim()
                                saveChange(
                                    JSONObject().put("new_session", true).put("note", note),
                                    choice
                                )
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    })
                }

                render(models.choice)
            }
        }
    }
}

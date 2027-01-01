package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.ShopState

class PlanTripDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val currentMarkets: List<String>,
    private val onTripCreated: () -> Unit,
    private val onOpenMyShops: () -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        activeSheet?.dismiss()
        var done = false
        val sheet = PanelSheet.create(
            context = context,
            cancelableOnTouchOutside = true,
            onDismissed = {
                mainHandler.removeCallbacksAndMessages(null)
                activeSheet = null
                if (!done) onDismissed()
            }
        )
        activeSheet = sheet

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = context.getString(R.string.shop_plan_trip),
                subtitle = null,
                onClose = { sheet.dismiss() }
            )
        )

        var selectedWhen = "now"
        val selectedMarkets = currentMarkets.toMutableList()

        val whenCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val whenRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val whenOptions = listOf(
            "now" to context.getString(R.string.shop_when_now),
            "evening" to context.getString(R.string.shop_when_evening),
            "tomorrow" to context.getString(R.string.shop_when_tomorrow)
        )
        fun renderWhenRow() {
            whenRow.removeAllViews()
            whenOptions.forEachIndexed { idx, (key, label) ->
                val pill = PanelSheet.pill(context, label, active = (selectedWhen == key)) {
                    selectedWhen = key
                    renderWhenRow()
                }.apply {
                    textSize = 12.5f
                    maxLines = 1
                }
                whenRow.addView(
                    pill,
                    LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (idx < whenOptions.lastIndex) marginEnd = dp(6)
                    }
                )
            }
        }
        renderWhenRow()
        whenCard.addView(whenRow)
        sheet.container.addView(whenCard)

        val shopsCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        shopsCard.addView(TextView(context).apply {
            text = context.getString(R.string.shop_my_shops)
            textSize = 12f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, 0, 0, dp(8))
        })

        val shopsWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun renderShops() {
            shopsWrap.removeAllViews()
            if (currentMarkets.isEmpty()) {
                shopsWrap.addView(TextView(context).apply {
                    text = context.getString(R.string.shop_max_six)
                    textSize = 12.5f
                    setTextColor(col(R.color.fg_muted))
                })
                return
            }
            val chunks = currentMarkets.chunked(3)
            chunks.forEachIndexed { rowIdx, rowItems ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (rowIdx > 0) topMargin = dp(6)
                    }
                }
                rowItems.forEachIndexed { colIdx, market ->
                    val isSel = market in selectedMarkets
                    val chip = PanelSheet.pill(context, market, active = isSel) {
                        if (market in selectedMarkets) {
                            selectedMarkets.remove(market)
                        } else {
                            selectedMarkets.add(market)
                        }
                        renderShops()
                    }.apply {
                        textSize = 12.5f
                        maxLines = 1
                    }
                    row.addView(
                        chip,
                        LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                            if (colIdx < 2) marginEnd = dp(6)
                        }
                    )
                }
                repeat(3 - rowItems.size) { spacerIdx ->
                    row.addView(
                        android.view.View(context),
                        LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                            if (rowItems.size + spacerIdx < 2) marginEnd = dp(6)
                        }
                    )
                }
                shopsWrap.addView(row)
            }
        }
        renderShops()
        shopsCard.addView(shopsWrap)
        sheet.container.addView(shopsCard)

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val myShopsBtn = PanelSheet.pill(context, context.getString(R.string.shop_my_shops), active = false) {
            done = true
            sheet.dismiss()
            onOpenMyShops()
        }.apply { setPadding(dp(12), 0, dp(12), 0) }
        val spacer = android.view.View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val cancelBtn = PanelSheet.pill(context, context.getString(R.string.btn_cancel), active = false) {
            sheet.dismiss()
        }.apply { setPadding(dp(14), 0, dp(14), 0) }
        lateinit var confirmBtn: TextView
        confirmBtn = PanelSheet.pill(context, context.getString(R.string.shop_confirm), active = true) {
            val ordered = currentMarkets.filter { it in selectedMarkets }
            if (ordered.isEmpty()) {
                Toast.makeText(context, context.getString(R.string.shop_max_six), Toast.LENGTH_SHORT).show()
                return@pill
            }
            confirmBtn.isEnabled = false
            repository.shopCreateTripAsync(selectedWhen, ordered) { trip, err ->
                mainHandler.post {
                    if (activeSheet == null) return@post
                    if (trip == null) {
                        confirmBtn.isEnabled = true
                        Toast.makeText(context, err ?: "Trip plan failed", Toast.LENGTH_SHORT).show()
                        return@post
                    }
                    done = true
                    sheet.dismiss()
                    onTripCreated()
                }
            }
        }.apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), 0, dp(16), 0)
        }
        footer.addView(myShopsBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        footer.addView(spacer)
        footer.addView(cancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(8) })
        footer.addView(confirmBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        sheet.setFooter(footer)
        sheet.dialog.show()
    }
}

class MyShopsDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val initialShops: List<String>,
    private val knownShops: List<String>,
    private val onSaved: (List<String>) -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        activeSheet?.dismiss()
        var done = false
        val sheet = PanelSheet.create(
            context = context,
            cancelableOnTouchOutside = true,
            onDismissed = {
                mainHandler.removeCallbacksAndMessages(null)
                activeSheet = null
                if (!done) onDismissed()
            }
        )
        activeSheet = sheet

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = context.getString(R.string.shop_my_shops),
                subtitle = context.getString(R.string.shop_max_six),
                onClose = { sheet.dismiss() }
            )
        )

        val selected = initialShops.distinct().take(6).toMutableList()

        val selectedCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val poolCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        fun render() {
            selectedCard.removeAllViews()
            if (selected.isEmpty()) {
                selectedCard.addView(TextView(context).apply {
                    text = context.getString(R.string.shop_max_six)
                    textSize = 12.5f
                    setTextColor(col(R.color.fg_muted))
                })
            } else {
                selected.forEachIndexed { idx, shop ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(4), 0, dp(4))
                    }
                    row.addView(TextView(context).apply {
                        text = "${idx + 1}. $shop"
                        textSize = 13.5f
                        setTextColor(col(R.color.fg_primary))
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                    val upBtn = PanelSheet.pill(context, "↑", active = false) {
                        if (idx > 0) {
                            val tmp = selected[idx - 1]
                            selected[idx - 1] = selected[idx]
                            selected[idx] = tmp
                            render()
                        }
                    }.apply {
                        alpha = if (idx > 0) 1f else 0.35f
                        setPadding(dp(10), 0, dp(10), 0)
                    }
                    val downBtn = PanelSheet.pill(context, "↓", active = false) {
                        if (idx < selected.lastIndex) {
                            val tmp = selected[idx + 1]
                            selected[idx + 1] = selected[idx]
                            selected[idx] = tmp
                            render()
                        }
                    }.apply {
                        alpha = if (idx < selected.lastIndex) 1f else 0.35f
                        setPadding(dp(10), 0, dp(10), 0)
                    }
                    val rmBtn = PanelSheet.pill(context, "✕", active = false) {
                        selected.removeAt(idx)
                        render()
                    }.apply {
                        setPadding(dp(10), 0, dp(10), 0)
                    }
                    row.addView(upBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(4) })
                    row.addView(downBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(4) })
                    row.addView(rmBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)))
                    selectedCard.addView(row)
                }
            }

            poolCard.removeAllViews()
            val remaining = (knownShops + initialShops).distinct().filter { it !in selected }
            if (remaining.isEmpty()) {
                poolCard.addView(TextView(context).apply {
                    text = "All shops selected"
                    textSize = 12.5f
                    setTextColor(col(R.color.fg_muted))
                })
            } else {
                val atMax = selected.size >= 6
                remaining.chunked(3).forEachIndexed { rowIdx, rowItems ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (rowIdx > 0) topMargin = dp(6)
                        }
                    }
                    rowItems.forEachIndexed { colIdx, shop ->
                        val chip = PanelSheet.pill(context, "+ $shop", active = false) {
                            if (selected.size >= 6) {
                                Toast.makeText(context, context.getString(R.string.shop_max_six), Toast.LENGTH_SHORT).show()
                                return@pill
                            }
                            selected.add(shop)
                            render()
                        }.apply {
                            textSize = 12f
                            maxLines = 1
                            alpha = if (atMax) 0.45f else 1f
                        }
                        row.addView(
                            chip,
                            LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                                if (colIdx < 2) marginEnd = dp(6)
                            }
                        )
                    }
                    repeat(3 - rowItems.size) { spacerIdx ->
                        row.addView(
                            android.view.View(context),
                            LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                                if (rowItems.size + spacerIdx < 2) marginEnd = dp(6)
                            }
                        )
                    }
                    poolCard.addView(row)
                }
            }
        }
        render()

        sheet.container.addView(selectedCard)
        sheet.container.addView(poolCard)

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelBtn = PanelSheet.pill(context, context.getString(R.string.btn_cancel), active = false) {
            sheet.dismiss()
        }.apply { setPadding(dp(16), 0, dp(16), 0) }
        lateinit var saveBtn: TextView
        saveBtn = PanelSheet.pill(context, context.getString(R.string.btn_save), active = true) {
            saveBtn.isEnabled = false
            repository.shopSaveMarketsAsync(selected) { saved, err ->
                mainHandler.post {
                    if (activeSheet == null) return@post
                    if (saved == null) {
                        saveBtn.isEnabled = true
                        Toast.makeText(context, err ?: "Save failed", Toast.LENGTH_SHORT).show()
                        return@post
                    }
                    done = true
                    sheet.dismiss()
                    onSaved(saved)
                }
            }
        }.apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(18), 0, dp(18), 0)
        }
        footer.addView(cancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(8) })
        footer.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        sheet.setFooter(footer)
        sheet.dialog.show()
    }
}

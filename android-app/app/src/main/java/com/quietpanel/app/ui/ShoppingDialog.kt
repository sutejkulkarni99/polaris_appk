package com.quietpanel.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.ShoppingItem

class ShoppingDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null
    private lateinit var subtitleTv: TextView
    private lateinit var itemsContainer: LinearLayout
    private val currentItems = mutableListOf<ShoppingItem>()

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        activeSheet?.dismiss()
        lateinit var sheet: PanelSheet.SheetHandle
        sheet = PanelSheet.create(
            context = context,
            autoCloseMs = 25_000L,
            onDismissed = {
                activeSheet = null
                onDismissed()
            }
        )
        activeSheet = sheet

        val reloadBtn = PanelSheet.iconButton(context, R.drawable.ic_reload, "Reload shopping list") {
            sheet.armAutoClose()
            loadItems()
        }

        val headerRow = PanelSheet.header(
            context = context,
            title = "Shopping List",
            subtitle = "Syncing…",
            trailingViews = listOf(reloadBtn),
            onClose = { sheet.dismiss() }
        )
        val titleCol = headerRow.getChildAt(0) as LinearLayout
        subtitleTv = titleCol.getChildAt(1) as TextView
        sheet.container.addView(headerRow)

        // Quick-add bar
        val addRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        val editItem = EditText(context).apply {
            hint = "Add item (e.g. Milk)"
            textSize = 13.5f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(12), 0, dp(12), 0)
        }
        fun submitAdd() {
            val raw = editItem.text.toString().trim()
            if (raw.isEmpty()) {
                sheet.armAutoClose()
                return
            }
            editItem.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            editItem.setText("")
            sheet.armAutoClose()
            subtitleTv.text = "Adding \"$raw\"…"
            repository.mutateShoppingAsync("add", raw) { ok, err ->
                mainHandler.post {
                    if (activeSheet == null) return@post
                    if (ok) {
                        loadItems()
                    } else {
                        updateCountSubtitle()
                        Toast.makeText(context, err ?: "Could not add item", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        editItem.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitAdd()
                true
            } else {
                false
            }
        }

        val addBtn = PanelSheet.pill(context, "+ Add", active = true) {
            submitAdd()
        }.apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), 0, dp(14), 0)
        }
        addRow.addView(editItem, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) })
        addRow.addView(addBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        sheet.container.addView(addRow)

        itemsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        sheet.container.addView(itemsContainer)

        sheet.dialog.show()
        loadItems()
    }

    private fun updateCountSubtitle() {
        val total = currentItems.size
        val remaining = currentItems.count { !it.completed }
        subtitleTv.text = when {
            total == 0 -> "0 items"
            remaining == total -> "$total items"
            else -> "$remaining of $total items"
        }
    }

    private fun loadItems() {
        subtitleTv.text = "Syncing…"
        if (currentItems.isEmpty()) {
            itemsContainer.removeAllViews()
            itemsContainer.addView(mutedMessage("Loading shopping list…"))
        }
        repository.fetchShoppingAsync { items, err ->
            mainHandler.post {
                if (activeSheet == null) return@post
                if (items == null) {
                    subtitleTv.text = "Offline"
                    itemsContainer.removeAllViews()
                    itemsContainer.addView(mutedMessage(err ?: "Shopping list unavailable."))
                } else {
                    currentItems.clear()
                    currentItems.addAll(items)
                    updateCountSubtitle()
                    renderItems()
                }
            }
        }
    }

    private fun renderItems() {
        itemsContainer.removeAllViews()
        if (currentItems.isEmpty()) {
            itemsContainer.addView(mutedMessage("Shopping list is empty."))
            return
        }

        currentItems.forEachIndexed { idx, item ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
                setBackgroundResource(R.drawable.bg_tile)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < currentItems.lastIndex) bottomMargin = dp(6)
                }
            }

            val box = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                    marginEnd = dp(12)
                }
            }
            val checkIcon = ImageView(context).apply {
                setImageResource(R.drawable.ic_check)
                val p = dp(3)
                setPadding(p, p, p, p)
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            box.addView(checkIcon)

            val tv = TextView(context).apply {
                text = item.name
                textSize = 14f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            applyItemStyle(box, checkIcon, tv, item.completed)

            row.setOnClickListener {
                activeSheet?.armAutoClose()
                val cur = currentItems.getOrNull(idx) ?: return@setOnClickListener
                row.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                val nextCompleted = !cur.completed
                currentItems[idx] = cur.copy(completed = nextCompleted)
                applyItemStyle(box, checkIcon, tv, nextCompleted)
                updateCountSubtitle()
                val action = if (nextCompleted) "complete" else "add"
                repository.mutateShoppingAsync(action, cur.name) { ok, err ->
                    mainHandler.post {
                        if (!ok && !err.isNullOrBlank()) {
                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }

            row.addView(box)
            row.addView(tv)
            itemsContainer.addView(row)
        }
    }

    private fun applyItemStyle(box: FrameLayout, checkIcon: ImageView, tv: TextView, completed: Boolean) {
        val bg = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            if (completed) {
                setColor(col(R.color.emerald))
                setStroke(dp(1), col(R.color.emerald))
            } else {
                setColor(0x00000000)
                setStroke(dp(1), col(R.color.fg_muted))
            }
        }
        box.background = bg
        if (completed) {
            checkIcon.visibility = View.VISIBLE
            ImageViewCompat.setImageTintList(checkIcon, ColorStateList.valueOf(col(R.color.bg_day)))
            tv.paintFlags = tv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            tv.alpha = 0.45f
            tv.setTextColor(col(R.color.fg_muted))
        } else {
            checkIcon.visibility = View.VISIBLE
            ImageViewCompat.setImageTintList(checkIcon, ColorStateList.valueOf(col(R.color.fg_muted)))
            checkIcon.alpha = 0.35f
            tv.paintFlags = tv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            tv.alpha = 1f
            tv.setTextColor(col(R.color.fg_primary))
        }
        if (completed) checkIcon.alpha = 1f
    }

    private fun mutedMessage(msg: String): TextView = TextView(context).apply {
        text = msg
        textSize = 13f
        setTextColor(col(R.color.fg_muted))
        setPadding(0, dp(6), 0, dp(4))
    }
}

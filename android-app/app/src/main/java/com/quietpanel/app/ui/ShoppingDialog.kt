package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.ShoppingItem

class ShoppingDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null
    private lateinit var subtitleTv: TextView
    private lateinit var itemsContainer: LinearLayout
    private val currentItems = mutableListOf<ShoppingItem>()

    private val autoCloseRunnable = Runnable { dialog?.dismiss() }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    private fun armAutoClose() {
        mainHandler.removeCallbacks(autoCloseRunnable)
        mainHandler.postDelayed(autoCloseRunnable, 25_000L)
    }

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

        // Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(context).apply {
            text = "Shopping List"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col(R.color.fg_primary))
        })
        subtitleTv = TextView(context).apply {
            text = "Syncing…"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.fg_muted))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        }
        titleCol.addView(subtitleTv)
        header.addView(titleCol)

        val reloadBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_reload)
            setBackgroundResource(R.drawable.bg_pill)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Reload shopping list"
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                armAutoClose()
                loadItems()
            }
        }
        header.addView(reloadBtn, LinearLayout.LayoutParams(dp(36), dp(34)).apply { marginEnd = dp(6) })

        val closeBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            setBackgroundResource(R.drawable.bg_pill)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Close shopping list"
            setOnClickListener { d.dismiss() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(36), dp(34)))
        root.addView(header)

        // Quick-add row
        val addRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        val editItem = EditText(context).apply {
            hint = "Add item (e.g. Milk, Bread)"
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
                armAutoClose()
                return
            }
            editItem.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            editItem.setText("")
            armAutoClose()
            subtitleTv.text = "Adding \"$raw\"…"
            repository.mutateShoppingAsync("add", raw) { ok, err ->
                mainHandler.post {
                    if (dialog == null) return@post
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

        val addBtn = TextView(context).apply {
            text = "+ Add"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col(R.color.accent))
            setBackgroundResource(R.drawable.bg_pill_active)
            gravity = Gravity.CENTER
            setSingleLine(true)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { submitAdd() }
        }
        addRow.addView(editItem, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) })
        addRow.addView(addBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        root.addView(addRow)

        // Items list
        itemsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(itemsContainer)

        d.setContentView(frame)
        d.setCanceledOnTouchOutside(true)
        d.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.TOP)
        }
        d.setOnDismissListener {
            mainHandler.removeCallbacks(autoCloseRunnable)
            dialog = null
            onDismissed()
        }
        d.show()
        armAutoClose()
        loadItems()
    }

    private fun updateCountSubtitle() {
        val remaining = currentItems.count { !it.completed }
        subtitleTv.text = when {
            currentItems.isEmpty() -> "0 items"
            remaining == 1 -> "1 item remaining"
            else -> "$remaining items remaining"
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
                if (dialog == null) return@post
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
                setBackgroundResource(R.drawable.bg_tile)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < currentItems.lastIndex) bottomMargin = dp(6)
                }
            }

            val tv = TextView(context).apply {
                textSize = 14f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            applyItemStyle(tv, item.name, item.completed)

            row.setOnClickListener {
                armAutoClose()
                val cur = currentItems.getOrNull(idx) ?: return@setOnClickListener
                if (cur.completed) return@setOnClickListener
                row.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                currentItems[idx] = cur.copy(completed = true)
                applyItemStyle(tv, cur.name, true)
                updateCountSubtitle()
                repository.mutateShoppingAsync("complete", cur.name) { ok, err ->
                    mainHandler.post {
                        if (!ok && !err.isNullOrBlank()) {
                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }

            row.addView(tv)
            itemsContainer.addView(row)
        }
    }

    private fun applyItemStyle(tv: TextView, name: String, completed: Boolean) {
        if (completed) {
            tv.text = "✓  $name"
            tv.paintFlags = tv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            tv.alpha = 0.45f
            tv.setTextColor(col(R.color.fg_muted))
        } else {
            tv.text = "☐  $name"
            tv.paintFlags = tv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            tv.alpha = 1f
            tv.setTextColor(col(R.color.fg_primary))
        }
    }

    private fun mutedMessage(msg: String): TextView = TextView(context).apply {
        text = msg
        textSize = 13f
        setTextColor(col(R.color.fg_muted))
        setPadding(0, dp(6), 0, dp(4))
    }
}

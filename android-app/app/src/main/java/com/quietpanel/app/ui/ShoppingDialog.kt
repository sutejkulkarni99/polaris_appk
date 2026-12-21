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
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.ShoppingItem

class ShoppingDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onVoiceAdd: () -> Unit = {},
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null
    private lateinit var subtitleTv: TextView
    private lateinit var emptyTv: TextView
    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: ShoppingAdapter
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
                mainHandler.removeCallbacksAndMessages(null)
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
            title = context.getString(R.string.title_shopping),
            subtitle = "Syncing…",
            trailingViews = listOf(reloadBtn),
            onClose = { sheet.dismiss() }
        )
        val titleCol = headerRow.getChildAt(0) as LinearLayout
        subtitleTv = titleCol.getChildAt(1) as TextView
        sheet.setHeader(headerRow)

        // Quick-add bar with optional voice-add mic button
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

            // Optimistic local insert
            val optimistic = ShoppingItem(id = "local-${System.currentTimeMillis()}", name = raw, completed = false)
            currentItems.add(0, optimistic)
            adapter.notifyItemInserted(0)
            syncEmptyState()
            updateCountSubtitle()

            repository.mutateShoppingAsync("add", raw) { ok, err ->
                mainHandler.post {
                    if (activeSheet == null) return@post
                    if (ok) {
                        loadItems()
                    } else {
                        repository.enqueueOfflineShopping("add", raw)
                        Toast.makeText(
                            context,
                            "Offline · queued \"$raw\" for sync",
                            Toast.LENGTH_SHORT
                        ).show()
                        updateCountSubtitle(errHint = "queued")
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

        val micBtn = PanelSheet.iconButton(context, R.drawable.ic_mic, "Add by voice") {
            sheet.dismiss()
            onVoiceAdd()
        }

        val addBtn = PanelSheet.pill(context, "+ Add", active = true) {
            submitAdd()
        }.apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), 0, dp(14), 0)
        }
        addRow.addView(editItem, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        addRow.addView(micBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(6) })
        addRow.addView(addBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        sheet.container.addView(addRow)

        emptyTv = TextView(context).apply {
            text = "Loading shopping list…"
            textSize = 13f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, dp(6), 0, dp(4))
        }
        sheet.container.addView(emptyTv)

        adapter = ShoppingAdapter()
        recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            isNestedScrollingEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            this.adapter = this@ShoppingDialog.adapter
        }
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION || pos >= currentItems.size) return
                val removed = currentItems.removeAt(pos)
                adapter.notifyItemRemoved(pos)
                syncEmptyState()
                updateCountSubtitle()
                activeSheet?.armAutoClose()
                repository.mutateShoppingAsync("complete", removed.name) { ok, err ->
                    mainHandler.post {
                        if (!ok) {
                            repository.enqueueOfflineShopping("complete", removed.name)
                            if (!err.isNullOrBlank()) {
                                Toast.makeText(context, "Queued offline · $err", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }).attachToRecyclerView(recyclerView)

        sheet.container.addView(
            recyclerView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        sheet.dialog.show()
        loadItems()
    }

    private fun updateCountSubtitle(errHint: String = "") {
        val total = currentItems.size
        val remaining = currentItems.count { !it.completed }
        val base = when {
            total == 0 -> "0 items"
            remaining == total -> "$total items"
            else -> "$remaining of $total items"
        }
        subtitleTv.text = if (errHint.isNotBlank()) "$base · $errHint" else base
    }

    private fun syncEmptyState(message: String? = null) {
        if (currentItems.isEmpty()) {
            emptyTv.text = message ?: "Shopping list is empty."
            emptyTv.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
        } else {
            emptyTv.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
        }
    }

    private fun loadItems() {
        subtitleTv.text = "Syncing…"
        if (currentItems.isEmpty()) {
            syncEmptyState("Loading shopping list…")
        }
        repository.fetchShoppingAsync { items, err ->
            mainHandler.post {
                if (activeSheet == null) return@post
                if (items == null) {
                    subtitleTv.text = context.getString(R.string.status_offline)
                    syncEmptyState(err ?: "Shopping list unavailable.")
                } else {
                    currentItems.clear()
                    currentItems.addAll(items)
                    adapter.notifyDataSetChanged()
                    syncEmptyState()
                    updateCountSubtitle()
                }
            }
        }
    }

    private inner class ShoppingAdapter : RecyclerView.Adapter<ShoppingAdapter.VH>() {

        inner class VH(
            val row: LinearLayout,
            val box: FrameLayout,
            val checkIcon: ImageView,
            val label: TextView
        ) : RecyclerView.ViewHolder(row)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setBackgroundResource(R.drawable.bg_tile)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(6)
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
                textSize = 14f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(box)
            row.addView(tv)
            return VH(row, box, checkIcon, tv)
        }

        override fun getItemCount(): Int = currentItems.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = currentItems[position]
            holder.label.text = item.name
            applyItemStyle(holder.box, holder.checkIcon, holder.label, item.completed)

            holder.row.setOnClickListener { v ->
                val idx = holder.bindingAdapterPosition
                if (idx == RecyclerView.NO_POSITION || idx >= currentItems.size) return@setOnClickListener
                activeSheet?.armAutoClose()
                val cur = currentItems[idx]
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                val nextCompleted = !cur.completed
                currentItems[idx] = cur.copy(completed = nextCompleted)
                notifyItemChanged(idx)
                updateCountSubtitle()
                val action = if (nextCompleted) "complete" else "add"
                repository.mutateShoppingAsync(action, cur.name) { ok, err ->
                    mainHandler.post {
                        if (!ok) {
                            repository.enqueueOfflineShopping(action, cur.name)
                            if (!err.isNullOrBlank()) {
                                Toast.makeText(context, "Queued offline · $err", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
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
            checkIcon.alpha = 1f
        } else {
            checkIcon.visibility = View.VISIBLE
            ImageViewCompat.setImageTintList(checkIcon, ColorStateList.valueOf(col(R.color.fg_muted)))
            checkIcon.alpha = 0.35f
            tv.paintFlags = tv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            tv.alpha = 1f
            tv.setTextColor(col(R.color.fg_primary))
        }
    }
}

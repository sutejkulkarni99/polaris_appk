package com.quietpanel.app.ui

import android.app.AlertDialog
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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.ShopState
import com.quietpanel.app.data.ShoppingItem

class ShoppingDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onVoiceAdd: () -> Unit = {},
    private val onTripStateChanged: () -> Unit = {},
    private val onDismissed: () -> Unit = {}
) {
    private val prefs = PanelPrefs(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null
    private lateinit var subtitleTv: TextView
    private lateinit var emptyTv: TextView
    private lateinit var recyclerView: RecyclerView
    private lateinit var shopContent: LinearLayout
    private lateinit var footerRow: LinearLayout
    private lateinit var adapter: ShoppingAdapter
    private val currentItems = mutableListOf<ShoppingItem>()
    private var legacyMode: Boolean = prefs.panelToken.isBlank()
    private var shopState: ShopState? = null

    /** null = all shops together, empty = items without a shop, else the name of one shop */
    private var shopFilter: String? = null
    private lateinit var chipScroll: HorizontalScrollView
    private lateinit var chipRow: LinearLayout
    private lateinit var addField: EditText

    private val autoRefreshRunnable = object : Runnable {
        override fun run() {
            if (activeSheet != null && !legacyMode) {
                loadShop(ignoreThrottle = false)
                mainHandler.postDelayed(this, 300_000L)
            }
        }
    }

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        activeSheet?.dismiss()
        legacyMode = prefs.panelToken.isBlank()
        lateinit var sheet: PanelSheet.SheetHandle
        sheet = PanelSheet.create(
            context = context,
            autoCloseMs = if (legacyMode) 25_000L else 120_000L,
            onDismissed = {
                mainHandler.removeCallbacksAndMessages(null)
                activeSheet = null
                onDismissed()
            }
        )
        activeSheet = sheet

        val reloadBtn = PanelSheet.iconButton(context, R.drawable.ic_reload, "Reload shopping list") {
            sheet.armAutoClose()
            if (legacyMode) loadItems() else loadShop(ignoreThrottle = true)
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
            hint = context.getString(R.string.shop_add_hint)
            textSize = 13.5f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(12), 0, dp(12), 0)
        }
        addField = editItem
        fun submitAdd() {
            val raw = editItem.text.toString().trim()
            if (raw.isEmpty()) {
                sheet.armAutoClose()
                return
            }
            editItem.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            editItem.setText("")
            sheet.armAutoClose()

            if (!legacyMode) {
                repository.shopAddAsync(raw, shopFilter.orEmpty()) { _, question, err ->
                    mainHandler.post {
                        if (activeSheet == null) return@post
                        if (err != null) {
                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                        } else {
                            loadShop(ignoreThrottle = true)
                            if (question.isNotBlank()) askAboutShop(question)
                        }
                    }
                }
                return
            }

            // Optimistic local insert (legacy mode)
            val optimistic = ShoppingItem(id = "local-${System.currentTimeMillis()}", name = raw, completed = false)
            currentItems.add(0, optimistic)
            adapter.notifyItemInserted(0)
            syncEmptyState()
            updateCountSubtitle()

            repository.mutateShoppingAsync("add", raw) { ok, _ ->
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

        // All | one button for every shop that has something | Any shop
        chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = View.GONE
            addView(chipRow)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        sheet.container.addView(chipScroll)

        emptyTv = TextView(context).apply {
            text = "Loading shopping list…"
            textSize = 13f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, dp(6), 0, dp(4))
        }
        sheet.container.addView(emptyTv)

        shopContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        sheet.container.addView(shopContent)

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

                if (!legacyMode) {
                    repository.shopRemoveAsync(removed.id) { ok, err ->
                        mainHandler.post {
                            if (activeSheet == null) return@post
                            if (ok) {
                                loadShop(ignoreThrottle = true)
                            } else {
                                Toast.makeText(context, err ?: "Remove failed", Toast.LENGTH_SHORT).show()
                                loadShop(ignoreThrottle = true)
                            }
                        }
                    }
                    return
                }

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

        footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        sheet.setFooter(footerRow)

        sheet.dialog.show()
        if (legacyMode) {
            loadItems()
        } else {
            loadShop(ignoreThrottle = false)
            mainHandler.postDelayed(autoRefreshRunnable, 300_000L)
        }
    }

    private fun updateCountSubtitle(errHint: String = "") {
        val total = currentItems.size
        val remaining = currentItems.count { !it.completed }
        val base = when {
            total == 0 -> "0 items"
            remaining == total -> "$total items"
            else -> "$remaining of $total items"
        }
        val shop = shopFilter?.let { it.ifEmpty { context.getString(R.string.shop_any) } }
        subtitleTv.text = listOfNotNull(shop, base, errHint.ifBlank { null }).joinToString(" · ")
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
        shopContent.visibility = View.GONE
        footerRow.visibility = View.GONE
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

    private fun loadShop(ignoreThrottle: Boolean) {
        if (shopState == null) {
            subtitleTv.text = "Syncing…"
            syncEmptyState("Loading shopping list…")
        }
        repository.fetchShopAsync(ignoreThrottle = ignoreThrottle) { state, code, err ->
            mainHandler.post {
                if (activeSheet == null) return@post
                if (state == null) {
                    if (code == 400 && err != null && err.contains("no shopping list linked to this user", ignoreCase = true)) {
                        legacyMode = true
                        mainHandler.removeCallbacks(autoRefreshRunnable)
                        loadItems()
                        return@post
                    }
                    if (!err.isNullOrBlank()) {
                        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                    }
                    if (shopState == null) {
                        subtitleTv.text = context.getString(R.string.status_offline)
                        syncEmptyState(err ?: "Shopping list unavailable.")
                    }
                    return@post
                }
                shopState = state
                renderShopState(state)
                onTripStateChanged()
            }
        }
    }

    private fun openMyShopsSheet(state: ShopState) {
        MyShopsDialog(
            context = context,
            repository = repository,
            initialShops = state.markets,
            knownShops = state.known,
            onSaved = {
                activeSheet?.armAutoClose()
                loadShop(ignoreThrottle = true)
            },
            onDismissed = {
                activeSheet?.armAutoClose()
            }
        ).show()
    }

    private fun openPlanTripSheet(state: ShopState) {
        PlanTripDialog(
            context = context,
            repository = repository,
            currentMarkets = state.markets,
            onTripCreated = {
                activeSheet?.armAutoClose()
                loadShop(ignoreThrottle = true)
            },
            onOpenMyShops = {
                openMyShopsSheet(state)
            },
            onDismissed = {
                activeSheet?.armAutoClose()
            }
        ).show()
    }

    /** What the buttons show: shop -> number of items. On a trip the items are already sorted into the shops of the trip. */
    private fun shopCounts(state: ShopState): List<Pair<String, Int>> =
        if (state.trip != null) state.groups.map { it.market to it.items.size }.filter { it.second > 0 }
        else state.shops.map { s -> s to state.items.count { it.market == s } }.filter { it.second > 0 } +
            listOf("" to state.items.count { it.market.isBlank() }).filter { it.second > 0 }

    private fun renderChips(state: ShopState) {
        val counts = shopCounts(state)
        chipRow.removeAllViews()
        if (shopFilter != null && counts.none { it.first == shopFilter }) shopFilter = null
        if (state.trip == null && state.shops.isEmpty() || counts.isEmpty()) {
            shopFilter = null
            chipScroll.visibility = View.GONE
        } else {
            chipScroll.visibility = View.VISIBLE
            val all = listOf<Pair<String?, Int>>(null to counts.sumOf { it.second }) + counts
            all.forEach { (shop, n) ->
                val name = when (shop) { null -> context.getString(R.string.shop_all); "" -> context.getString(R.string.shop_any); else -> shop }
                val chip = PanelSheet.pill(context, "$name  $n", active = shop == shopFilter) {
                    activeSheet?.armAutoClose()
                    shopFilter = shop
                    shopState?.let { renderShopState(it) }
                }.apply { setPadding(dp(14), 0, dp(14), 0) }
                chipRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(8) })
            }
        }
        val f = shopFilter
        addField.hint = if (f.isNullOrEmpty()) context.getString(R.string.shop_add_hint) else context.getString(R.string.shop_add_for, f)
    }

    /** "Should I save Bakery as a new shop?" The item is already on the list, so nothing is lost without an answer. */
    private fun askAboutShop(question: String) {
        if (activeSheet == null) return
        activeSheet?.armAutoClose()
        // "Added bread from the bakery. Should I save ...?" -> only the question
        val q = question.split(Regex("(?<=[.!]) ")).last()
        fun answer(say: String) = repository.shopAnswerAsync(say) { reply, next, err ->
            mainHandler.post {
                if (activeSheet == null) return@post
                if (err != null) Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                else if (next.isNotBlank()) askAboutShop(next)
                else {
                    if (reply.isNotBlank()) Toast.makeText(context, reply, Toast.LENGTH_SHORT).show()
                    loadShop(ignoreThrottle = true)
                }
            }
        }
        AlertDialog.Builder(context)
            .setMessage(q)
            .setPositiveButton(R.string.shop_yes) { _, _ -> answer("yes") }
            .setNegativeButton(R.string.shop_no) { _, _ -> answer("no") }
            .show()
    }

    /** Long press on an item: put it on the list of another shop. */
    private fun chooseShop(anchor: View, uid: String, now: String) {
        val state = shopState ?: return
        activeSheet?.armAutoClose()
        val names = (state.markets + state.shops).distinct()
        PopupMenu(context, anchor).apply {
            names.forEachIndexed { i, s -> menu.add(0, i + 1, i, if (s == now) "✓  $s" else s) }
            menu.add(0, 0, names.size, (if (now.isBlank()) "✓  " else "") + context.getString(R.string.shop_any))
            setOnMenuItemClickListener { mi ->
                val to = names.getOrElse(mi.itemId - 1) { "" }
                if (to != now) repository.shopMoveAsync(uid, to) { ok, err ->
                    mainHandler.post {
                        if (activeSheet == null) return@post
                        if (ok) loadShop(ignoreThrottle = true)
                        else Toast.makeText(context, err ?: "Update failed", Toast.LENGTH_SHORT).show()
                    }
                }
                true
            }
        }.show()
    }

    private fun renderShopState(state: ShopState) {
        renderChips(state)
        footerRow.removeAllViews()
        footerRow.visibility = View.VISIBLE

        val myShopsBtn = PanelSheet.pill(context, context.getString(R.string.shop_my_shops), active = false) {
            activeSheet?.armAutoClose()
            openMyShopsSheet(state)
        }.apply {
            setPadding(dp(14), 0, dp(14), 0)
        }
        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        footerRow.addView(myShopsBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        footerRow.addView(spacer)

        if (state.trip == null) {
            val planBtn = PanelSheet.pill(context, context.getString(R.string.shop_plan_trip), active = true) {
                activeSheet?.armAutoClose()
                openPlanTripSheet(state)
            }.apply {
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(16), 0, dp(16), 0)
            }
            footerRow.addView(planBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))

            shopContent.visibility = View.GONE
            currentItems.clear()
            state.items.filter { shopFilter == null || it.market == shopFilter }.forEach { it ->
                currentItems.add(ShoppingItem(id = it.uid, name = it.text, completed = false, market = it.market))
            }
            adapter.notifyDataSetChanged()
            syncEmptyState()
            updateCountSubtitle()
            return
        }

        val clearBtn = PanelSheet.pill(context, context.getString(R.string.shop_clear_trip), active = false) {
            activeSheet?.armAutoClose()
            repository.shopClearTripAsync { ok, err ->
                mainHandler.post {
                    if (activeSheet == null) return@post
                    if (!ok) {
                        Toast.makeText(context, err ?: "Clear trip failed", Toast.LENGTH_SHORT).show()
                    } else {
                        loadShop(ignoreThrottle = true)
                    }
                }
            }
        }.apply {
            setPadding(dp(14), 0, dp(14), 0)
        }
        footerRow.addView(clearBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))

        recyclerView.visibility = View.GONE
        shopContent.removeAllViews()
        val groups = state.groups.filter { shopFilter == null || it.market == shopFilter }
        val totalGrouped = groups.sumOf { it.items.size }
        val trip = state.trip
        subtitleTv.text = "${trip.date} · $totalGrouped items"

        if (state.warn.isNotEmpty()) {
            state.warn.forEach { msg ->
                shopContent.addView(TextView(context).apply {
                    text = msg
                    textSize = 12f
                    setTextColor(col(R.color.accent))
                    setPadding(dp(4), 0, dp(4), dp(6))
                })
            }
        }

        if (groups.isEmpty() || totalGrouped == 0) {
            if (state.warn.isEmpty()) {
                emptyTv.text = "Shopping list is empty."
                emptyTv.visibility = View.VISIBLE
            } else {
                emptyTv.visibility = View.GONE
            }
            shopContent.visibility = if (state.warn.isNotEmpty()) View.VISIBLE else View.GONE
            return
        }

        emptyTv.visibility = View.GONE
        shopContent.visibility = View.VISIBLE

        groups.forEachIndexed { groupIdx, group ->
            shopContent.addView(TextView(context).apply {
                text = if (shopFilter == null) "${groupIdx + 1}. ${group.market}" else group.market
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col(R.color.fg_primary))
                setPadding(dp(2), if (groupIdx == 0) dp(2) else dp(10), dp(2), dp(6))
            })

            group.items.forEach { item ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setBackgroundResource(R.drawable.bg_tile)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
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

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val label = TextView(context).apply {
                    text = item.text
                    textSize = 14f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                textCol.addView(label)
                if (item.why.isNotBlank()) {
                    textCol.addView(TextView(context).apply {
                        text = item.why
                        textSize = 11.5f
                        setTextColor(col(R.color.fg_muted))
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(2), 0, 0)
                    })
                }
                row.addView(box)
                row.addView(textCol)
                applyItemStyle(box, checkIcon, label, completed = false)

                var busy = false
                row.setOnClickListener { v ->
                    if (busy) return@setOnClickListener
                    busy = true
                    activeSheet?.armAutoClose()
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    applyItemStyle(box, checkIcon, label, completed = true)
                    repository.shopDoneAsync(item.uid, group.market) { ok, err ->
                        mainHandler.post {
                            if (activeSheet == null) return@post
                            if (ok) {
                                loadShop(ignoreThrottle = true)
                            } else {
                                busy = false
                                applyItemStyle(box, checkIcon, label, completed = false)
                                Toast.makeText(context, err ?: "Update failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                row.setOnLongClickListener { v -> chooseShop(v, item.uid, item.market); true }
                shopContent.addView(row)
            }
        }
    }

    private inner class ShoppingAdapter : RecyclerView.Adapter<ShoppingAdapter.VH>() {

        inner class VH(
            val row: LinearLayout,
            val box: FrameLayout,
            val checkIcon: ImageView,
            val label: TextView,
            val shopTag: TextView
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
            val tag = TextView(context).apply {
                textSize = 11.5f
                maxLines = 1
                setTextColor(col(R.color.fg_muted))
                setPadding(dp(10), 0, 0, 0)
            }
            row.addView(tag)
            return VH(row, box, checkIcon, tv, tag)
        }

        override fun getItemCount(): Int = currentItems.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = currentItems[position]
            holder.label.text = item.name
            applyItemStyle(holder.box, holder.checkIcon, holder.label, item.completed)
            // the shop is only written next to the item where items of several shops are mixed
            holder.shopTag.text = item.market
            holder.shopTag.visibility = if (shopFilter == null && item.market.isNotBlank()) View.VISIBLE else View.GONE
            if (legacyMode) holder.row.setOnLongClickListener(null)
            else holder.row.setOnLongClickListener { v ->
                currentItems.getOrNull(holder.bindingAdapterPosition)?.let { chooseShop(v, it.id, it.market) }
                true
            }

            holder.row.setOnClickListener { v ->
                val idx = holder.bindingAdapterPosition
                if (idx == RecyclerView.NO_POSITION || idx >= currentItems.size) return@setOnClickListener
                activeSheet?.armAutoClose()
                val cur = currentItems[idx]
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

                if (!legacyMode) {
                    applyItemStyle(holder.box, holder.checkIcon, holder.label, completed = true)
                    repository.shopDoneAsync(cur.id, "") { ok, err ->
                        mainHandler.post {
                            if (activeSheet == null) return@post
                            if (ok) {
                                loadShop(ignoreThrottle = true)
                            } else {
                                applyItemStyle(holder.box, holder.checkIcon, holder.label, completed = false)
                                Toast.makeText(context, err ?: "Update failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    return@setOnClickListener
                }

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

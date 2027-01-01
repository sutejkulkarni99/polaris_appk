package com.quietpanel.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R

/**
 * The settings in groups. Wide panel: list on the left, one group on the right. Phone: first the list, then one group per page.
 * A group can be locked; [onLocked] then asks for the PIN and calls the given function when it was right.
 */
class SettingsPages(
    private val context: Context,
    private val sheet: PanelSheet.SheetHandle,
    private val wide: Boolean,
    private val title: String,
    private val subtitle: String,
    private val onLocked: (() -> Unit) -> Unit
) {
    class Page(val key: String, val name: String, val icon: Int, val hint: String, val locked: Boolean, val summary: () -> String) {
        lateinit var body: LinearLayout
    }

    private val pages = mutableListOf<Page>()
    private var open: Page? = null
    private var unlocked = false
    private val top = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun dp(v: Int) = PanelSheet.dp(context, v)
    private fun col(id: Int) = PanelSheet.col(context, id)

    fun add(key: String, name: String, icon: Int, hint: String, locked: Boolean = false, summary: () -> String): Page {
        val p = Page(key, name, icon, hint, locked, summary)
        p.body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pages.add(p)
        return p
    }

    /** One framed block of rows inside a group. */
    fun card(p: Page): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_tile)
        setPadding(dp(14), dp(10), dp(14), dp(12))
        p.body.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
    }

    /** Stays above the list (for example "install update"). */
    fun addTop(v: View) { top.addView(v) }

    fun start() {
        sheet.dialog.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK && !wide && open != null) {
                if (ev.action == KeyEvent.ACTION_UP) list()
                true
            } else false
        }
        if (wide) show(pages.first()) else list()
    }

    private fun header(name: String, sub: String?, back: (() -> Unit)?) =
        sheet.setHeader(PanelSheet.header(context, title = name, subtitle = sub, onBack = back, onClose = { sheet.dismiss() }))

    private fun list() {
        open = null
        header(title, subtitle, null)
        sheet.container.removeAllViews()
        (top.parent as? LinearLayout)?.removeView(top)
        sheet.container.addView(top)
        sheet.container.addView(menu())
        sheet.scrollToTop()
    }

    fun show(p: Page) {
        if (p.locked && !unlocked) { onLocked { unlocked = true; show(p) }; return }
        open = p
        sheet.container.removeAllViews()
        if (wide) {
            header(title, subtitle, null)
            sheet.setSide(menu())
            (top.parent as? LinearLayout)?.removeView(top)
            sheet.container.addView(top)
            sheet.container.addView(TextView(context).apply {
                text = p.name; textSize = 19f; typeface = Typeface.DEFAULT_BOLD; setTextColor(col(R.color.fg_primary))
            })
        } else header(p.name, null) { list() }
        sheet.container.addView(TextView(context).apply {
            text = p.hint; textSize = 12.5f; setTextColor(col(R.color.fg_muted)); setPadding(0, dp(2), 0, dp(12))
        })
        sheet.container.addView(p.body)
        sheet.scrollToTop()
    }

    private fun menu(): LinearLayout {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pages.forEach { p ->
            val active = wide && p === open
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(if (wide) 50 else 56)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setBackgroundResource(if (active) R.drawable.bg_pill_active else if (wide) 0 else R.drawable.bg_tile)
                contentDescription = p.name
                setOnClickListener { v -> v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); show(p) }
            }
            row.addView(ImageView(context).apply {
                setImageResource(p.icon)
                ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(col(if (active) R.color.accent else R.color.fg_soft)))
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
            val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            words.addView(TextView(context).apply {
                text = p.name; textSize = 14f; maxLines = 1; setTextColor(col(if (active) R.color.accent else R.color.fg_primary))
            })
            val sub = if (p.locked && !unlocked) context.getString(R.string.set_needs_pin) else p.summary()
            if (sub.isNotBlank()) words.addView(TextView(context).apply {
                text = sub; textSize = 11.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(col(R.color.fg_muted))
            })
            row.addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            box.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(if (wide) 2 else 6) })
        }
        return box
    }
}

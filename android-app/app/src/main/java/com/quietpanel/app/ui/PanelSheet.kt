package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import kotlin.math.min

object PanelSheet {

    private val openHandles = mutableListOf<SheetHandle>()

    fun dismissAll() {
        openHandles.toList().forEach { it.dismiss() }
    }

    class SheetHandle(
        val dialog: Dialog,
        val container: LinearLayout,
        private val headerSlot: LinearLayout,
        private val footerSlot: LinearLayout,
        private val scrollView: ScrollView,
        private val autoCloseMs: Long,
        private val handler: Handler,
        private val autoCloseRunnable: Runnable,
        private val sideSlot: ScrollView? = null
    ) {
        /** A column on the left that stays while the right side scrolls (wide sheets only). */
        fun setSide(view: View) {
            val slot = sideSlot ?: return
            slot.removeAllViews()
            slot.addView(view)
            slot.visibility = View.VISIBLE
        }

        fun setHeader(view: View) {
            headerSlot.removeAllViews()
            headerSlot.addView(
                view,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            headerSlot.visibility = View.VISIBLE
        }

        fun setFooter(view: View) {
            footerSlot.removeAllViews()
            footerSlot.addView(
                view,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            footerSlot.visibility = View.VISIBLE
        }

        fun scrollToTop() {
            scrollView.post { scrollView.scrollTo(0, 0) }
        }

        fun armAutoClose() {
            if (autoCloseMs > 0L) {
                handler.removeCallbacks(autoCloseRunnable)
                handler.postDelayed(autoCloseRunnable, autoCloseMs)
            }
        }

        fun dismiss() {
            handler.removeCallbacks(autoCloseRunnable)
            if (dialog.isShowing) {
                dialog.dismiss()
            }
        }
    }

    fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).toInt()

    fun col(context: Context, id: Int): Int =
        ContextCompat.getColor(context, id)

    fun activePalette(context: Context): DisplayProfileManager.ThemePalette {
        val prefs = PanelPrefs(context)
        return DisplayProfileManager.buildPalette(
            context,
            DisplayProfileManager.DisplayMode.fromKey(prefs.displayMode),
            DisplayProfileManager.AccentTheme.fromKey(prefs.accentTheme)
        )
    }

    fun create(
        context: Context,
        cancelableOnTouchOutside: Boolean = true,
        autoCloseMs: Long = 0L,
        maxWidthDp: Int = 520,
        sideWidthDp: Int = 0,
        onDismissed: (() -> Unit)? = null
    ): SheetHandle {
        val dialog = Dialog(context, R.style.Theme_QuietPanel_Dialog)
        val dm = context.resources.displayMetrics
        val maxW = dp(context, maxWidthDp)
        val widthPx = min(maxW, (dm.widthPixels * 0.92f).toInt())
        val maxH = (dm.heightPixels * 0.90f).toInt()
        val palette = activePalette(context)

        val handler = Handler(Looper.getMainLooper())
        val autoCloseRunnable = Runnable {
            if (dialog.isShowing) dialog.dismiss()
        }

        val frame = FrameLayout(context)
        val cardRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padH = dp(context, 20)
            val padV = dp(context, 18)
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 24).toFloat()
                setColor(palette.cardSurface)
                setStroke(dp(context, 1), palette.borderHairline)
            }
        }

        val headerSlot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val scroll = ScrollView(context).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = true
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val footerSlot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(context, 10), 0, 0)
        }

        cardRoot.addView(
            headerSlot,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        var side: ScrollView? = null
        if (sideWidthDp > 0) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            side = ScrollView(context).apply { overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false }
            row.addView(side, LinearLayout.LayoutParams(dp(context, sideWidthDp), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(context, 18) })
            row.addView(scroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            cardRoot.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            cardRoot.addView(
                scroll,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            )
        }
        cardRoot.addView(
            footerSlot,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        frame.addView(
            cardRoot,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                if (sideWidthDp > 0) FrameLayout.LayoutParams.MATCH_PARENT else FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        dialog.setContentView(frame)
        dialog.setCanceledOnTouchOutside(cancelableOnTouchOutside)
        dialog.window?.apply {
            setLayout(widthPx, if (sideWidthDp > 0) maxH else WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        cardRoot.post {
            if (cardRoot.height > maxH) {
                dialog.window?.setLayout(widthPx, maxH)
            }
        }

        cardRoot.alpha = 0f
        cardRoot.scaleX = 0.96f
        cardRoot.scaleY = 0.96f
        dialog.setOnShowListener {
            cardRoot.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        val handle = SheetHandle(dialog, content, headerSlot, footerSlot, scroll, autoCloseMs, handler, autoCloseRunnable, side)
        openHandles.add(handle)
        dialog.setOnDismissListener {
            handler.removeCallbacks(autoCloseRunnable)
            openHandles.remove(handle)
            onDismissed?.invoke()
        }
        if (autoCloseMs > 0L) {
            handle.armAutoClose()
        }
        return handle
    }

    fun header(
        context: Context,
        title: String,
        subtitle: String? = null,
        onBack: (() -> Unit)? = null,
        trailingViews: List<View> = emptyList(),
        onClose: () -> Unit
    ): LinearLayout {
        val palette = activePalette(context)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(context, 12))
        }
        if (onBack != null) {
            val backBtn = iconButton(context, R.drawable.ic_back, context.getString(R.string.btn_back), onBack)
            row.addView(backBtn, LinearLayout.LayoutParams(dp(context, 38), dp(context, 36)).apply {
                marginEnd = dp(context, 10)
            })
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(context).apply {
            text = title
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.fgPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!subtitle.isNullOrBlank()) {
            titleCol.addView(TextView(context).apply {
                text = subtitle
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(palette.fgMuted)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        row.addView(titleCol)

        trailingViews.forEach { tv ->
            val lp = (tv.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(context, 36))
            lp.marginEnd = dp(context, 6)
            row.addView(tv, lp)
        }

        val closeBtn = iconButton(context, R.drawable.ic_close, context.getString(R.string.btn_close), onClose)
        row.addView(closeBtn, LinearLayout.LayoutParams(dp(context, 38), dp(context, 36)))
        return row
    }

    fun iconButton(
        context: Context,
        iconRes: Int,
        desc: String,
        onClick: () -> Unit
    ): ImageButton = ImageButton(context).apply {
        setImageResource(iconRes)
        setBackgroundResource(R.drawable.bg_pill)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val p = dp(context, 8)
        setPadding(p, p, p, p)
        contentDescription = desc
        setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }

    fun sectionTitle(context: Context, text: String, topDp: Int = 12): TextView {
        val palette = activePalette(context)
        return TextView(context).apply {
            this.text = text
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.fgMuted)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(context, topDp)
                bottomMargin = dp(context, 6)
            }
        }
    }

    fun pill(
        context: Context,
        label: String,
        active: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        val palette = activePalette(context)
        return TextView(context).apply {
            text = label
            textSize = 12.5f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 999).toFloat()
                if (active) {
                    setColor(palette.accentDim)
                    setStroke(dp(context, 1), Color.argb(120, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent)))
                } else {
                    setColor(palette.elevatedSurface)
                    setStroke(dp(context, 1), palette.borderHairline)
                }
            }
            setTextColor(if (active) palette.accent else palette.fgSoft)
            setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }
    }
}

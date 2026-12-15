package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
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
import kotlin.math.min

object PanelSheet {

    class SheetHandle(
        val dialog: Dialog,
        val container: LinearLayout,
        private val autoCloseMs: Long,
        private val handler: Handler,
        private val autoCloseRunnable: Runnable
    ) {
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

    fun create(
        context: Context,
        cancelableOnTouchOutside: Boolean = true,
        autoCloseMs: Long = 0L,
        onDismissed: (() -> Unit)? = null
    ): SheetHandle {
        val dialog = Dialog(context, R.style.Theme_QuietPanel_Dialog)
        val dm = context.resources.displayMetrics
        val maxW = dp(context, 520)
        val widthPx = min(maxW, (dm.widthPixels * 0.92f).toInt())

        val handler = Handler(Looper.getMainLooper())
        val autoCloseRunnable = Runnable {
            if (dialog.isShowing) dialog.dismiss()
        }

        val frame = FrameLayout(context)
        val scroll = ScrollView(context).apply {
            setBackgroundResource(R.drawable.bg_sheet)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(context, 20)
            setPadding(p, p, p, p)
        }
        scroll.addView(
            content,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )
        frame.addView(
            scroll,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )

        dialog.setContentView(frame)
        dialog.setCanceledOnTouchOutside(cancelableOnTouchOutside)
        dialog.window?.apply {
            setLayout(widthPx, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setOnDismissListener {
            handler.removeCallbacks(autoCloseRunnable)
            onDismissed?.invoke()
        }

        scroll.alpha = 0f
        scroll.scaleX = 0.96f
        scroll.scaleY = 0.96f
        dialog.setOnShowListener {
            scroll.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        val handle = SheetHandle(dialog, content, autoCloseMs, handler, autoCloseRunnable)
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
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(context, 12))
        }
        if (onBack != null) {
            val backBtn = iconButton(context, R.drawable.ic_back, "Back", onBack)
            row.addView(backBtn, LinearLayout.LayoutParams(dp(context, 36), dp(context, 34)).apply {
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
            setTextColor(ContextCompat.getColor(context, R.color.fg_primary))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!subtitle.isNullOrBlank()) {
            titleCol.addView(TextView(context).apply {
                text = subtitle
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(ContextCompat.getColor(context, R.color.fg_muted))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        row.addView(titleCol)

        trailingViews.forEach { tv ->
            val lp = (tv.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(context, 34))
            lp.marginEnd = dp(context, 6)
            row.addView(tv, lp)
        }

        val closeBtn = iconButton(context, R.drawable.ic_close, "Close", onClose)
        row.addView(closeBtn, LinearLayout.LayoutParams(dp(context, 36), dp(context, 34)))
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
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }

    fun sectionTitle(context: Context, text: String, topDp: Int = 12): TextView = TextView(context).apply {
        this.text = text
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ContextCompat.getColor(context, R.color.fg_muted))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, topDp)
            bottomMargin = dp(context, 6)
        }
    }

    fun pill(
        context: Context,
        label: String,
        active: Boolean = false,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        textSize = 12.5f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
        setTextColor(ContextCompat.getColor(context, if (active) R.color.accent else R.color.fg_soft))
        setPadding(dp(context, 12), dp(context, 7), dp(context, 12), dp(context, 7))
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }
}

package com.quietpanel.app.ui

import android.content.Context
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.quietpanel.app.R

/** Row with the four figures and "Off". Used in the setup and in the settings. */
object AvatarPicker {
    fun row(context: Context, initial: String, onPick: (String) -> Unit): LinearLayout {
        fun dp(v: Int): Int = PanelSheet.dp(context, v)
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        wrap.addView(TextView(context).apply {
            text = context.getString(R.string.avatar_title)
            textSize = 12f
            setTextColor(PanelSheet.col(context, R.color.fg_muted))
            setPadding(0, 0, 0, dp(6))
        })
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val tiles = mutableListOf<Triple<String, View, TextView>>()
        var current = initial
        fun sync() {
            tiles.forEach { (key, tile, label) ->
                val active = key == current
                tile.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                label.setTextColor(PanelSheet.col(context, if (active) R.color.accent else R.color.fg_soft))
            }
        }
        fun add(key: String, label: String, picture: View?) {
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(6), dp(4), dp(6))
                contentDescription = label
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    current = key
                    sync()
                    onPick(key)
                }
            }
            if (picture != null) tile.addView(picture, LinearLayout.LayoutParams(dp(58), dp(58)))
            val tv = TextView(context).apply {
                text = label
                textSize = 11f
                gravity = Gravity.CENTER
                maxLines = 1
            }
            tile.addView(tv)
            tiles.add(Triple(key, tile, tv))
            row.addView(tile, LinearLayout.LayoutParams(0, dp(88), 1f).apply { if (key != "off") marginEnd = dp(6) })
        }
        AvatarArt.Kind.values().forEach { k -> add(k.key, k.label, AvatarView(context).apply { setPicture(k) }) }
        add("off", context.getString(R.string.avatar_off), null)
        sync()
        wrap.addView(row)
        return wrap
    }
}

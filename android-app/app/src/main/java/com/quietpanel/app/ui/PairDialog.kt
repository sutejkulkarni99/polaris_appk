package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository

class PairDialog(
    private val context: Context,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val onPaired: (Set<String>) -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private val main = Handler(Looper.getMainLooper())
    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        var pairedDone = false
        val sheet = PanelSheet.create(
            context = context,
            cancelableOnTouchOutside = true,
            onDismissed = {
                main.removeCallbacksAndMessages(null)
                if (!pairedDone) onDismissed()
            }
        )

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = context.getString(R.string.link_title),
                subtitle = null,
                onClose = { sheet.dismiss() }
            )
        )

        fun field(hint: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText = EditText(context).apply {
            setText(value)
            this.hint = hint
            textSize = 13.5f
            setSingleLine(true)
            inputType = type
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        card.addView(TextView(context).apply {
            text = context.getString(R.string.link_server_url)
            textSize = 12f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, 0, 0, dp(6))
        })
        val editUrl = field(
            PanelPrefs.BUILTIN_URLS.first(),
            prefs.serverUrl.ifBlank { PanelPrefs.BUILTIN_URLS.first() },
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        ).apply { typeface = Typeface.MONOSPACE }
        card.addView(editUrl, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
            bottomMargin = dp(10)
        })

        card.addView(TextView(context).apply {
            text = context.getString(R.string.link_device_name)
            textSize = 12f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, 0, 0, dp(6))
        })
        val editName = field("op6t", defaultDeviceName(prefs)).apply {
            typeface = Typeface.MONOSPACE
        }
        card.addView(editName, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
            bottomMargin = dp(4)
        })
        card.addView(TextView(context).apply {
            text = context.getString(R.string.link_name_hint)
            textSize = 11.5f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, 0, 0, dp(10))
        })

        card.addView(TextView(context).apply {
            text = context.getString(R.string.link_code)
            textSize = 12f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, 0, 0, dp(6))
        })
        val editCode = field("123456", "", InputType.TYPE_CLASS_NUMBER).apply {
            typeface = Typeface.MONOSPACE
            filters = arrayOf(InputFilter.LengthFilter(6))
        }
        card.addView(editCode, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)))

        val errTv = TextView(context).apply {
            textSize = 12f
            setTextColor(col(R.color.danger_text))
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(errTv)
        sheet.container.addView(card)

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelBtn = PanelSheet.pill(context, context.getString(R.string.btn_cancel), active = false) {
            sheet.dismiss()
        }.apply { setPadding(dp(16), 0, dp(16), 0) }
        lateinit var linkBtn: TextView
        linkBtn = PanelSheet.pill(context, context.getString(R.string.link_submit), active = true) {
            val url = editUrl.text.toString().trim()
            val name = editName.text.toString().trim()
            val code = editCode.text.toString().trim()
            if (url.isBlank() || name.isBlank() || code.length != 6) {
                errTv.text = "Enter server URL, device name, and 6-digit code."
                errTv.visibility = View.VISIBLE
                return@pill
            }
            errTv.visibility = View.GONE
            linkBtn.isEnabled = false
            linkBtn.text = "Linking…"
            repository.pairDeviceAsync(url, code, name) { res ->
                main.post {
                    if (!res.ok) {
                        linkBtn.isEnabled = true
                        linkBtn.text = context.getString(R.string.link_submit)
                        errTv.text = res.error
                        errTv.visibility = View.VISIBLE
                        return@post
                    }
                    prefs.serverUrl = url
                    prefs.panelToken = res.token
                    prefs.deviceId = res.deviceId
                    prefs.accountUserJson = res.userJson?.toString().orEmpty()
                    prefs.experimentOff = res.experimentOff
                    prefs.needsRelink = false

                    repository.fetchProfileAsync { settings, _, _ ->
                        val applied = if (settings != null) prefs.applyProfile(settings) else emptySet()
                        main.post {
                            pairedDone = true
                            sheet.dismiss()
                            onPaired(applied)
                        }
                    }
                }
            }
        }.apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(20), 0, dp(20), 0)
        }
        footer.addView(cancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(8) })
        footer.addView(linkBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        sheet.setFooter(footer)
        sheet.dialog.show()
    }

    companion object {
        fun defaultDeviceName(prefs: PanelPrefs): String {
            if (prefs.deviceId.isNotBlank() && prefs.deviceId != "panel") {
                return prefs.deviceId.take(24)
            }
            return Build.MODEL
                .lowercase()
                .replace(' ', '-')
                .replace(Regex("[^a-z0-9_-]"), "")
                .take(24)
                .ifBlank { "panel" }
        }
    }
}

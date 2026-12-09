package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.SmartDevice
import com.quietpanel.app.databinding.DialogSmartHomeBinding

class SmartHomeDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onBackToControls: () -> Unit,
    private val onRefreshNeeded: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun show(devices: List<SmartDevice>) {
        val b = DialogSmartHomeBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_QuietPanel_Dialog).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.TOP)
            }
        }

        val density = context.resources.displayMetrics.density
        b.homeDevicesContainer.removeAllViews()
        val list = devices.ifEmpty {
            listOf(
                SmartDevice("lamp1", "Lamp 1", "Tapo L530 · Standby", false, false),
                SmartDevice("lamp2", "Lamp 2", "Tapo L530 · Standby", false, false)
            )
        }

        list.forEachIndexed { idx, device ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding((12 * density).toInt(), (16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt())
                setBackgroundResource(if (device.isOn) R.drawable.bg_pill_active else R.drawable.bg_tile)
                alpha = if (device.interactive) 1f else 0.72f
                layoutParams = LinearLayout.LayoutParams(0, (108 * density).toInt(), 1f).apply {
                    if (idx < list.lastIndex) marginEnd = (10 * density).toInt()
                }
            }

            val icon = ImageView(context).apply {
                setImageResource(R.drawable.ic_bulb)
                val s = (28 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(s, s)
            }
            val title = TextView(context).apply {
                text = device.name
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.fg_primary))
                setPadding(0, (6 * density).toInt(), 0, (2 * density).toInt())
            }
            val sub = TextView(context).apply {
                text = device.subtitle
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(context, if (device.isOn) R.color.accent else R.color.fg_muted))
            }

            card.addView(icon)
            card.addView(title)
            card.addView(sub)

            card.setOnClickListener {
                repository.toggleSmartDeviceAsync(device) { ok, err ->
                    mainHandler.post {
                        if (ok) {
                            dialog.dismiss()
                            onRefreshNeeded()
                        } else if (!err.isNullOrBlank()) {
                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }

            b.homeDevicesContainer.addView(card)
        }

        b.btnHomeBack.setOnClickListener {
            dialog.dismiss()
            onBackToControls()
        }
        b.btnHomeClose.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }
}

package com.quietpanel.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.PowerManager
import com.quietpanel.app.data.CrashReporter
import com.quietpanel.app.data.PanelPrefs

class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = PanelPrefs(context)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val screenOn = pm?.isInteractive ?: false
                if (confirmIntent != null && screenOn && prefs.isDev) {
                    try {
                        confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(confirmIntent)
                        return
                    } catch (_: Exception) {
                    }
                }
                prefs.pendingUpdateNeedsTap = true
                context.sendBroadcast(Intent(ACTION_UPDATE_STATE_CHANGED).setPackage(context.packageName))
            }

            PackageInstaller.STATUS_SUCCESS -> {
                prefs.pendingUpdateNeedsTap = false
                prefs.pendingUpdateVersion = ""
                prefs.pendingUpdateCode = 0
                context.sendBroadcast(Intent(ACTION_UPDATE_STATE_CHANGED).setPackage(context.packageName))
            }

            else -> {
                CrashReporter.install(context)
                CrashReporter.report("ota_install_failed", "status=$status msg=$message")
                prefs.pendingUpdateNeedsTap = true
                context.sendBroadcast(Intent(ACTION_UPDATE_STATE_CHANGED).setPackage(context.packageName))
            }
        }
    }

    companion object {
        const val ACTION_UPDATE_STATE_CHANGED = "com.quietpanel.app.ACTION_UPDATE_STATE_CHANGED"
    }
}

package com.quietpanel.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.quietpanel.app.data.CrashReporter
import com.quietpanel.app.data.PanelPrefs

class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        CrashReporter.install(context)
        val prefs = PanelPrefs(context)
        val oldVer = prefs.lastInstalledVersionName.ifBlank {
            if (prefs.lastInstalledVersionCode > 0L) prefs.lastInstalledVersionCode.toString() else "?"
        }
        val pkgInfo = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: Exception) {
            null
        }
        val newCode = pkgInfo?.longVersionCode ?: 0L
        val newVer = pkgInfo?.versionName ?: newCode.toString()

        CrashReporter.report("ota_ok", "ota_ok $oldVer→$newVer")
        prefs.lastInstalledVersionCode = newCode
        prefs.lastInstalledVersionName = newVer
        prefs.pendingUpdateNeedsTap = false
        if (newCode <= 0L || prefs.pendingUpdateCode <= 0 || newCode != prefs.pendingUpdateCode.toLong()) {
            prefs.pendingUpdateVersion = ""
            prefs.pendingUpdateCode = 0
            prefs.pendingUpdateNotes = ""
        }
        prefs.pendingUpdateDismissedAtMs = 0L

        val launch = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            context.startActivity(launch)
        } catch (_: Exception) {
        }
    }
}

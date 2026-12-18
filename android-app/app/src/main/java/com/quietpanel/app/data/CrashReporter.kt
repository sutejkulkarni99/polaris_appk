package com.quietpanel.app.data

import android.content.Context
import android.util.Log
import org.json.JSONObject

object CrashReporter {
    private const val PREF_NAME = "qp_crash"
    private const val KEY_PENDING = "pending"
    private var appContext: Context? = null
    private var installed = false

    fun install(context: Context) {
        appContext = context.applicationContext
        if (installed) return
        installed = true
        val ctx = context.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val stack = Log.getStackTraceString(throwable).take(12000)
                val json = JSONObject()
                    .put("ts", System.currentTimeMillis())
                    .put("thread", thread.name)
                    .put("stack", stack)
                ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_PENDING, json.toString())
                    .commit()
            } catch (_: Exception) {
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun sendPending(repository: PanelRepository, prefs: PanelPrefs) {
        val ctx = appContext ?: return
        val sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_PENDING, null) ?: return
        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            sp.edit().remove(KEY_PENDING).apply()
            return
        }
        repository.postCrashAsync(json) { ok ->
            if (ok) {
                sp.edit().remove(KEY_PENDING).apply()
            }
        }
    }
}

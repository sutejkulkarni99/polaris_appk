package com.quietpanel.app.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

object CrashReporter {
    private const val PREF_NAME = "qp_crash"
    private const val KEY_PENDING = "pending"
    private const val KEY_EVENTS = "pending_events"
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

    fun report(tag: String, message: String, repository: PanelRepository? = null) {
        val payload = JSONObject()
            .put("ts", System.currentTimeMillis())
            .put("thread", tag)
            .put("stack", "[$tag] $message".take(2000))
        if (repository != null) {
            repository.postCrashAsync(payload) { ok ->
                if (!ok) queueEvent(payload)
            }
        } else {
            queueEvent(payload)
        }
    }

    private fun queueEvent(payload: JSONObject) {
        val ctx = appContext ?: return
        try {
            val sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val arr = try {
                JSONArray(sp.getString(KEY_EVENTS, "[]") ?: "[]")
            } catch (_: Exception) {
                JSONArray()
            }
            val bounded = JSONArray()
            val start = (arr.length() - 19).coerceAtLeast(0)
            for (i in start until arr.length()) {
                bounded.put(arr.opt(i))
            }
            bounded.put(payload)
            sp.edit().putString(KEY_EVENTS, bounded.toString()).apply()
        } catch (_: Exception) {
        }
    }

    fun sendPending(repository: PanelRepository, prefs: PanelPrefs) {
        val ctx = appContext ?: return
        val sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_PENDING, null)
        if (raw != null) {
            val json = try {
                JSONObject(raw)
            } catch (_: Exception) {
                sp.edit().remove(KEY_PENDING).apply()
                null
            }
            if (json != null) {
                repository.postCrashAsync(json) { ok ->
                    if (ok) {
                        sp.edit().remove(KEY_PENDING).apply()
                    }
                }
            }
        }

        val eventsRaw = sp.getString(KEY_EVENTS, null) ?: return
        val arr = try {
            JSONArray(eventsRaw)
        } catch (_: Exception) {
            sp.edit().remove(KEY_EVENTS).apply()
            return
        }
        if (arr.length() == 0) {
            sp.edit().remove(KEY_EVENTS).apply()
            return
        }
        sp.edit().remove(KEY_EVENTS).apply()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            repository.postCrashAsync(item) { ok ->
                if (!ok) queueEvent(item)
            }
        }
    }
}

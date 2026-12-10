package com.quietpanel.app.voice

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** Tiny fallback when Polaris can't be reached: timers and the time. Everything else needs Polaris. */
object OfflineRules {
    private val NUM = mapOf("a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "forty-five" to 45, "sixty" to 60)
    private val DUR = Regex("(\\d+|[a-z-]+)\\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\\b")

    fun handle(text: String): Pair<String, JSONArray>? {
        val t = text.lowercase(Locale.US)
        if (Regex("\\b(cancel|stop|delete|clear)\\b.*\\btimers?\\b").containsMatchIn(t))
            return "Timers cancelled." to JSONArray().put(JSONObject().put("type", "timer_cancel").put("label", ""))
        if (Regex("\\bhow (much|long)\\b.*\\b(left|remaining)\\b").containsMatchIn(t))
            return "" to JSONArray().put(JSONObject().put("type", "timer_query").put("label", ""))
        if (Regex("\\btimer\\b|\\bcount ?down\\b").containsMatchIn(t)) {
            var secs = 0L
            if (t.contains("half an hour")) secs += 1800
            DUR.findAll(t).forEach { m ->
                val n = m.groupValues[1].toLongOrNull() ?: NUM[m.groupValues[1]]?.toLong() ?: 0L
                secs += when (m.groupValues[2][0]) { 'h' -> n * 3600; 'm' -> n * 60; else -> n }
            }
            if (secs <= 0) return null
            return "Timer set for ${TimeKeeper.human(secs * 1000)}." to
                JSONArray().put(JSONObject().put("type", "timer_add").put("seconds", secs).put("label", ""))
        }
        if (Regex("\\bwhat time\\b|\\bthe time\\b").containsMatchIn(t)) {
            val c = Calendar.getInstance()
            return String.format(Locale.US, "It's %02d:%02d.", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)) to JSONArray()
        }
        return null
    }
}

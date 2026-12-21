package com.quietpanel.app.voice

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** Tiny fallback when Polaris can't be reached: timers and the time. Everything else needs Polaris. */
object OfflineRules {
    private val NUM = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "forty-five" to 45, "sixty" to 60,
        "ein" to 1, "eine" to 1, "eins" to 1, "zwei" to 2, "drei" to 3, "vier" to 4, "fünf" to 5, "fuenf" to 5, "sechs" to 6, "sieben" to 7,
        "acht" to 8, "neun" to 9, "zehn" to 10, "fünfzehn" to 15, "fuenfzehn" to 15, "zwanzig" to 20, "dreißig" to 30, "dreissig" to 30,
        "fünfundvierzig" to 45, "fuenfundvierzig" to 45, "sechzig" to 60
    )
    private val DUR = Regex("(\\d+|[a-zäöüß-]+)\\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?|stunden?|std|minuten?|sekunden?|sek)\\b")

    fun handle(text: String, lang: String = "en"): Pair<String, JSONArray>? {
        val isDe = lang == "de"
        val t = text.lowercase(if (isDe) Locale.GERMAN else Locale.US)
        if (Regex("\\b(pause|hold|pausieren|anhalten)\\b.*\\btimers?\\b|\\btimers?\\b.*\\b(pause|hold|pausieren|anhalten)\\b").containsMatchIn(t))
            return (if (isDe) "Timer pausiert." else "Timer paused.") to JSONArray().put(JSONObject().put("type", "timer_pause").put("label", ""))
        if (Regex("\\b(resume|continue|fortsetzen|weiter)\\b.*\\btimers?\\b|\\btimers?\\b.*\\b(resume|continue|fortsetzen|weiter)\\b").containsMatchIn(t))
            return (if (isDe) "Timer läuft weiter." else "Timer resumed.") to JSONArray().put(JSONObject().put("type", "timer_resume").put("label", ""))
        if (Regex("\\b(cancel|delete|clear|löschen|loeschen|abbrechen)\\b.*\\balarms?\\b|\\bwecker\\b.*\\b(löschen|loeschen|abbrechen|aus)\\b").containsMatchIn(t))
            return (if (isDe) "Wecker gelöscht." else "Alarms cancelled.") to JSONArray().put(JSONObject().put("type", "alarm_cancel"))
        if (Regex("\\b(cancel|stop|delete|clear|abbruch|abbrechen|stopp|stoppen|löschen|loeschen|beenden)\\b.*\\btimers?\\b|\\btimer\\b.*\\b(cancel|stop|delete|clear|abbruch|abbrechen|stopp|stoppen|löschen|loeschen|beenden)\\b").containsMatchIn(t))
            return (if (isDe) "Timer abgebrochen." else "Timers cancelled.") to JSONArray().put(JSONObject().put("type", "timer_cancel").put("label", ""))
        if (Regex("\\bhow (much|long)\\b.*\\b(left|remaining)\\b|\\bwie (lange|viel)\\b.*\\b(noch|übrig|uebrig|verbleibend|rest)\\b").containsMatchIn(t))
            return "" to JSONArray().put(JSONObject().put("type", "timer_query").put("label", ""))
        if (Regex("\\btimer\\b|\\bcount ?down\\b|\\beieruhr\\b").containsMatchIn(t)) {
            var secs = 0L
            if (t.contains("half an hour") || t.contains("halbe stunde")) secs += 1800
            if (t.contains("viertelstunde")) secs += 900
            DUR.findAll(t).forEach { m ->
                val n = m.groupValues[1].toLongOrNull() ?: NUM[m.groupValues[1]]?.toLong() ?: 0L
                val u = m.groupValues[2]
                secs += when {
                    u.startsWith("h") || u.startsWith("st") -> n * 3600L
                    u.startsWith("m") -> n * 60L
                    else -> n
                }
            }
            if (secs <= 0) return null
            val msg = if (isDe) "Timer gestellt auf ${TimeKeeper.human(secs * 1000)}." else "Timer set for ${TimeKeeper.human(secs * 1000)}."
            return msg to JSONArray().put(JSONObject().put("type", "timer_add").put("seconds", secs).put("label", ""))
        }
        if (Regex("\\bwhat time\\b|\\bthe time\\b|\\bwie spät\\b|\\bwie spaet\\b|\\buhrzeit\\b").containsMatchIn(t)) {
            val c = Calendar.getInstance()
            val h = c.get(Calendar.HOUR_OF_DAY)
            val m = c.get(Calendar.MINUTE)
            val msg = if (isDe) String.format(Locale.GERMAN, "Es ist %02d:%02d Uhr.", h, m) else String.format(Locale.US, "It's %02d:%02d.", h, m)
            return msg to JSONArray()
        }
        if (Regex("\\bgood morning\\b|\\bguten morgen\\b").containsMatchIn(t)) {
            val c = Calendar.getInstance()
            val h = c.get(Calendar.HOUR_OF_DAY)
            val m = c.get(Calendar.MINUTE)
            val msg = if (isDe) {
                String.format(Locale.GERMAN, "Guten Morgen. Es ist %02d:%02d Uhr. Polaris ist gerade offline.", h, m)
            } else {
                String.format(Locale.US, "Good morning. It's %02d:%02d. Polaris is offline right now.", h, m)
            }
            return msg to JSONArray()
        }
        return null
    }
}

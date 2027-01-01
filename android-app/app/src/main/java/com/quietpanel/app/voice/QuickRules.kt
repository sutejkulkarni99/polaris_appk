package com.quietpanel.app.voice

import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Simple things the panel answers by itself: timers, time and date, sums, and the shopping list.
 * The whole sentence must fit a rule. Everything else returns null and goes to Polaris, so nothing is guessed here.
 * No Android code, so it can be tested alone.
 */
object QuickRules {
    sealed class Op {
        data class TimerAdd(val seconds: Long, val label: String) : Op()
        object TimerCancel : Op()
        object TimerQuery : Op()
        data class ShopAdd(val text: String) : Op()
    }

    data class Answer(val topic: String, val reply: String, val op: Op? = null, val end: Boolean = false)

    /** [topic] = what the last answer of the panel was about (only while the talk is still open), [timers] = running timers, [online] = Polaris can be asked */
    fun handle(heard: String, topic: String = "", timers: Int = 0, now: Calendar = Calendar.getInstance(), online: Boolean = false): Answer? {
        val t = clean(heard)
        if (t.isBlank() || t.length > 160) return null
        return timer(t, timers) ?: clock(t, now) ?: sum(t) ?: shopping(t, topic, online) ?: closing(t, topic)
    }

    fun clean(heard: String): String {
        var t = heard.lowercase(Locale.US).replace('’', '\'').replace(Regex("[.!?;:]+(\\s|$)"), " ").replace(Regex("\\s+"), " ").trim().trim(',').trim()
        val lead = Regex("^(?:(?:hey|hi|ok|okay|so|um|uh|well|alright|all right|please|now)[, ]+|(?:polaris|solaris)[, ]+|(?:can|could|would|will) you (?:please )?|please )")
        var n = 0
        while (n++ < 5) { val s = t.replaceFirst(lead, ""); if (s == t) break; t = s.trim() }
        return t.replace(Regex("[, ]+(?:please|thanks|thank you|polaris)$"), "").trim()
    }

    // ------------------------------------------------ numbers
    private val ONES = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen",
        "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen").withIndex().associate { it.value to it.index }
    private val TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fourty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)

    /** "25", "1,200", "3.5", "twenty five", "two hundred and ten"; null = not a number */
    fun number(s: String): Double? {
        val t = s.trim()
        if (Regex("-?\\d{1,3}(,\\d{3})+(\\.\\d+)?").matches(t)) return t.replace(",", "").toDoubleOrNull()
        if (Regex("-?\\d{1,9}(\\.\\d{1,6})?").matches(t)) return t.toDoubleOrNull()
        var total = 0; var cur = 0; var any = false; var last = ""
        for (w in t.replace('-', ' ').split(' ').filter { it.isNotBlank() }) {
            when {
                w == "and" -> if (last != "hundred" && last != "thousand") return null
                w == "a" && !any -> { cur = 1; any = true }
                w in ONES -> {
                    if (last in ONES || (last in TENS && (ONES.getValue(w) !in 1..9)) || last == "a") return null
                    cur += ONES.getValue(w); any = true
                }
                w in TENS -> { if (last in ONES || last in TENS || last == "a") return null; cur += TENS.getValue(w); any = true }
                w == "hundred" -> { if (!any || cur !in 1..99) return null; cur *= 100 }
                w == "thousand" -> { if (!any || cur == 0) return null; total += cur * 1000; cur = 0 }
                else -> return null
            }
            last = w
        }
        return if (any && last != "and" && last != "a") (total + cur).toDouble() else null
    }

    /** "ten minutes", "1 hour and 30 minutes", "an hour and a half", "half an hour"; null if anything is left over */
    fun seconds(s: String): Long? {
        var t = " " + s.trim() + " "
        var sum = 0.0
        fun take(r: Regex, v: (MatchResult) -> Double?): Boolean {
            val m = r.find(t) ?: return true
            val x = v(m) ?: return false
            sum += x; t = t.replaceRange(m.range, " ")
            return true
        }
        take(Regex(" (?:an|one|1) hour and a half ")) { 5400.0 }
        take(Regex(" (?:a|one|1) minute and a half ")) { 90.0 }
        take(Regex(" (?:a )?half (?:an |a )?hour ")) { 1800.0 }
        take(Regex(" (?:a )?half (?:a )?minute ")) { 30.0 }
        take(Regex(" (?:a )?quarter of an hour ")) { 900.0 }
        val unit = Regex(" (?:and )?([a-z0-9.\\- ]+?) ?(hours?|hrs?|minutes?|mins?|seconds?|secs?) ")
        var n = 0
        while (n++ < 4 && unit.containsMatchIn(t)) {
            val ok = take(unit) { m ->
                val w = m.groupValues[1].trim()
                val x = if (w == "a" || w == "an") 1.0 else number(w)
                x?.times(when (m.groupValues[2][0]) { 'h' -> 3600.0; 'm' -> 60.0; else -> 1.0 })
            }
            if (!ok) return null
        }
        if (t.replace(" and ", " ").isNotBlank()) return null
        return sum.roundToLong().takeIf { it in 1..86_400 }
    }

    fun human(sec: Long): String {
        val h = sec / 3600; val m = sec % 3600 / 60; val s = sec % 60
        fun p(n: Long, w: String) = if (n == 0L) null else "$n $w" + if (n == 1L) "" else "s"
        return listOfNotNull(p(h, "hour"), p(m, "minute"), p(s, "second")).joinToString(" and ")
    }

    // ------------------------------------------------ timers
    private const val MAKE = "(?:set|start|make|create|give me|put on|i need|begin)"
    private val T1 = Regex("^$MAKE?(?: me)? ?(?:an? |another |the )?(?:new )?(?:([a-z]+) )??timer (?:for|of|to|with) (.+)$")
    private val T2 = Regex("^$MAKE(?: me)? (?:an? |another )?(.+?)[ -]timer(?: for (?:the |my )?([a-z ]{2,24}))?$")

    private fun timer(t: String, running: Int): Answer? {
        if (Regex("^(?:cancel|stop|delete|clear|remove|turn off|switch off|end) (?:my |the |all |all my |all the |all of the )?timers?$").matches(t))
            return Answer("timer", if (running == 1) "Timer cancelled." else "Timers cancelled.", Op.TimerCancel)
        if (running > 0 && Regex("^how (?:much time|much|long|many minutes)(?: is| are| do i have| do we have)?(?: still)? (?:left|remaining)(?: on| for| of)?(?: my| the)?(?: timers?)?$|^how long (?:does|will|is) (?:the|my) timer.*$").matches(t))
            return Answer("timer", "", Op.TimerQuery)
        T1.find(t)?.let { m ->
            var rest = m.groupValues[2]; var label = m.groupValues[1].takeUnless { it in NO_LABEL }.orEmpty()
            var sec = seconds(rest)
            if (sec == null) Regex("^(.+?) (?:for|called|named) (?:the |my )?([a-z ]{2,24})$").find(rest)?.let { k -> rest = k.groupValues[1]; sec = seconds(rest); if (sec != null) label = k.groupValues[2] }
            sec?.let { return made(it, label) }
        }
        T2.find(t)?.let { m -> seconds(m.groupValues[1].replace('-', ' ').replace(Regex("\\b(\\d+|[a-z]+) (hour|minute|second)$"), "$1 $2s"))?.let { return made(it, m.groupValues[2]) } }
        return null
    }
    private val NO_LABEL = setOf("new", "a", "an", "the", "my", "another", "second", "me")
    private fun made(sec: Long, label: String): Answer {
        val l = label.trim()
        return Answer("timer", "Timer set for ${human(sec)}" + (if (l.isBlank()) "." else ", $l."), Op.TimerAdd(sec, l))
    }

    // ------------------------------------------------ time and date
    private fun clock(t: String, c: Calendar): Answer? {
        if (Regex("^(?:what time is it|what's the time|what is the time|whats the time|tell me the time|do you know what time it is|what time do we have)(?: now| right now| please)?$").matches(t))
            return Answer("clock", String.format(Locale.US, "It's %02d:%02d.", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)))
        if (Regex("^(?:what's|what is|whats|tell me) (?:the date|today's date|the date today|the day today|today's day)$|^what (?:day|date|day of the week) (?:is it|is today|do we have)(?: today)?$|^which day is (?:it|today)(?: today)?$").matches(t)) {
            val day = c.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.US); val mon = c.getDisplayName(Calendar.MONTH, Calendar.LONG, Locale.US)
            return Answer("clock", "Today is $day, ${c.get(Calendar.DAY_OF_MONTH)} $mon.")
        }
        return null
    }

    // ------------------------------------------------ sums
    private val ASK = "(?:what's|what is|whats|how much is|how much are|calculate|what are)"
    private val SUM = Regex("^$ASK (.+?) ?(plus|minus|times|multiplied by|divided by|over|\\+|-|x|\\*|×|/|÷) ?(.+)$")
    private val PCT = Regex("^$ASK (.+?) ?(?:percent|per cent|%) of (.+)$")

    private fun sum(t: String): Answer? {
        PCT.find(t)?.let { m ->
            val a = number(m.groupValues[1]) ?: return null; val b = number(m.groupValues[2]) ?: return null
            return Answer("sum", "${show(a)} percent of ${show(b)} is ${show(a * b / 100)}.")
        }
        val m = SUM.find(t) ?: return null
        val a = number(m.groupValues[1]) ?: return null; val b = number(m.groupValues[3]) ?: return null
        val (word, v) = when (m.groupValues[2]) {
            "plus", "+" -> "plus" to a + b
            "minus", "-" -> "minus" to a - b
            "times", "multiplied by", "x", "*", "×" -> "times" to a * b
            else -> { if (b == 0.0) return Answer("sum", "Dividing by zero does not work."); "divided by" to a / b }
        }
        return Answer("sum", "${show(a)} $word ${show(b)} is ${show(v)}.")
    }
    fun show(v: Double): String {
        if (abs(v - v.roundToLong()) < 1e-9) return v.roundToLong().toString()
        return String.format(Locale.US, if (abs(v) < 1) "%.4f" else "%.2f", v).trimEnd('0').trimEnd('.')
    }

    // ------------------------------------------------ shopping list
    private const val LIST = "(?:my |the |our )?(?:(?:shopping|grocery|groceries) ?list|shopping|list)"
    private val ADD = Regex("^(?:add|put|write|note|include) (.+?) (?:to|on|onto|in|into) $LIST$")
    private val ADD2 = Regex("^(?:add|put|write) (?:to|on|onto) $LIST[, ]+(.+)$")
    private val MORE = Regex("^(?:and also|and add|also add|and|also|plus|add) (.+?)(?: too| as well| also)?$")
    private val UNSURE = Regex("\\b(?:what|when|where|who|why|how|which|is|are|do|does|did|can|could|tell|remind|timer|alarm|light|lights|lamp|turn|tomorrow|today|yesterday|calendar|note|it|that|this|them|those|these|everything|all|something|same|i|you|we|he|she|if|me|us|him|her|my)\\b")

    private fun items(raw: String): String? {
        val s = raw.trim().trim(',').trim().replace(Regex("(^|, ?(?:and )?| and )(?:some|the|my) "), "$1")
        if (s.isBlank() || s.length > 90 || UNSURE.containsMatchIn(s)) return null
        val parts = s.split(Regex(",| and ")).map { it.trim() }.filter { it.isNotBlank() }
        if (parts.isEmpty() || parts.size > 8 || parts.any { it.split(' ').size > 7 || Regex("^(?:from|at|for|to|in|on|of)\\b").containsMatchIn(it) }) return null
        return s
    }
    private fun spoken(s: String): String {
        val p = s.split(Regex("\\s*,\\s*(?:and )?")).filter { it.isNotBlank() }
        return if (p.size > 1) p.dropLast(1).joinToString(", ") + " and " + p.last() else s
    }
    /** "milk from rewe": Polaris hears German shop names better and knows the shops, so it gets these sentences while it is there. */
    private val SHOP = Regex("\\b(?:from|at|for|bei|von)\\b")
    private fun shopping(t: String, topic: String, online: Boolean): Answer? {
        if (online && topic != "shopping" && SHOP.containsMatchIn(t)) return null
        // taking something off the list stays with Polaris: only Polaris knows what is on it
        (ADD.find(t) ?: ADD2.find(t))?.let { m -> val i = items(m.groupValues[1]) ?: return null; return Answer("shopping", "Added ${spoken(i)} to your shopping list.", Op.ShopAdd(i)) }
        if (topic == "shopping") MORE.find(t)?.let { m -> val i = items(m.groupValues[1]) ?: return null; return Answer("shopping", "Added ${spoken(i)} too.", Op.ShopAdd(i)) }
        return null
    }

    // ------------------------------------------------ end of a short talk with the panel
    private fun closing(t: String, topic: String): Answer? {
        if (topic.isBlank()) return null
        if (Regex("^(?:no|nope|no thanks|no thank you|that's all|that's it|that is all|nothing else|nothing|thanks|thank you|thank you very much|thanks a lot|that's everything|i'm done)$").matches(t))
            return Answer(topic, if (t.startsWith("thank")) "You're welcome." else "Okay.", end = true)
        return null
    }
}

package com.quietpanel.app.voice

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.quietpanel.app.MainActivity
import com.quietpanel.app.data.PanelPrefs
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Timers, alarms and reminders that live on the panel (no server, no LLM).
 * Saved in prefs so they survive app restarts; the next alarm is also registered with the
 * Android alarm clock so the panel is brought back to the front if it was closed.
 */
class TimeKeeper(private val context: Context, private val prefs: PanelPrefs) {

    enum class Kind { TIMER, ALARM, REMINDER }

    data class Item(
        val id: Long,
        val kind: Kind,
        var label: String,
        var endAt: Long,          // epoch ms when it rings (for paused timers: ignored)
        var pausedLeft: Long = -1, // ms left while paused, -1 = running
        val repeat: String = "",   // alarms: "", "daily", "weekdays"
        val text: String = "",     // what is spoken when it rings
        val totalMs: Long = 0
    ) {
        val paused: Boolean get() = pausedLeft >= 0
        fun leftMs(now: Long): Long = if (paused) pausedLeft else (endAt - now)
    }

    val items = mutableListOf<Item>()
    private val idSeq = AtomicLong(System.currentTimeMillis() * 100L)

    init { load() }

    // ---------------- persistence ----------------
    @Synchronized
    private fun load() {
        items.clear()
        var maxId = idSeq.get()
        try {
            val arr = JSONArray(prefs.timeItemsJson)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getLong("id")
                if (id > maxId) maxId = id
                items.add(Item(id, Kind.valueOf(o.getString("kind")), o.optString("label", ""), o.getLong("endAt"),
                    o.optLong("pausedLeft", -1), o.optString("repeat", ""), o.optString("text", ""), o.optLong("totalMs", 0)))
            }
        } catch (_: Exception) {}
        idSeq.set(maxOf(idSeq.get(), maxId))
    }

    @Synchronized
    fun save() {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("id", it.id).put("kind", it.kind.name).put("label", it.label).put("endAt", it.endAt)
                .put("pausedLeft", it.pausedLeft).put("repeat", it.repeat).put("text", it.text).put("totalMs", it.totalMs))
        }
        prefs.timeItemsJson = arr.toString()
        scheduleSystemAlarm()
    }

    private fun newId(): Long = idSeq.incrementAndGet()

    // ---------------- timers ----------------
    private fun timers(label: String): List<Item> {
        val all = items.filter { it.kind == Kind.TIMER }
        if (label.isBlank()) return all
        val m = all.filter { it.label.equals(label, true) || it.label.contains(label, true) }
        return m.ifEmpty { all }
    }

    fun addTimer(seconds: Long, label: String): Item {
        val now = System.currentTimeMillis()
        val name = label.trim()
        val it = Item(newId(), Kind.TIMER, name, now + seconds * 1000L,
            text = if (name.isBlank()) "Your timer is done." else "Your $name timer is done.", totalMs = seconds * 1000L)
        items.add(it); save()
        return it
    }

    fun cancelTimers(label: String): Int {
        val t = if (label.isBlank()) items.filter { it.kind == Kind.TIMER } else timers(label)
        items.removeAll(t.toSet()); save()
        return t.size
    }

    fun pause(label: String): Int {
        val now = System.currentTimeMillis()
        val t = timers(label).filter { !it.paused }
        t.forEach { it.pausedLeft = (it.endAt - now).coerceAtLeast(0) }
        save(); return t.size
    }

    fun resume(label: String): Int {
        val now = System.currentTimeMillis()
        val t = timers(label).filter { it.paused }
        t.forEach { it.endAt = now + it.pausedLeft; it.pausedLeft = -1 }
        save(); return t.size
    }

    fun adjust(seconds: Long, label: String): Int {
        val t = timers(label).sortedBy { it.leftMs(System.currentTimeMillis()) }.take(1)
        t.forEach { if (it.paused) it.pausedLeft += seconds * 1000L else it.endAt += seconds * 1000L }
        save(); return t.size
    }

    fun togglePauseById(id: Long): Boolean {
        val item = items.firstOrNull { it.id == id && it.kind == Kind.TIMER } ?: return false
        val now = System.currentTimeMillis()
        if (item.paused) {
            item.endAt = now + item.pausedLeft
            item.pausedLeft = -1L
        } else {
            item.pausedLeft = (item.endAt - now).coerceAtLeast(0L)
        }
        save()
        return true
    }

    fun adjustById(id: Long, deltaSeconds: Long): Boolean {
        val item = items.firstOrNull { it.id == id && it.kind == Kind.TIMER } ?: return false
        val now = System.currentTimeMillis()
        val deltaMs = deltaSeconds * 1000L
        if (item.paused) {
            item.pausedLeft = (item.pausedLeft + deltaMs).coerceAtLeast(1000L)
        } else {
            item.endAt = (item.endAt + deltaMs).coerceAtLeast(now + 1000L)
        }
        save()
        return true
    }

    fun removeById(id: Long): Boolean {
        val idx = items.indexOfFirst { it.id == id }
        if (idx < 0) return false
        items.removeAt(idx)
        save()
        return true
    }

    fun queryText(label: String): String {
        val now = System.currentTimeMillis()
        val t = timers(label).sortedBy { it.leftMs(now) }
        if (t.isEmpty()) {
            val a = items.filter { it.kind == Kind.ALARM }.minByOrNull { it.endAt }
            return if (a != null) "No timers. Your next alarm is at ${hm(a.endAt)}." else "There are no timers running."
        }
        return t.take(3).joinToString(" ") {
            val n = if (it.label.isBlank()) "Timer" else "${it.label.replaceFirstChar { c -> c.uppercase() }} timer"
            "$n: ${human(it.leftMs(now))} left${if (it.paused) ", paused" else ""}."
        }
    }

    // ---------------- alarms & reminders ----------------
    fun setAlarm(at: Long, label: String, repeat: String): Item {
        val it = Item(newId(), Kind.ALARM, label.ifBlank { "Alarm" }, at, repeat = repeat,
            text = "Good morning. It's ${hm(at)}.".takeIf { hourOf(at) in 4..10 } ?: "It's ${hm(at)}. Your alarm.")
        items.add(it); save(); return it
    }

    fun cancelAlarms(): Int {
        val a = items.filter { it.kind == Kind.ALARM }
        items.removeAll(a.toSet()); save(); return a.size
    }

    fun addReminder(at: Long, text: String): Item {
        val it = Item(newId(), Kind.REMINDER, "Reminder", at, text = text.ifBlank { "Reminder." })
        items.add(it); save(); return it
    }

    // ---------------- ringing ----------------
    /** Items that are due now. Overdue by more than 2 h (e.g. phone was off) are dropped silently. */
    fun takeDue(): List<Item> {
        val now = System.currentTimeMillis()
        val due = items.filter { !it.paused && it.endAt <= now }
        if (due.isEmpty()) return emptyList()
        val fire = mutableListOf<Item>()
        for (d in due) {
            items.remove(d)
            if (now - d.endAt < 2 * 3600_000L) fire.add(d)
            if (d.kind == Kind.ALARM && d.repeat.isNotBlank()) items.add(d.copy(id = newId(), endAt = nextRepeat(d.endAt, d.repeat)))
        }
        save()
        return fire
    }

    fun snooze(item: Item, minutes: Int = 9) {
        items.add(item.copy(id = newId(), endAt = System.currentTimeMillis() + minutes * 60_000L, repeat = "", pausedLeft = -1))
        save()
    }

    /** Short badge text: nearest timer countdown, else next alarm today/tomorrow (within 14 h). */
    fun badgeText(): String? {
        val now = System.currentTimeMillis()
        val tm = items.filter { it.kind == Kind.TIMER }.sortedBy { it.leftMs(now) }
        if (tm.isNotEmpty()) {
            val t = tm.first(); val left = (t.leftMs(now) / 1000L).coerceAtLeast(0)
            val s = if (left >= 3600) String.format(Locale.US, "%d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60)
                else String.format(Locale.US, "%d:%02d", left / 60, left % 60)
            val name = if (t.label.isNotBlank()) " ${t.label}" else ""
            return (if (t.paused) "PAUSED · " else "") + s + name + if (tm.size > 1) "  +${tm.size - 1}" else ""
        }
        val a = items.filter { it.kind == Kind.ALARM && it.endAt - now < 14 * 3600_000L }.minByOrNull { it.endAt }
        return a?.let { "ALARM ${hm(it.endAt)}" }
    }

    fun hasRunning(): Boolean = items.isNotEmpty()
    fun timerCount(): Int = items.count { it.kind == Kind.TIMER }

    // ---------------- helpers ----------------
    private fun hourOf(ms: Long): Int = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.HOUR_OF_DAY)

    private fun nextRepeat(from: Long, repeat: String): Long {
        val c = Calendar.getInstance().apply { timeInMillis = from }
        val now = System.currentTimeMillis()
        do {
            c.add(Calendar.DAY_OF_YEAR, 1)
            val dow = c.get(Calendar.DAY_OF_WEEK)
            val ok = repeat != "weekdays" || (dow != Calendar.SATURDAY && dow != Calendar.SUNDAY)
        } while (!ok || c.timeInMillis <= now)
        return c.timeInMillis
    }

    private fun scheduleSystemAlarm() {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getActivity(context, 7001, intent, flags)
        val next = items.filter { !it.paused }.minByOrNull { it.endAt }
        try {
            if (next == null) { am.cancel(pi); return }
            am.setAlarmClock(AlarmManager.AlarmClockInfo(next.endAt, pi), pi)
        } catch (_: Exception) {
            // no exact-alarm permission: the in-app 1 s tick still rings while the panel is open
        }
    }

    companion object {
        fun hm(ms: Long): String {
            val c = Calendar.getInstance().apply { timeInMillis = ms }
            return String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        }

        fun human(ms: Long): String {
            var s = ((ms + 500) / 1000L).coerceAtLeast(0)
            val h = s / 3600; s %= 3600; val m = s / 60; s %= 60
            val parts = mutableListOf<String>()
            if (h > 0) parts.add("$h hour" + if (h > 1) "s" else "")
            if (m > 0) parts.add("$m minute" + if (m > 1) "s" else "")
            if (s > 0 && h == 0L) parts.add("$s second" + if (s > 1) "s" else "")
            return if (parts.isEmpty()) "0 seconds" else parts.joinToString(" ")
        }
    }
}

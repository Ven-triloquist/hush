package dev.hush

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONObject

/**
 * Batched notifications. Hush snoozes the original with Android's own snooze, so it comes back
 * at the delivery time with its own buttons and tap action. This list only remembers what is
 * waiting, so the comeback isn't batched again and the app can show how many are waiting.
 */
object Batches {
    data class Entry(val key: String, val pkg: String, val app: String, val due: Long)

    val version = mutableIntStateOf(0)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("batches", Context.MODE_PRIVATE)

    fun add(ctx: Context, e: Entry) {
        val o = JSONObject().put("pkg", e.pkg).put("app", e.app).put("due", e.due)
        prefs(ctx).edit().putString(e.key, o.toString()).apply()
        version.intValue++
    }

    /** True when this notification is coming back from a batch now (and forgets it). */
    fun release(ctx: Context, key: String, now: Long): Boolean {
        if (!has(ctx, key)) return false
        val due = due(ctx, key)
        val back = Engine.isComeback(now, due)
        if (!back && now < due) return false
        prefs(ctx).edit().remove(key).apply()
        version.intValue++
        return back
    }

    /** Delivered as copies after a restart: the next message is a new one, not the comeback. */
    fun forget(ctx: Context, ids: Set<Int>) {
        val ed = prefs(ctx).edit()
        prefs(ctx).all.keys.filter { Own.idFor(it) in ids }.forEach { ed.remove(it) }
        ed.apply()
        version.intValue++
    }

    /** When this batched notification comes back; 0 if unknown. */
    fun due(ctx: Context, key: String): Long =
        runCatching { JSONObject(prefs(ctx).getString(key, null) ?: "{}").optLong("due") }.getOrDefault(0L)

    fun has(ctx: Context, key: String): Boolean = prefs(ctx).contains(key)

    /** Still waiting, soonest first. Old leftovers (the app removed the notification meanwhile) are dropped. */
    fun pending(ctx: Context): List<Entry> {
        val now = System.currentTimeMillis()
        val p = prefs(ctx)
        val out = ArrayList<Entry>()
        val stale = ArrayList<String>()
        for ((k, v) in p.all) {
            val o = runCatching { JSONObject(v as String) }.getOrNull() ?: continue
            val due = o.optLong("due")
            if (due < now - 6 * 3_600_000L) stale += k
            else if (due > now) out += Entry(k, o.optString("pkg"), o.optString("app"), due)
        }
        if (stale.isNotEmpty()) {
            val ed = p.edit()
            stale.forEach { ed.remove(it) }
            ed.apply()
        }
        return out.sortedBy { it.due }
    }
}

/**
 * "Has been showing for …" rules. One alarm, set for the moment the next showing notification
 * reaches its age. The listener does the checking; this keeps the alarm and remembers which
 * notification each rule already handled (rule id | key → the post time it had then), so a
 * notification that stays put isn't handled again until it changes.
 */
object Aging {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("aged", Context.MODE_PRIVATE)

    fun handled(ctx: Context, ruleId: String, key: String, postTime: Long): Boolean =
        prefs(ctx).getLong("$ruleId|$key", -1L) == postTime

    fun markHandled(ctx: Context, ruleId: String, key: String, postTime: Long) {
        prefs(ctx).edit().putLong("$ruleId|$key", postTime).apply()
    }

    /** Forgets notifications that are gone (keeps ones waiting in a batch, they come back). */
    fun prune(ctx: Context, keep: (String) -> Boolean) {
        val p = prefs(ctx)
        val gone = p.all.keys.filter { !keep(it.substringAfter('|')) }
        if (gone.isEmpty()) return
        val ed = p.edit()
        gone.forEach { ed.remove(it) }
        ed.apply()
    }

    fun clear(ctx: Context) = prefs(ctx).edit().clear().apply()

    fun schedule(ctx: Context, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ctx))
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ctx))
        }
    }

    fun cancel(ctx: Context) = ctx.getSystemService(AlarmManager::class.java).cancel(pi(ctx))

    private fun pi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 1,
        Intent(ctx, ActionReceiver::class.java).setAction(ActionReceiver.AGED),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/**
 * "Remind me": buzzes again every few minutes until the notification is gone, the phone is
 * unlocked, or the number of reminders is used up. Uses exact alarms, so it's on time.
 */
object Reminders {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("reminders", Context.MODE_PRIVATE)

    fun start(ctx: Context, watch: String, minutes: Int, times: Int, p: Alerter.Profile) {
        val every = minutes.coerceAtLeast(1)
        val o = JSONObject()
            .put("every", every)
            .put("left", times.coerceAtLeast(1))
            .put("sound", p.sound?.toString() ?: "")
            .put("pattern", p.pattern?.joinToString(",") ?: "")
            .put("fallback", p.vibrateFallback)
        prefs(ctx).edit().putString(watch, o.toString()).apply()
        schedule(ctx, watch, System.currentTimeMillis() + every * 60_000L)
    }

    fun stop(ctx: Context, watch: String) {
        if (!prefs(ctx).contains(watch)) return
        prefs(ctx).edit().remove(watch).apply()
        ctx.getSystemService(AlarmManager::class.java).cancel(pi(ctx, watch))
        HushLog.add("Reminder stopped")
    }

    fun stopAll(ctx: Context) {
        val keys = prefs(ctx).all.keys.toList()
        if (keys.isEmpty()) return
        val am = ctx.getSystemService(AlarmManager::class.java)
        keys.forEach { am.cancel(pi(ctx, it)) }
        prefs(ctx).edit().clear().apply()
        HushLog.add("Phone unlocked: ${keys.size} reminder(s) stopped")
    }

    fun count(ctx: Context): Int = prefs(ctx).all.size

    fun fire(ctx: Context, watch: String) {
        val raw = prefs(ctx).getString(watch, null) ?: return
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val listener = HushListener.instance
        if (listener != null && !listener.isShowing(watch)) {
            stop(ctx, watch)
            return
        }
        val p = Alerter.Profile(
            sound = o.optString("sound").takeIf { it.isNotEmpty() }?.let { Uri.parse(it) },
            pattern = Alerter.parsePattern(o.optString("pattern")),
            attrs = null,
            vibrateFallback = o.optBoolean("fallback", true),
        )
        val played = Alerter.play(ctx, p, checkDnd = true, force = true)
        val left = o.optInt("left", 1) - 1
        HushLog.add("Reminder: $played, $left left")
        if (left <= 0) {
            prefs(ctx).edit().remove(watch).apply()
        } else {
            prefs(ctx).edit().putString(watch, o.put("left", left).toString()).apply()
            schedule(ctx, watch, System.currentTimeMillis() + o.optInt("every", 5) * 60_000L)
        }
    }

    private fun schedule(ctx: Context, watch: String, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ctx, watch))
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ctx, watch))
        }
    }

    private fun pi(ctx: Context, watch: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0,
        Intent(ctx, ActionReceiver::class.java)
            .setAction(ActionReceiver.REMIND)
            .setData(Uri.Builder().scheme("hush").authority("remind").appendPath(watch).build()),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

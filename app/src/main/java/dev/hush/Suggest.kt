package dev.hush

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

/**
 * Rule suggestions, shown only inside the app (never as a notification): an app that sends a lot
 * and whose notifications you mostly swipe away without opening. Based on the usage counts in
 * History (app, time and kind only), from the last 7 days and after at least 3 days of counting.
 */
object Suggest {
    data class Item(val pkg: String, val app: String, val days: Int, val posted: Int, val opened: Int, val swiped: Int)

    private const val DAY = 24 * 3_600_000L
    private const val WINDOW_DAYS = 7
    private const val MIN_DAYS = 3
    private const val NOT_NOW_DAYS = 14
    private const val MAX_SHOWN = 2

    /** Bumped when a suggestion is dismissed or reset, so the Rules page looks again. */
    val version = mutableIntStateOf(0)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("suggest", Context.MODE_PRIVATE)

    /** What the quick button makes: batch at 12:00 and 18:00. "Edit first" starts from the same. */
    fun action(): Action = Action(ActionType.BATCH, times = listOf(12 * 60, 18 * 60))

    /** The suggestions to show now, most swiped first. Call off the main thread. */
    fun find(ctx: Context): List<Item> {
        if (!Store.suggestions) return emptyList()
        val now = System.currentTimeMillis()
        val start = History.usageStart(ctx) ?: return emptyList()
        if (now - start < MIN_DAYS * DAY) return emptyList()
        val days = ceil((now - start).toDouble() / DAY).toInt().coerceIn(MIN_DAYS, WINDOW_DAYS)
        val usage = History.usage(ctx, now - days * DAY)
        // Apps a rule already names are left alone; so is Hush itself.
        val ruled = Store.rules().filter { it.enabled }.flatMap { it.apps }.toSet()
        val p = prefs(ctx)
        return usage.mapNotNull { (pkg, c) ->
            val posted = c[History.POSTED]
            val opened = c[History.OPENED]
            val swiped = c[History.SWIPED]
            val busy = posted >= maxOf(20, 4 * days)
            val ignored = opened <= posted / 10 && swiped >= posted / 2
            if (pkg == ctx.packageName || pkg in ruled || p.getLong(pkg, 0) > now || !busy || !ignored) null
            else Item(pkg, Apps.label(ctx, pkg), days, posted, opened, swiped)
        }.sortedByDescending { it.swiped }.take(MAX_SHOWN)
    }

    /** "Not now": can come back after two weeks, if fresh numbers still show the same. */
    fun notNow(ctx: Context, pkg: String) {
        prefs(ctx).edit().putLong(pkg, System.currentTimeMillis() + NOT_NOW_DAYS * DAY).apply()
        version.intValue++
    }

    /** "Never for this app", until reset in Settings. */
    fun never(ctx: Context, pkg: String) {
        prefs(ctx).edit().putLong(pkg, Long.MAX_VALUE).apply()
        version.intValue++
    }

    fun dismissedCount(ctx: Context): Int {
        val now = System.currentTimeMillis()
        return prefs(ctx).all.values.count { (it as? Long ?: 0L) > now }
    }

    fun reset(ctx: Context) {
        prefs(ctx).edit().clear().apply()
        version.intValue++
    }

    // ---------- rules to clean up ----------

    /** A rule that may be worth deleting: its app is gone, or it hasn't done anything for [days] days. */
    data class Cleanup(val rule: Rule, val gone: Boolean, val days: Int)

    private const val UNUSED_DAYS = 14
    private const val HOUR = 3_600_000L

    /** Per rule: "s:<id>" when Hush started watching it, "u:<id>" when it last did something. */
    private fun use(ctx: Context) = ctx.getSharedPreferences("ruleuse", Context.MODE_PRIVATE)
    private val lastWrite = ConcurrentHashMap<String, Long>()

    /** These rules acted on a notification. Written at most once an hour per rule. */
    fun used(ctx: Context, ids: Collection<String>) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val e = use(ctx).edit()
        var any = false
        for (id in ids) {
            if (now - (lastWrite[id] ?: 0L) < HOUR) continue
            lastWrite[id] = now
            e.putLong("u:$id", now)
            any = true
        }
        if (any) e.apply()
    }

    /** Starts the two weeks again: the rule was edited, or "Keep" was tapped. */
    fun restart(ctx: Context, id: String) {
        use(ctx).edit().putLong("s:$id", System.currentTimeMillis()).apply()
        version.intValue++
    }

    /** Hush lost its connection; rules can't do anything until it's back. */
    fun disconnected(ctx: Context) = use(ctx).edit().putLong("off", System.currentTimeMillis()).apply()

    /** Connected again: after more than a day without, every rule gets two fresh weeks. */
    fun connected(ctx: Context) {
        val u = use(ctx)
        val now = System.currentTimeMillis()
        val off = u.getLong("off", 0)
        if (off == 0L) return
        val e = u.edit().remove("off")
        if (now - off > DAY) u.all.keys.filter { it.startsWith("s:") }.forEach { e.putLong(it, now) }
        e.apply()
    }

    /** The rule was deleted: forget what was kept about it. */
    fun forget(ctx: Context, id: String) {
        use(ctx).edit().remove("s:$id").remove("u:$id").apply()
        prefs(ctx).edit().remove("gone:$id").apply()
        version.intValue++
    }

    /** "Keep" on a rule whose app is gone: don't ask again (until reset in Settings). */
    fun keepGone(ctx: Context, id: String) {
        prefs(ctx).edit().putLong("gone:$id", Long.MAX_VALUE).apply()
        version.intValue++
    }

    /**
     * Rules to offer for deleting: ones for an app that's no longer installed, and switched-on
     * rules that haven't done anything for two weeks. Counting starts when Hush first sees a
     * rule (for rules from before 0.6.0: when 0.6.0 first runs). Call off the main thread.
     */
    fun findCleanup(ctx: Context): List<Cleanup> {
        if (!Store.suggestions) return emptyList()
        val now = System.currentTimeMillis()
        val u = use(ctx)
        val p = prefs(ctx)
        val e = u.edit()
        val access = hasAccess(ctx)
        val copies = Own.mayShow(ctx, Own.CH_COPIES)
        var wrote = false
        val out = ArrayList<Cleanup>()
        for (r in Store.rules()) {
            if (r.apps.isNotEmpty() && r.apps.none { Apps.installed(ctx, it) }) {
                if (p.getLong("gone:${r.id}", 0) <= now) out += Cleanup(r, gone = true, days = 0)
                continue
            }
            var seen = u.getLong("s:${r.id}", 0)
            // Switched off, paused, or not able to run: the two weeks start when it can again.
            val on = r.activeAt(now) && access && (copies || !r.action.type.makesCopy())
            if (seen == 0L || !on) {
                seen = now
                e.putLong("s:${r.id}", now)
                wrote = true
            }
            if (!on) continue
            val last = maxOf(seen, u.getLong("u:${r.id}", 0))
            val idle = ((now - last) / DAY).toInt()
            if (idle >= UNUSED_DAYS) out += Cleanup(r, gone = false, days = idle)
        }
        if (wrote) e.apply()
        return out.sortedBy { if (it.gone) 0 else 1 }.take(MAX_SHOWN)
    }
}

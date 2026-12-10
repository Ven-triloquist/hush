package dev.hush

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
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
}

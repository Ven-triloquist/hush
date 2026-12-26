package dev.hush

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Android forgets every notification when the phone restarts, also the ones waiting in a batch or
 * snoozed, and removes Hush's own copies every time Hush is updated. Hush keeps a list of what is showing (app, title, text) and puts back copies after a
 * restart or update, unless the app sends the notification again itself. A copy can only open the app: the
 * original's own link and buttons don't survive a restart.
 */
object Restore {
    /** due: when a batched or snoozed one comes back; 0 = it was showing. */
    data class Entry(val id: Int, val pkg: String, val title: String, val text: String, val time: Long, val due: Long, val sticky: Boolean) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("pkg", pkg).put("title", title).put("text", text)
            .put("time", time).put("due", due).put("sticky", sticky)
    }

    const val TAG = "restored"
    /** How many are saved. (Android's limit of 50 per app doesn't count for apps with notification access.) */
    const val MAX = 40
    private const val SHOWING = "showing"
    private const val WAITING = "waiting"
    private const val MARK = "mark"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("restore", Context.MODE_PRIVATE)

    /** Changes with every restart of the phone and every update of Hush. */
    private fun mark(ctx: Context): String =
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, 0).toString() + "/" +
            ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0)).lastUpdateTime

    /** Is the saved list from before the last restart or update? (0.7.0 saved a list without this mark.) */
    fun isFromBefore(ctx: Context): Boolean = prefs(ctx).contains(SHOWING) && prefs(ctx).getString(MARK, null) != mark(ctx)

    /** now: write at once (the phone is shutting down). */
    fun save(ctx: Context, list: List<Entry>, now: Boolean) {
        val e = prefs(ctx).edit().putString(MARK, mark(ctx)).putString(SHOWING, json(list))
        if (now) e.commit() else e.apply()
    }

    fun showing(ctx: Context): List<Entry> = read(ctx, SHOWING)

    /** Batched or snoozed ones from before a restart, not due yet. */
    fun waiting(ctx: Context): List<Entry> = read(ctx, WAITING)

    /** Saves the waiting ones and sets one alarm for the first. */
    fun setWaiting(ctx: Context, list: List<Entry>) {
        prefs(ctx).edit().putString(WAITING, json(list)).apply()
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, ActionReceiver::class.java).setAction(ActionReceiver.RESTORE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val first = list.minOfOrNull { it.due }
        if (first == null) am.cancel(pi) else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, first, pi)
    }

    /** The app sent this notification again itself: its copy isn't needed. */
    fun drop(ctx: Context, id: Int) {
        ctx.getSystemService(NotificationManager::class.java).cancel(TAG, id)
        val s = showing(ctx)
        if (s.any { it.id == id }) prefs(ctx).edit().putString(SHOWING, json(s.filter { it.id != id })).apply()
        val w = waiting(ctx)
        if (w.any { it.id == id }) setWaiting(ctx, w.filter { it.id != id })
    }

    /** Forgets what is showing; not the waiting ones, those still have to be delivered. */
    fun clearShowing(ctx: Context) = prefs(ctx).edit().remove(SHOWING).remove(MARK).apply()

    /** What to put back now, and what to keep until it's due. here: ids that are already back. */
    fun plan(saved: List<Entry>, here: Set<Int>, now: Long): Pair<List<Entry>, List<Entry>> =
        saved.filter { it.id !in here }.partition { it.due <= now }

    fun post(ctx: Context, e: Entry) {
        val app = Apps.label(ctx, e.pkg)
        val open = ctx.packageManager.getLaunchIntentForPackage(e.pkg)?.let {
            PendingIntent.getActivity(ctx, e.id, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val b = Notification.Builder(ctx, Own.CH_RESTORED)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(e.title.ifBlank { app })
            .setContentText(e.text)
            .setStyle(Notification.BigTextStyle().bigText(e.text))
            .setSubText(ctx.getString(R.string.restored_from, app))
            .setWhen(e.time)
            .setShowWhen(true)
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addExtras(Bundle().apply {
                putString(Own.EXTRA_PKG, e.pkg)
                if (e.sticky) {
                    putString(Own.EXTRA_KIND, ActionType.STICKY.name)
                    putStringArray(Own.EXTRA_LINES, e.text.lines().toTypedArray())
                }
            })
        Apps.icon(ctx, e.pkg)?.let { b.setLargeIcon(Icon.createWithBitmap(it)) }
        // A sticky one keeps its Done button, so it needs the tag that button removes.
        if (e.sticky) b.setOngoing(true).addAction(Own.action(ctx, ctx.getString(R.string.btn_done), ActionReceiver.DONE, e.id))
        else b.setAutoCancel(true)
        ctx.getSystemService(NotificationManager::class.java).notify(if (e.sticky) Own.TAG_COPY else TAG, e.id, b.build())
    }

    private fun json(list: List<Entry>) = JSONArray(list.map { it.toJson() }).toString()

    private fun read(ctx: Context, key: String): List<Entry> = runCatching {
        JSONArray(prefs(ctx).getString(key, null) ?: "[]").objects().map {
            Entry(it.getInt("id"), it.getString("pkg"), it.optString("title"), it.optString("text"), it.optLong("time"), it.optLong("due"), it.optBoolean("sticky"))
        }
    }.getOrDefault(emptyList())
}

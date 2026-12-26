package dev.hush

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.widget.Toast
import dev.hush.ui.Sentence

/**
 * Hush's own notifications. Android doesn't let one app change another app's notification,
 * so Secret, Sticky and the snooze button post a copy (with the original's tap action and
 * buttons) and remove the original. Copies are silent: Hush plays the sound itself if needed.
 */
object Own {
    const val CH_COPIES = "copies"
    const val CH_INFO = "info"
    const val CH_RESTORED = "restored"
    const val TAG_COPY = "copy"
    const val TAG_INFO = "info"
    const val EXTRA_KIND = "dev.hush.kind"
    const val EXTRA_PKG = "dev.hush.pkg"
    /** This copy's text may not be saved for after a restart. */
    const val EXTRA_PRIVATE = "dev.hush.private"
    /** The chat messages in this copy, so the next one can be added to them. */
    const val EXTRA_LINES = "dev.hush.lines"

    /** May Hush show something on this channel? If not, the original must stay: its copy would never appear. */
    fun mayShow(ctx: Context, channel: String): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            nm.areNotificationsEnabled() &&
            nm.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_COPIES, ctx.getString(R.string.ch_copies), NotificationManager.IMPORTANCE_HIGH).apply {
                description = ctx.getString(R.string.ch_copies_desc)
                setSound(null, null)
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_INFO, ctx.getString(R.string.ch_info), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.ch_info_desc)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_RESTORED, ctx.getString(R.string.ch_restored), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.ch_restored_desc)
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    fun idFor(key: String): Int = key.hashCode() and 0x7fffffff

    /** Posts the changed copy of a notification. lines: the messages of a chat. Returns its id. */
    fun post(ctx: Context, sbn: StatusBarNotification, info: NotifInfo, a: Action, private: Boolean, lines: List<String>): Int {
        val n = sbn.notification
        val id = idFor(sbn.key)
        val b = Notification.Builder(ctx, CH_COPIES)
            .setSmallIcon(R.drawable.ic_stat)
            .setWhen(n.`when`)
            .setShowWhen(true)
            .setContentIntent(n.contentIntent)
            .setCategory(n.category)
            .addExtras(Bundle().apply {
                putString(EXTRA_KIND, a.type.name)
                putString(EXTRA_PKG, info.pkg)
                putBoolean(EXTRA_PRIVATE, private)
                // Not in a Secret copy: other apps with notification access could read them there.
                if (a.type != ActionType.SECRET) putStringArray(EXTRA_LINES, lines.toTypedArray())
            })
        when (a.type) {
            ActionType.SECRET -> {
                b.setContentTitle(a.text.ifBlank { ctx.getString(R.string.secret_default) })
                    .setContentText(ctx.getString(R.string.secret_tap))
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
            }
            else -> {
                b.setContentTitle(info.title)
                    .setContentText(info.text)
                    .setStyle(Notification.BigTextStyle().bigText(if (lines.size > 1) lines.joinToString("\n") else info.text))
                    .setSubText(info.app)
                    .setVisibility(n.visibility)
                    .setColor(n.color)
                val large = n.getLargeIcon() ?: Apps.icon(ctx, info.pkg)?.let { Icon.createWithBitmap(it) }
                if (large != null) b.setLargeIcon(large)
                if (a.type == ActionType.STICKY) {
                    b.setOngoing(true).setAutoCancel(false)
                    b.addAction(action(ctx, ctx.getString(R.string.btn_done), ActionReceiver.DONE, id))
                    n.actions?.take(2)?.forEach { b.addAction(it) }
                } else {
                    b.setAutoCancel(true)
                    b.addAction(
                        action(
                            ctx,
                            if (a.until >= 0) ctx.getString(R.string.btn_snooze_until, Sentence.hhmm(a.until)) else ctx.getString(R.string.btn_snooze, a.minutes),
                            ActionReceiver.SNOOZE, id, a.minutes, a.until,
                        )
                    )
                    n.actions?.take(2)?.forEach { b.addAction(it) }
                }
            }
        }
        ctx.getSystemService(NotificationManager::class.java).notify(TAG_COPY, id, b.build())
        return id
    }

    fun action(ctx: Context, label: String, what: String, id: Int, minutes: Int = 0, until: Int = -1): Notification.Action {
        val pi = PendingIntent.getBroadcast(
            ctx, id,
            Intent(ctx, ActionReceiver::class.java).setAction(what).putExtra("id", id).putExtra("minutes", minutes).putExtra("until", until),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stat), label, pi).build()
    }

    fun codeCopied(ctx: Context, code: String, app: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val pub = Notification.Builder(ctx, CH_INFO)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.code_copied_public))
            .build()
        nm.notify(
            TAG_INFO, 1,
            Notification.Builder(ctx, CH_INFO)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(ctx.getString(R.string.code_copied_title, code))
                .setContentText(ctx.getString(R.string.code_copied_text, app))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(pub)
                .setTimeoutAfter(120_000)
                .setAutoCancel(true)
                .build(),
        )
    }
}

/** Buttons on Hush's notifications, and reminder alarms. */
class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val SNOOZE = "dev.hush.SNOOZE"
        const val DONE = "dev.hush.DONE"
        const val REMIND = "dev.hush.REMIND"
        const val AGED = "dev.hush.AGED"
        const val RESTORE = "dev.hush.RESTORE"
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        Store.init(ctx)
        HushLog.init(ctx)
        when (intent.action) {
            SNOOZE -> {
                val id = intent.getIntExtra("id", 0)
                val minutes = intent.getIntExtra("minutes", 30)
                val until = intent.getIntExtra("until", -1)
                val now = System.currentTimeMillis()
                val at = if (until >= 0) Engine.nextBatch(now, listOf(until)) else now + minutes * 60_000L
                val ok = HushListener.instance?.snoozeOwn(id, at) ?: false
                Toast.makeText(
                    ctx,
                    if (ok && until >= 0) ctx.getString(R.string.snoozed_until_toast, clock(at))
                    else if (ok) ctx.getString(R.string.snoozed_toast, minutes) else ctx.getString(R.string.not_connected_toast),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            DONE -> {
                val id = intent.getIntExtra("id", 0)
                ctx.getSystemService(NotificationManager::class.java).cancel(Own.TAG_COPY, id)
            }
            REMIND -> intent.data?.lastPathSegment?.let { Reminders.fire(ctx, it) }
            AGED -> HushListener.instance?.checkAged() ?: HushLog.add("Showing-for check: not connected")
            // Not connected: it's delivered as soon as Hush connects again.
            RESTORE -> HushListener.instance?.deliverRestored()
        }
    }
}

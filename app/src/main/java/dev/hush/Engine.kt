package dev.hush

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.LruCache
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/** What Hush reads from a notification. */
data class NotifInfo(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    /** The text as the user sees it (newest message for chats). */
    val text: String,
    /** Everything readable, original case (for finding codes). */
    val raw: String,
    /** Everything readable, lower case without accents (for matching). */
    val haystack: String,
    /** pkg + chat, for "per chat" cooldowns. */
    val chat: String,
    val time: Long,
    val clearable: Boolean,
    val summary: Boolean,
    val importance: Int,
    val hash: Int,
    val group: String,
)

object Engine {
    private const val FLAG_AUTOGROUP_SUMMARY = 0x400

    fun info(ctx: Context, sbn: StatusBarNotification, importance: Int): NotifInfo {
        val n = sbn.notification
        val ex = n.extras
        fun cs(k: String) = ex.getCharSequence(k)?.toString().orEmpty()
        val title = cs(Notification.EXTRA_TITLE).ifEmpty { cs(Notification.EXTRA_TITLE_BIG) }
        val text = cs(Notification.EXTRA_TEXT)
        val big = cs(Notification.EXTRA_BIG_TEXT)
        val sub = cs(Notification.EXTRA_SUB_TEXT)
        val conv = cs(Notification.EXTRA_CONVERSATION_TITLE)
        val lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n").orEmpty()
        val last = lastMessage(ex)
        val shown = last.ifEmpty { big.ifEmpty { text } }
        val extra = listOf(cs(Notification.EXTRA_SUMMARY_TEXT), cs(Notification.EXTRA_INFO_TEXT))
        val raw = (listOf(title, text, big, sub, conv, lines, last) + extra).filter { it.isNotEmpty() }.distinct().joinToString("\n")
        val chat = n.shortcutId ?: conv.ifEmpty { title }
        return NotifInfo(
            key = sbn.key,
            pkg = sbn.packageName,
            app = Apps.label(ctx, sbn.packageName),
            title = title,
            text = shown,
            raw = raw,
            haystack = norm(raw),
            chat = sbn.packageName + "|" + chat,
            time = sbn.postTime,
            clearable = sbn.isClearable,
            summary = n.flags.has(Notification.FLAG_GROUP_SUMMARY),
            importance = importance,
            hash = (title + "\u0000" + shown + "\u0000" + raw).hashCode(),
            group = n.group.orEmpty(),
        )
    }

    @Suppress("DEPRECATION")
    private fun lastMessage(ex: Bundle): String {
        val arr = runCatching { ex.getParcelableArray(Notification.EXTRA_MESSAGES) }.getOrNull() ?: return ""
        val b = arr.lastOrNull() as? Bundle ?: return ""
        return b.getCharSequence("text")?.toString().orEmpty()
    }

    private const val MAX_LINES = 8

    /** The newest messages of a chat, oldest first, with who sent them. Empty when it isn't a chat. */
    @Suppress("DEPRECATION")
    fun messages(n: Notification): List<String> {
        val ex = n.extras
        val arr = runCatching { ex.getParcelableArray(Notification.EXTRA_MESSAGES) }.getOrNull() ?: return emptyList()
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val me = ex.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()
        return arr.mapNotNull { m ->
            val b = m as? Bundle ?: return@mapNotNull null
            val text = b.getCharSequence("text")?.toString().orEmpty()
            val who = b.getCharSequence("sender")?.toString() ?: me
            // A photo without words still counts: without it, the message before it would pass for the newest.
            val said = text.ifBlank { "…" }
            if (who.isNullOrBlank() || who == title) said else "$who: $said"
        }.takeLast(MAX_LINES)
    }

    /**
     * The messages for a chat's copy. Some apps forget the earlier ones once Hush has removed the original,
     * so what the copy showed stays, and only what's really new is added. hide: gives the replacement for a
     * message a Secret rule covers. The newest one is never hidden: another rule was chosen for that one.
     */
    fun addLines(shown: List<String>, new: List<String>, hide: (String) -> String = { it }): List<String> {
        if (new.isEmpty()) return new
        val same = (minOf(shown.size, new.size) downTo 0).first { n ->
            shown.takeLast(n).zip(new).all { (old, now) -> old == now || old == hide(now) }
        }
        val fresh = new.drop(same)
        return (shown + fresh.dropLast(1).map(hide) + fresh.takeLast(1)).takeLast(MAX_LINES)
    }

    /**
     * The Secret rule that hid this message when it arrived, or may have: conditions and pauses can have
     * been different then, so when in doubt it stays hidden. A higher rule that always takes the message wins.
     */
    fun hiddenBy(rules: List<Rule>, pkg: String, haystack: String): Rule? {
        val first = rules.firstOrNull { r ->
            r.enabled && !r.isAged() && (r.apps.isEmpty() || pkg in r.apps) && r.filter?.matches(haystack) != false &&
                (r.action.type == ActionType.SECRET || (r.action.type.appliesNow() && r.conditions.isEmpty() && r.pausedUntil == 0L))
        }
        return first?.takeIf { it.action.type == ActionType.SECRET }
    }

    fun env(ctx: Context, interruptionFilter: Int): Env {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val am = ctx.getSystemService(AudioManager::class.java)
        val mode = am.mode
        val inCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
        return Env(
            now = System.currentTimeMillis(),
            screenOn = pm.isInteractive,
            inCall = inCall,
            dnd = interruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL,
            ringer = am.ringerMode,
        )
    }

    /** Rules that run when a notification arrives ("showing for" rules run later, from the timer). */
    fun matches(rule: Rule, info: NotifInfo, env: Env): Boolean =
        !rule.isAged() && rule.activeAt(env.now) && fits(rule, info, env)

    /** Apps, contains and conditions (not whether the rule is on). */
    fun fits(rule: Rule, info: NotifInfo, env: Env): Boolean {
        if (rule.apps.isNotEmpty() && info.pkg !in rule.apps) return false
        val f = rule.filter
        if (f != null && !f.matches(info.haystack)) return false
        return rule.conditions.all { it.holds(env) }
    }

    /** The parts of a rule that can stop it. */
    enum class Part { APP, IMPORTANCE, TEXT, CONDITION, CODE }

    /** Why a rule wouldn't run on a notification from History. known = false: History didn't save that part. */
    data class Miss(val part: Part, val condition: Condition? = null, val known: Boolean = true)

    /** Everything that stops this rule on a notification from History; empty = it fits. Not whether the rule is on. */
    fun misses(rule: Rule, e: History.Entry, minImportance: Int): List<Miss> {
        val out = ArrayList<Miss>()
        if (rule.apps.isNotEmpty() && e.pkg !in rule.apps) out += Miss(Part.APP)
        val importance = e.importance()
        if (minImportance > 0 && (importance == null || importance < minImportance)) out += Miss(Part.IMPORTANCE, known = importance != null)
        val text = e.raw.ifEmpty { e.title + "\n" + e.body }
        if (rule.filter?.matches(norm(text)) == false) out += Miss(Part.TEXT)
        if (rule.action.type == ActionType.COPY_CODE && findCode(text) == null) out += Miss(Part.CODE)
        val env = e.env()
        for (c in rule.conditions) when {
            // "Showing for" rules check these when the time has come, not when the notification arrived.
            rule.isAged() -> if (c.type != CondType.AGE) out += Miss(Part.CONDITION, c, known = false)
            // The time is always known; the rest of the phone's state only since 0.7.0.
            c.type == CondType.TIME -> if (!c.holds(env ?: Env(e.time, false, false, false, 2))) out += Miss(Part.CONDITION, c)
            env == null -> out += Miss(Part.CONDITION, c, known = false)
            !c.holds(env) -> out += Miss(Part.CONDITION, c)
        }
        return out
    }

    /**
     * Would Android itself have made a sound or vibration for this notification?
     * Used when Hush has taken over sounds, so it plays them only where Android would have.
     */
    fun wouldAlert(sbn: StatusBarNotification, r: NotificationListenerService.Ranking, isUpdate: Boolean): Boolean {
        val n = sbn.notification
        if (r.importance < NotificationManager.IMPORTANCE_DEFAULT) return false
        if (!r.matchesInterruptionFilter()) return false
        if (isUpdate && n.flags.has(Notification.FLAG_ONLY_ALERT_ONCE)) return false
        if (n.flags.has(FLAG_AUTOGROUP_SUMMARY)) return false
        if (sbn.isGroup) {
            val summary = n.flags.has(Notification.FLAG_GROUP_SUMMARY)
            if (summary && n.groupAlertBehavior == Notification.GROUP_ALERT_CHILDREN) return false
            if (!summary && n.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY) return false
        }
        val ch = r.channel ?: return false
        // Android keeps playing ringtone-type sounds itself, even while Hush controls the rest.
        if (ch.audioAttributes?.usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE) return false
        return ch.sound != null || ch.shouldVibrate()
    }

    // ---- verification codes ----

    private val CODE_WORDS = Regex(
        "(?i)(\\w*code\\b|\\botp\\b|\\bverif\\w*|\\bpin\\b|\\btoken\\b|\\bwachtwoord\\b|\\b2fa\\b|\\bpasscode\\b|\\bkod\\w*)"
    )
    private val CODE = Regex("(?<![\\d])(\\d{3}[ -]\\d{3}|\\d{4,8})(?![\\d])")

    /** A verification code in the text, or null. Only looks when a word like "code" is there. */
    fun findCode(text: String): String? {
        if (!CODE_WORDS.containsMatchIn(text)) return null
        val found = CODE.findAll(text).map { it.groupValues[1].replace(" ", "").replace("-", "") }.toList()
        val notYear = found.firstOrNull { !(it.length == 4 && (it.startsWith("19") || it.startsWith("20"))) }
        return notYear ?: found.firstOrNull()
    }

    // ---- batches ----

    /**
     * Is a notification that arrives now the one that was batched until [due]? Android brings it back
     * at that moment. Much later it's a new one: the app had removed the batched one meanwhile.
     */
    fun isComeback(now: Long, due: Long): Boolean = now in (due - 120_000)..(due + 15 * 60_000)

    /** Next delivery time after now, from a list of times of day (minutes after midnight). */
    fun nextBatch(now: Long, times: List<Int>): Long {
        val sorted = times.distinct().sorted().ifEmpty { listOf(7 * 60) }
        val day = startOfDay(now)
        for (d in 0..1) {
            for (t in sorted) {
                val at = timeOn(day, d, t)
                if (at > now + 30_000) return at
            }
        }
        return now + 24 * 3_600_000L
    }

    /** Next delivery for "every N hours", counted from midnight. */
    fun nextEvery(now: Long, hours: Int): Long {
        val step = hours.coerceIn(1, 24) * 3_600_000L
        var t = startOfDay(now)
        while (t <= now + 30_000) t += step
        return t
    }

    fun startOfDay(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** A time of day some days later; by the clock, so also right on days the clock changes. */
    private fun timeOn(dayStart: Long, days: Int, minutes: Int): Long = Calendar.getInstance().apply {
        timeInMillis = dayStart
        add(Calendar.DAY_OF_YEAR, days)
        set(Calendar.HOUR_OF_DAY, minutes / 60); set(Calendar.MINUTE, minutes % 60)
    }.timeInMillis
}

/** App names and icons, cached. */
object Apps {
    private val labels = ConcurrentHashMap<String, String>()
    private val icons = LruCache<String, Bitmap>(300)

    fun label(ctx: Context, pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))).toString()
        }.getOrDefault(pkg)
    }

    fun icon(ctx: Context, pkg: String, size: Int = 96): Bitmap? {
        icons.get(pkg)?.let { return it }
        val bm = runCatching {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, size, size)
            d.draw(Canvas(b))
            b
        }.getOrNull() ?: return null
        icons.put(pkg, bm)
        return bm
    }

    /** Is this app still on the phone? */
    fun installed(ctx: Context, pkg: String): Boolean = runCatching {
        ctx.packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
    }.isSuccess

    /** Apps with a launcher icon. */
    fun launchable(ctx: Context): List<String> = runCatching {
        ctx.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.ResolveInfoFlags.of(0),
        ).map { it.activityInfo.packageName }.distinct()
    }.getOrDefault(emptyList())
}

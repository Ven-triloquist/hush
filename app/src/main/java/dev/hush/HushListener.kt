package dev.hush

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.mutableStateOf
import java.text.DateFormat
import java.util.Date

/**
 * Sees every notification (once notification access is on), runs the rules and carries out
 * their actions. Android calls these methods on the main thread.
 */
class HushListener : NotificationListenerService() {

    companion object {
        @Volatile
        var instance: HushListener? = null

        /** For the UI: is Hush connected to the notifications right now? */
        val connected = mutableStateOf(false)

        /** For the UI: has Hush taken over notification sounds right now (read back from Android)? */
        val soundControlActive = mutableStateOf(false)
    }

    private class Decision(val hash: Int, val silent: Boolean, val profile: Alerter.Profile)

    /** Keys of notifications currently showing (to tell new ones from updates). */
    private val active = HashSet<String>()
    private val decisions = HashMap<String, Decision>()
    /** Cooldowns: rule id + chat or app → time of the last buzz that was let through. */
    private val cooldown = HashMap<String, Long>()
    /** pkg|group → time a member was muted, so its group summary stays quiet too. */
    private val mutedGroups = HashMap<String, Long>()
    /** Own copies snoozed with the snooze button: id → when they come back. */
    private val snoozedOwn by lazy { getSharedPreferences("snoozed", MODE_PRIVATE) }
    private var speaker: Speaker? = null
    private var soundActive = false
    private val handler = Handler(Looper.getMainLooper())
    private val agedCheck = Runnable { checkAged() }
    private val restoreCheck = Runnable { restoreShowing() }
    private val saveCheck = Runnable { saveShowing() }
    private var saveQueued = false
    /** Between a restart and putting notifications back: the saved list may not be overwritten yet. */
    private var restoring = false
    private var shuttingDown = false

    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_USER_PRESENT) Reminders.stopAll(c)
            if (i.action == Intent.ACTION_SHUTDOWN) {
                saveShowing(now = true)
                shuttingDown = true
            }
        }
    }

    override fun onListenerConnected() {
        Store.init(this)
        HushLog.init(this)
        instance = this
        connected.value = true
        active.clear()
        runCatching { activeNotifications }.getOrNull()?.forEach { active.add(it.key) }
        applyHints()
        runCatching { registerReceiver(unlock, IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SHUTDOWN) }, Context.RECEIVER_EXPORTED) }
        HushLog.add("Connected to notifications (${active.size} showing)")
        checkAged()
        History.prune(this)
        Suggest.connected(this)
        restoring = Restore.isFromBefore(this)
        // Apps often send their notifications again after a restart; give them a minute first.
        if (restoring && Store.restoreWanted()) handler.postDelayed(restoreCheck, 60_000)
        else {
            checkRestored()
            queueSave()
        }
    }

    override fun onListenerDisconnected() {
        HushLog.add("Disconnected from notifications")
        Suggest.disconnected(this)
        cleanup()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        if (instance === this) instance = null
        listOf(agedCheck, restoreCheck, saveCheck).forEach { handler.removeCallbacks(it) }
        saveQueued = false
        connected.value = false
        soundControlActive.value = false
        soundActive = false
        runCatching { unregisterReceiver(unlock) }
        speaker?.shutdown()
        speaker = null
    }

    /** Turns Hush's control of notification sounds on or off, as the rules and settings need. */
    fun applyHints() {
        val want = Store.soundControlWanted()
        runCatching { requestListenerHints(if (want) HINT_HOST_DISABLE_NOTIFICATION_EFFECTS else 0) }
            .onFailure { HushLog.add("Could not change sound control: ${it.message}") }
        val now = runCatching { currentListenerHints.has(HINT_HOST_DISABLE_NOTIFICATION_EFFECTS) }.getOrDefault(false)
        if (now != soundActive) HushLog.add(if (now) "Sound control ON: Hush plays notification sounds" else "Sound control OFF: Android plays notification sounds")
        soundActive = now
        soundControlActive.value = now
    }

    /** Rules were added, changed or removed. */
    fun onRulesChanged() {
        applyHints()
        handler.removeCallbacks(agedCheck)
        handler.postDelayed(agedCheck, 1_000)
        // A new "Remove from history" rule also covers texts kept for after a restart.
        val waiting = Restore.waiting(this)
        val allowed = waiting.filter { !isPrivate(it.pkg, norm(it.title + "\n" + it.text)) }
        if (allowed.size < waiting.size) Restore.setWaiting(this, allowed)
        queueSave()
    }

    /** Is this notification (or own copy, "own:<id>") still showing? */
    fun isShowing(watch: String): Boolean {
        if (watch.startsWith("own:")) {
            val id = watch.removePrefix("own:").toIntOrNull() ?: return false
            return runCatching { activeNotifications }.getOrNull()
                ?.any { it.packageName == packageName && it.id == id } ?: true
        }
        return watch in active
    }

    /** Snooze button on one of Hush's copies: Android brings the copy back later. */
    fun snoozeOwn(id: Int, at: Long): Boolean {
        val sbn = runCatching { activeNotifications }.getOrNull()
            ?.firstOrNull { it.packageName == packageName && it.id == id && it.tag == Own.TAG_COPY } ?: return false
        snoozedOwn.edit().putLong(id.toString(), at).apply()
        snoozeNotification(sbn.key, at - System.currentTimeMillis())
        HushLog.add("Snoozed a copy until ${clock(at)}")
        return true
    }

    // ---------- after a restart ----------

    /** Saves what is showing at most every 10 seconds. */
    private fun queueSave() {
        if (saveQueued || !Store.restoreWanted()) return
        saveQueued = true
        handler.postDelayed(saveCheck, 10_000)
    }

    /** Keeps the list of notifications to put back after a restart (or ends that, when it's off). */
    fun saveShowing(now: Boolean = false) {
        saveQueued = false
        // Shutting down: what comes back now would only be lost again.
        if (!Store.restoreWanted()) return if (now) Unit else endRestore()
        if (restoring || shuttingDown) return
        val showing = runCatching { activeNotifications }.getOrNull() ?: return
        val snoozed = runCatching { snoozedNotifications }.getOrNull().orEmpty()
        val list = showing.mapNotNull { toRestore(it, snoozed = false) } + snoozed.mapNotNull { toRestore(it, snoozed = true) }
        // Hush's own copies first: their originals are gone, while apps often send theirs again.
        val own = (showing.toList() + snoozed).filter { it.packageName == packageName }.flatMap { listOf(it.id, snoozedId(it.id.toString())) }.toSet()
        Restore.save(this, list.sortedWith(compareByDescending<Restore.Entry> { it.id in own }.thenByDescending { it.time }).take(Restore.MAX), now)
        // Overdue ones are still here when Hush wasn't allowed to show them.
        if (!now && Restore.waiting(this).any { it.due <= System.currentTimeMillis() }) deliverRestored()
    }

    /** Puts back what is due, or everything when putting back was switched off meanwhile. */
    fun checkRestored() = if (Store.restoreWanted()) deliverRestored() else endRestore()

    /**
     * History or "Put notifications back" was switched off: what still waits comes back now, and then
     * its texts are gone. What Hush may not show yet keeps waiting, or it would be lost.
     */
    private fun endRestore() {
        if (restoring) {
            handler.removeCallbacks(restoreCheck)
            restoreShowing()
        }
        deliverRestored(all = true)
        Restore.clearShowing(this)
    }

    private fun toRestore(sbn: StatusBarNotification, snoozed: Boolean): Restore.Entry? {
        val n = sbn.notification
        if (n.flags.has(android.app.Notification.FLAG_GROUP_SUMMARY)) return null
        if (sbn.packageName == packageName) {
            if (sbn.tag != Own.TAG_COPY && sbn.tag != Restore.TAG) return null
            val ex = n.extras
            val pkg = ex.getString(Own.EXTRA_PKG) ?: return null
            val title = ex.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
            // The long text: a chat's copy has more messages than the short one shows.
            val text = (ex.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString().orEmpty()
            if (ex.getBoolean(Own.EXTRA_PRIVATE) || isPrivate(pkg, norm(title + "\n" + text))) return null
            return Restore.Entry(
                id = if (snoozed) snoozedId(sbn.id.toString()) else sbn.id,
                pkg = pkg,
                title = title,
                text = text,
                time = n.`when`,
                due = if (snoozed) snoozedOwn.getLong(sbn.id.toString(), 0) else 0,
                sticky = ex.getString(Own.EXTRA_KIND) == ActionType.STICKY.name,
            )
        }
        // Players, progress bars and notifications that remove themselves soon make no sense later.
        // (Android itself gives every notification a time limit of 3 days; those do count.)
        if (!sbn.isClearable || n.timeoutAfter in 1 until 3 * 86_400_000L || n.category == android.app.Notification.CATEGORY_TRANSPORT || n.category == android.app.Notification.CATEGORY_PROGRESS) return null
        val info = Engine.info(this, sbn, NotificationManager.IMPORTANCE_DEFAULT)
        if (info.title.isBlank() && info.text.isBlank() || isPrivate(info)) return null
        val due = if (snoozed) Batches.due(this, sbn.key) else 0
        return Restore.Entry(Own.idFor(sbn.key), info.pkg, info.title.take(300), info.text.take(1000), sbn.postTime, due, sticky = false)
    }

    /**
     * May its text not be saved later on (for after a restart, or when it's handled again)?
     * Stricter than on arrival: a "Remove from history" rule's conditions don't matter.
     */
    private fun isPrivate(pkg: String, haystack: String): Boolean = Store.rules().any {
        it.enabled && it.action.type == ActionType.REMOVE_HISTORY &&
            (it.apps.isEmpty() || pkg in it.apps) && it.filter?.matches(haystack) != false
    }

    private fun isPrivate(info: NotifInfo): Boolean = isPrivate(info.pkg, info.haystack)

    /**
     * Is Hush's copy of this notification snoozed? Then a new message must stay as it is: a second
     * copy would disappear into the snoozed one until that comes back.
     */
    private fun copySnoozed(key: String): Boolean =
        snoozedOwn.getLong(Own.idFor(key).toString(), 0) > System.currentTimeMillis()

    /** A snoozed copy's own id for after a restart: a newer message in that chat can be showing next to it. */
    private fun snoozedId(id: String): Int = Own.idFor("snoozed:$id")

    /**
     * Ids (as Hush's copies use them) of everything that is showing or snoozed now. Not Hush's own snoozed
     * copies: after an update Android still lists them, but no longer brings them back.
     */
    private fun idsHere(): Set<Int> =
        (runCatching { activeNotifications }.getOrNull().orEmpty().toList() +
            runCatching { snoozedNotifications }.getOrNull().orEmpty().filter { it.packageName != packageName })
            .map { if (it.packageName == packageName) it.id else Own.idFor(it.key) }.toSet()

    /** A minute after a restart: puts back what was showing, and plans what was batched or snoozed. */
    private fun restoreShowing() {
        val here = idsHere()
        // Batched or snoozed ones go through the waiting list, so they come back with a sound, also when they're overdue.
        val (later, back) = Restore.showing(this).filter { it.id !in here }.partition { it.due > 0 }
        val post = back.filter { Apps.installed(this, it.pkg) }
        val may = Own.mayShow(this, Own.CH_RESTORED)
        if (may) post.forEach { Restore.post(this, it) }
        // Not allowed to show them: they wait too, until it is.
        val wait = if (may) later else later + post
        Restore.setWaiting(this, (Restore.waiting(this) + wait).distinctBy { it.id })
        HushLog.add("After a restart or update: ${if (may) post.size else 0} put back, ${wait.size} waiting" + if (may) "" else " (Hush may not show them)")
        restoring = false
        deliverRestored()
        queueSave()
    }

    /** Batched or snoozed ones from before a restart whose time has come (or all of them). */
    fun deliverRestored(all: Boolean = false) {
        val waiting = Restore.waiting(this)
        // Not allowed: leave the list as it is. Saving it again would set an alarm in the past, over and over.
        if (waiting.isEmpty() || !Own.mayShow(this, Own.CH_RESTORED)) return
        val now = if (all) Long.MAX_VALUE else System.currentTimeMillis()
        val (due, later) = Restore.plan(waiting, idsHere(), now)
        for (e in due) {
            // Forget the snooze time (0.7.0 saved the copy's id itself), or it would sound twice.
            val ed = snoozedOwn.edit()
            snoozedOwn.all.keys.filter { it == e.id.toString() || snoozedId(it) == e.id }.forEach { ed.remove(it) }
            ed.apply()
            Restore.post(this, e)
        }
        Restore.setWaiting(this, later)
        Batches.forget(this, due.map { it.id }.toSet())
        if (due.isNotEmpty()) HushLog.add("Back after the restart: ${due.size}, sound: " + Alerter.play(this, Alerter.default(), checkDnd = true))
    }

    /**
     * Notifications showing now that this rule would act on: other apps', clearable, not group
     * summaries, and only for actions that still make sense afterwards (see appliesNow).
     */
    fun matchingNow(r: Rule): List<Pair<StatusBarNotification, NotifInfo>> {
        if (!r.enabled || r.isAged() || !r.action.type.appliesNow()) return emptyList()
        val showing = runCatching { activeNotifications }.getOrNull() ?: return emptyList()
        val env = Engine.env(this, currentInterruptionFilter)
        val rankings = runCatching { currentRanking }.getOrNull()
        val out = ArrayList<Pair<StatusBarNotification, NotifInfo>>()
        for (sbn in showing) {
            if (sbn.packageName == packageName || !sbn.isClearable) continue
            if (sbn.notification.flags.has(android.app.Notification.FLAG_GROUP_SUMMARY)) continue
            val ranking = Ranking()
            val importance = if (rankings?.getRanking(sbn.key, ranking) == true) ranking.importance
            else NotificationManager.IMPORTANCE_DEFAULT
            if (importance < Store.minImportance) continue
            val info = Engine.info(this, sbn, importance)
            if (r.action.type == ActionType.SNOOZE_BUTTON && copySnoozed(sbn.key)) continue
            if (Engine.matches(r, info, env)) out += sbn to info
        }
        return out
    }

    /**
     * Shows Hush's copy instead of the original (check first that it may). A chat's copy keeps the
     * messages it already had. Returns the copy's id.
     */
    private fun replaceWithCopy(sbn: StatusBarNotification, info: NotifInfo, a: Action): Int {
        val id = Own.idFor(sbn.key)
        val shown = runCatching { activeNotifications }.getOrNull()
            ?.firstOrNull { it.packageName == packageName && it.tag == Own.TAG_COPY && it.id == id }?.notification?.extras
        val lines = Engine.addLines(shown?.getStringArray(Own.EXTRA_LINES).orEmpty().toList(), Engine.messages(sbn.notification)) { line ->
            val rule = Engine.hiddenBy(Store.rules(), info.pkg, norm(info.title + "\n" + line))
            if (rule == null) line else rule.action.text.ifBlank { getString(R.string.secret_line) }
        }
        Own.post(this, sbn, info, a, isPrivate(info) || shown?.getBoolean(Own.EXTRA_PRIVATE) == true, lines)
        cancelNotification(sbn.key)
        return id
    }

    /** A rule that shows a copy, while Hush may not show any: then the original has to stay. */
    private fun copyBlocked(a: Action): Boolean = a.type.makesCopy() && !Own.mayShow(this, Own.CH_COPIES)

    /** Runs the rule's action on the notifications showing now. Returns how many it handled. */
    fun applyNow(r: Rule): Int {
        if (copyBlocked(r.action)) return 0
        val env = Engine.env(this, currentInterruptionFilter)
        val a = r.action
        var n = 0
        for ((sbn, info) in matchingNow(r)) {
            val result = when (a.type) {
                ActionType.DISMISS -> {
                    cancelNotification(sbn.key)
                    "DISMISS"
                }
                ActionType.BATCH, ActionType.BATCH_EVERY -> {
                    val due = if (a.type == ActionType.BATCH) Engine.nextBatch(env.now, a.times) else Engine.nextEvery(env.now, a.hours)
                    snoozeNotification(sbn.key, due - env.now)
                    Batches.add(this, Batches.Entry(sbn.key, info.pkg, info.app, due))
                    "BATCH:$due"
                }
                ActionType.SECRET, ActionType.STICKY, ActionType.SNOOZE_BUTTON -> {
                    replaceWithCopy(sbn, info, a)
                    a.type.name
                }
                else -> continue
            }
            n++
            record(info.copy(time = env.now), listOf(r.id), "NOW,$result", force = true, later = true)
        }
        HushLog.add("${r.name.ifBlank { a.type.name }} run on what's showing: $n handled")
        if (n > 0) Suggest.used(this, listOf(r.id))
        return n
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        try {
            handle(sbn, rankingMap)
        } catch (e: Exception) {
            HushLog.add("Error with ${sbn.packageName}: ${e.javaClass.simpleName} ${e.message}")
        }
        queueSave()
        // A new or changed notification can move the next "showing for" moment.
        if (sbn.packageName != packageName && Store.rules().any { it.enabled && it.isAged() }) {
            handler.removeCallbacks(agedCheck)
            handler.postDelayed(agedCheck, 2_000)
        }
    }

    /**
     * "Has been showing for …" rules: runs every such rule on the notifications that have
     * reached their age, then sets one alarm for the next moment one will.
     */
    fun checkAged() {
        handler.removeCallbacks(agedCheck)
        try {
            runAged()
        } catch (e: Exception) {
            HushLog.add("Error in showing-for check: ${e.javaClass.simpleName} ${e.message}")
            Aging.schedule(this, System.currentTimeMillis() + 15 * 60_000L)
        }
    }

    private fun runAged() {
        val aged = Store.rules().filter { it.enabled && it.isAged() }
        if (aged.isEmpty()) {
            Aging.cancel(this)
            Aging.clear(this)
            return
        }
        val showing = runCatching { activeNotifications }.getOrNull() ?: return
        val live = showing.map { it.key }.toHashSet()
        Aging.prune(this) { it in live || Batches.has(this, it) }

        val env = Engine.env(this, currentInterruptionFilter)
        val now = env.now
        val retry = now + 15 * 60_000L
        var next = Long.MAX_VALUE
        val rankings = runCatching { currentRanking }.getOrNull()
        val gone = HashSet<String>()

        for (sbn in showing) {
            if (sbn.packageName == packageName) continue
            if (sbn.notification.flags.has(android.app.Notification.FLAG_GROUP_SUMMARY)) continue
            val ranking = Ranking()
            val importance = if (rankings?.getRanking(sbn.key, ranking) == true) ranking.importance
            else NotificationManager.IMPORTANCE_DEFAULT
            if (importance < Store.minImportance) continue
            var info: NotifInfo? = null

            for (r in aged) {
                if (sbn.key in gone) break
                if (Aging.handled(this, r.id, sbn.key, sbn.postTime)) continue
                val due = sbn.postTime + r.ageMinutes() * 60_000L
                if (due > now) { next = minOf(next, due); continue }
                if (r.pausedUntil > now) { next = minOf(next, r.pausedUntil); continue }
                val i = info ?: Engine.info(this, sbn, importance).also { info = it }
                if (r.apps.isNotEmpty() && i.pkg !in r.apps) continue
                val f = r.filter
                if (f != null && !f.matches(i.haystack)) continue
                if (!r.conditions.all { it.holds(env) }) { next = minOf(next, retry); continue }
                if (i.clearable && copyBlocked(r.action)) { next = minOf(next, retry); continue }
                Aging.markHandled(this, r.id, sbn.key, sbn.postTime)
                Suggest.used(this, listOf(r.id))
                if (applyAged(sbn, i, r, env, ranking)) gone += sbn.key
            }
        }

        if (next == Long.MAX_VALUE) Aging.cancel(this)
        else Aging.schedule(this, maxOf(next, now + 30_000L))
    }

    /** Carries out a "showing for" rule on one notification. True when the notification is gone now. */
    private fun applyAged(sbn: StatusBarNotification, info: NotifInfo, r: Rule, env: Env, ranking: Ranking): Boolean {
        val a = r.action
        var gone = false
        // The app's own sound and vibration; the phone's default when the channel is silent.
        val own = Alerter.fromChannel(ranking.channel)
        val base = if (own.sound == null && own.pattern == null) Alerter.default() else own
        val result = when (a.type) {
            ActionType.DISMISS -> if (info.clearable) {
                cancelNotification(sbn.key); gone = true; "DISMISS"
            } else "FIXED"
            ActionType.BATCH, ActionType.BATCH_EVERY -> {
                val due = if (a.type == ActionType.BATCH) Engine.nextBatch(env.now, a.times) else Engine.nextEvery(env.now, a.hours)
                snoozeNotification(sbn.key, due - env.now)
                Batches.add(this, Batches.Entry(sbn.key, info.pkg, info.app, due))
                gone = true
                "BATCH:$due"
            }
            ActionType.SNOOZE_BUTTON -> if (copySnoozed(sbn.key)) "" else if (info.clearable) {
                replaceWithCopy(sbn, info, a); gone = true; "SNOOZE_BUTTON"
            } else "FIXED"
            ActionType.SPEAK -> if (speak(info, env, secret = false)) "SPEAK" else ""
            ActionType.REMIND -> {
                Alerter.play(this, base, checkDnd = true, force = true)
                if (a.repeats > 1) Reminders.start(this, sbn.key, a.minutes, a.repeats - 1, base)
                "REMIND"
            }
            ActionType.CUSTOM_ALERT -> {
                Alerter.play(this, Alerter.custom(a, base), checkDnd = true, force = true, buzzInCall = true)
                "CUSTOM"
            }
            else -> ""
        }
        HushLog.add("${logName(info, force = true, later = true)} showing ${r.ageMinutes()} min → ${r.name.ifBlank { a.type.name }} [$result]")
        record(info.copy(time = env.now), listOf(r.id), "AGED:${r.ageMinutes()},$result", force = true, later = true)
        return gone
    }

    private fun handle(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        val now = System.currentTimeMillis()
        if (sbn.packageName == packageName) {
            // Rules never touch Hush's own notifications. Sound control silences every
            // notification, Hush's own too, so Hush plays the update notification's sound itself.
            val isNew = active.add(sbn.key)
            if (isNew && soundActive && sbn.tag == Updater.TAG_NOTIFY) {
                val r = Ranking()
                val ch = if (rankingMap?.getRanking(sbn.key, r) == true) r.channel else null
                val played = Alerter.play(this, Alerter.fromChannel(ch), checkDnd = true)
                HushLog.add("Update notification sound: $played")
            }
            val due = snoozedOwn.getLong(sbn.id.toString(), 0)
            if (due > 0 && now >= due - 60_000) {
                snoozedOwn.edit().remove(sbn.id.toString()).apply()
                val played = Alerter.play(this, Alerter.default(), checkDnd = true, force = true)
                HushLog.add("Snoozed copy is back: $played")
            }
            return
        }

        val ranking = Ranking()
        val hasRanking = rankingMap?.getRanking(sbn.key, ranking) == true
        val isUpdate = !active.add(sbn.key)
        if (!isUpdate) Restore.drop(this, Own.idFor(sbn.key))
        val importance = if (hasRanking) ranking.importance else NotificationManager.IMPORTANCE_DEFAULT
        val info = Engine.info(this, sbn, importance)
        val would = soundActive && hasRanking && Engine.wouldAlert(sbn, ranking, isUpdate)
        val base = Alerter.fromChannel(if (hasRanking) ranking.channel else null)

        // Group summaries carry no content of their own; only decide whether they make a sound.
        if (info.summary) {
            if (would) {
                val muted = mutedGroups[info.pkg + "|" + info.group]?.let { now - it < 5_000 } == true
                if (!muted) Alerter.play(this, base)
            }
            return
        }

        // The same content posted again, or a running update (download progress, music player):
        // repeat the earlier decision for the sound only, without running the rules again.
        val prev = decisions[sbn.key]
        val cat = sbn.notification.category
        val runningUpdate = isUpdate && (!info.clearable || cat == android.app.Notification.CATEGORY_PROGRESS || cat == android.app.Notification.CATEGORY_TRANSPORT)
        if ((prev != null && prev.hash == info.hash) || runningUpdate) {
            if (would && prev?.silent != true) Alerter.play(this, prev?.profile ?: base)
            return
        }

        // Back from a batch: deliver it (one sound for the whole batch) and don't batch it again.
        if (Batches.release(this, sbn.key, now)) {
            val played = if (would) Alerter.play(this, base) else "-"
            decisions[sbn.key] = Decision(info.hash, false, base)
            HushLog.add("${logName(info, force = false, later = true)} back from batch, sound: $played")
            record(info, emptyList(), "DELIVERED", force = false, later = true)
            return
        }

        // New content (not a repeat or running update): counts for rule suggestions.
        if (!isUpdate && info.clearable && Store.suggestions) History.count(this, info.pkg, History.POSTED)

        val env = Engine.env(this, currentInterruptionFilter)
        val rules = if (info.importance >= Store.minImportance) Store.rules().filter { Engine.matches(it, info, env) } else emptyList()

        var muted = false
        var silent = false
        var profile = base
        var customSet = false
        var replace: Rule? = null
        var cooldownDismiss = false
        val used = ArrayList<Rule>()
        val extras = ArrayList<Rule>()
        val outcome = ArrayList<String>()

        for (r in rules) {
            val a = r.action
            when (a.type) {
                ActionType.MUTE -> {
                    muted = true; used += r
                    if ("MUTE" !in outcome) outcome += "MUTE"
                }
                ActionType.COOLDOWN -> {
                    val k = r.id + "|" + if (a.perChat) info.chat else info.pkg
                    val last = cooldown[k]
                    if (last != null && env.now - last < a.minutes * 60_000L) {
                        used += r
                        if (a.dismiss) {
                            if (replace == null) { replace = r; cooldownDismiss = true }
                        } else {
                            muted = true
                            outcome += "COOLDOWN_MUTE"
                        }
                    } else {
                        cooldown[k] = env.now
                    }
                }
                ActionType.CUSTOM_ALERT -> if (!customSet) {
                    profile = Alerter.custom(a, base); customSet = true; used += r; outcome += "CUSTOM"
                }
                // Counted as used only when they really start, below.
                ActionType.SPEAK, ActionType.REMIND -> extras += r
                ActionType.REMOVE_HISTORY -> used += r
                // Without a code there's nothing to do, so the rules below still get their turn.
                ActionType.COPY_CODE -> if (replace == null && Engine.findCode(info.raw) != null) replace = r
                else -> if (a.type.ready && replace == null) replace = r
            }
        }

        // The one action that replaces or removes the notification (the highest rule wins).
        var watch = sbn.key
        val rep = replace
        if (rep != null) {
            val a = rep.action
            val leave = a.type == ActionType.SNOOZE_BUTTON && copySnoozed(sbn.key)
            // It still wins from the rules below it: those could remove what was meant to stay.
            val blocked = info.clearable && copyBlocked(a)
            if (!leave && !blocked && rep !in used) used += rep
            when {
                leave -> {}
                blocked -> outcome += "NOSHOW"
                cooldownDismiss || a.type == ActionType.DISMISS -> {
                    if (info.clearable) {
                        cancelNotification(sbn.key)
                        outcome += if (cooldownDismiss) "COOLDOWN_DISMISS" else "DISMISS"
                        silent = true
                    } else outcome += "FIXED"
                }
                a.type == ActionType.BATCH || a.type == ActionType.BATCH_EVERY -> {
                    val due = if (a.type == ActionType.BATCH) Engine.nextBatch(env.now, a.times) else Engine.nextEvery(env.now, a.hours)
                    snoozeNotification(sbn.key, due - env.now)
                    Batches.add(this, Batches.Entry(sbn.key, info.pkg, info.app, due))
                    outcome += "BATCH:$due"
                    silent = true
                }
                a.type == ActionType.COPY_CODE -> {
                    val code = Engine.findCode(info.raw)
                    if (code != null) {
                        copyToClipboard(code)
                        // The original goes only when "code copied" can show instead.
                        if (info.clearable && Own.mayShow(this, Own.CH_INFO)) cancelNotification(sbn.key)
                        Own.codeCopied(this, code, info.app)
                        outcome += "CODE"
                    }
                }
                a.type == ActionType.SECRET || a.type == ActionType.STICKY || a.type == ActionType.SNOOZE_BUTTON -> {
                    if (info.clearable) {
                        watch = "own:" + replaceWithCopy(sbn, info, a)
                        outcome += a.type.name
                    } else outcome += "FIXED"
                }
            }
        }

        // Extras that work alongside everything else.
        for (r in extras) {
            val a = r.action
            when (a.type) {
                ActionType.SPEAK -> if (!silent) {
                    if (speak(info, env, secret = rep?.action?.type == ActionType.SECRET)) {
                        outcome += "SPEAK"; used += r
                    }
                }
                ActionType.REMIND -> if (!silent) {
                    Reminders.start(this, watch, a.minutes, a.repeats, profile)
                    outcome += "REMIND"; used += r
                }
                else -> {}
            }
        }

        // For "rules to clean up": these rules still do something.
        Suggest.used(this, used.map { it.id })

        // The sound: only when Hush has taken over sounds; otherwise Android already played it.
        val played = when {
            !would -> "-"
            muted || silent -> "muted"
            else -> Alerter.play(this, profile, buzzInCall = customSet)
        }
        if ((muted || silent) && info.group.isNotEmpty()) mutedGroups[info.pkg + "|" + info.group] = now
        decisions[sbn.key] = Decision(info.hash, muted || silent, profile)

        // Saved too when a rule wanted to do something and Hush wasn't allowed to.
        val force = used.isNotEmpty() || "NOSHOW" in outcome
        HushLog.add(
            logName(info, force) +
                (if (used.isEmpty()) " no rule" else " → " + used.joinToString { it.name.ifBlank { it.action.type.name } }) +
                (if (outcome.isEmpty()) "" else " [" + outcome.joinToString(",") + "]") +
                " sound: " + (if (soundActive) played else "Android")
        )
        record(info, used.map { it.id }, outcome.joinToString(","), force)
    }

    private fun record(info: NotifInfo, ruleIds: List<String>, outcome: String, force: Boolean, later: Boolean = false) {
        if (!keeps(info, force, later)) return
        val env = Engine.env(this, currentInterruptionFilter)
        fun n(b: Boolean) = if (b) 1 else 0
        val state = listOf(n(env.screenOn), n(env.inCall), n(env.dnd), env.ringer, info.importance).joinToString(",")
        // Only a number, to fold messages from one chat: the chat's own id can be a phone number.
        val chat = if (info.chat == info.pkg + "|") "" else info.chat.hashCode().toString()
        History.add(this, History.Entry(time = info.time, pkg = info.pkg, app = info.app, title = info.title, body = info.text, rules = ruleIds, outcome = outcome, raw = info.raw, state = state, chat = chat))
    }

    /**
     * May Hush save this one? Not when the History setting or a "Remove from history" rule says no.
     * later: it arrived earlier, when that rule's conditions may have been different.
     */
    private fun keeps(info: NotifInfo, force: Boolean, later: Boolean = false): Boolean {
        if (later && isPrivate(info)) return false
        val mode = Store.historyMode
        if (mode == "off" || (mode == "matched" && !force)) return false
        if (info.importance < Store.minImportance) return true
        val env = Engine.env(this, currentInterruptionFilter)
        return Store.rules().none { it.action.type == ActionType.REMOVE_HISTORY && Engine.matches(it, info, env) }
    }

    /** The app for the log, with the title only when History may keep it too. */
    private fun logName(info: NotifInfo, force: Boolean, later: Boolean = false): String =
        if (keeps(info, force, later)) "${info.app} «${info.title.take(40)}»" else info.app

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        active.remove(sbn.key)
        decisions.remove(sbn.key)
        queueSave()
        if (sbn.packageName == packageName) {
            Reminders.stop(this, "own:${sbn.id}")
            // Sticky copies come back when swiped away; only the Done button removes them.
            val kind = sbn.notification.extras.getString(Own.EXTRA_KIND)
            if (kind == ActionType.STICKY.name && (reason == REASON_CANCEL || reason == REASON_CANCEL_ALL)) {
                runCatching { getSystemService(NotificationManager::class.java).notify(sbn.tag, sbn.id, sbn.notification) }
                HushLog.add("Sticky note swiped away: put back")
            }
            // Hush's notifications were blocked: Android removes them all, and the originals are long gone.
            if (reason == REASON_PACKAGE_BANNED && Store.restoreWanted()) toRestore(sbn, snoozed = false)?.let { e ->
                Restore.setWaiting(this, (Restore.waiting(this) + e).distinctBy { it.id })
            }
        } else {
            Reminders.stop(this, sbn.key)
            // Swiped or opened just after an update of Hush: then it shouldn't come back as a copy.
            if (restoring) Restore.drop(this, Own.idFor(sbn.key))
            // How it ended, for rule suggestions: tapped, or swiped away without opening.
            if (Store.suggestions && sbn.isClearable) when (reason) {
                REASON_CLICK -> History.count(this, sbn.packageName, History.OPENED)
                REASON_CANCEL, REASON_CANCEL_ALL -> History.count(this, sbn.packageName, History.SWIPED)
            }
        }
    }

    private fun copyToClipboard(code: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("code", code)
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        cm.setPrimaryClip(clip)
    }

    private fun speak(info: NotifInfo, env: Env, secret: Boolean): Boolean {
        if (!Store.speakScreenOn && env.screenOn) return false
        if (env.ringer != AudioManager.RINGER_MODE_NORMAL || env.inCall) return false
        val text = if (secret) info.app + ". " + getString(R.string.secret_default)
        else listOf(info.app, info.title, info.text).filter { it.isNotBlank() }.distinct().joinToString(". ").take(400)
        val s = speaker ?: Speaker(this).also { speaker = it }
        s.say(text)
        return true
    }
}

/** Reads notifications aloud with the phone's text-to-speech voice. */
class Speaker(ctx: Context) : TextToSpeech.OnInitListener {
    private val tts = TextToSpeech(ctx.applicationContext, this)
    private var ready = false
    private val waiting = ArrayList<String>()

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            waiting.forEach { say(it) }
        } else HushLog.add("Text-to-speech is not available")
        waiting.clear()
    }

    fun say(text: String) {
        if (!ready) { waiting += text; return }
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "hush" + System.nanoTime())
    }

    fun shutdown() = runCatching { tts.shutdown() }
}

/** "14:05" in the phone's own format. */
fun clock(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

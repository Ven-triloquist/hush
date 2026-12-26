package dev.hush

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Calendar
import java.util.UUID

private val MARKS = Regex("\\p{M}+")
/** Any run of spaces, including the invisible special ones Android puts in times ("2:32\u202FPM"). */
private val SPACES = Regex("[\\s\\u00A0\\u2007\\u202F\\u2009\\u200A]+")
private val QUOTES = Regex("[\\u2018\\u2019\\u02BC]")

/** Lower case without accents, plain spaces and plain apostrophes, so "Café  it’s" matches "cafe it's". */
fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD)
    .replace(MARKS, "").replace(SPACES, " ").replace(QUOTES, "'").lowercase()

fun Int.has(flag: Int): Boolean = (this and flag) != 0

fun JSONArray.strings(): List<String> = (0 until length()).map { optString(it) }
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray.ints(): List<Int> = (0 until length()).map { optInt(it) }

inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
    enumValues<E>().firstOrNull { it.name == name } ?: fallback

/** "Contains": a list of words (any of them), or a group of filters joined with AND / OR. */
enum class FilterKind { PHRASE, GROUP }

data class Filter(
    val kind: FilterKind = FilterKind.PHRASE,
    val words: List<String> = emptyList(),
    /** Group only: true = all items must match (AND), false = any item (OR). */
    val all: Boolean = true,
    val items: List<Filter> = emptyList(),
    /** Turns the filter around: "doesn't contain". */
    val not: Boolean = false,
    /** Only while editing: a word that's typed but not added yet. */
    val typing: String = "",
) {
    fun matches(haystack: String): Boolean {
        val hit = when (kind) {
            FilterKind.PHRASE -> words.any { it.isNotBlank() && haystack.contains(norm(it.trim())) }
            FilterKind.GROUP -> when {
                items.isEmpty() -> true
                all -> items.all { it.matches(haystack) }
                else -> items.any { it.matches(haystack) }
            }
        }
        return if (not) !hit else hit
    }

    /** Drops empty phrases and groups; null when nothing is left. */
    fun cleaned(): Filter? = when (kind) {
        FilterKind.PHRASE -> {
            val w = (words + typing).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (w.isEmpty()) null else copy(words = w, items = emptyList(), typing = "")
        }
        FilterKind.GROUP -> {
            val i = items.mapNotNull { it.cleaned() }
            if (i.isEmpty()) null else copy(items = i, words = emptyList())
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind.name)
        .put("words", JSONArray(words))
        .put("all", all)
        .put("items", JSONArray(items.map { it.toJson() }))
        .put("not", not)
        .put("typing", typing)

    companion object {
        fun from(o: JSONObject): Filter = Filter(
            kind = enumOr(o.optString("kind"), FilterKind.PHRASE),
            words = o.optJSONArray("words")?.strings() ?: emptyList(),
            all = o.optBoolean("all", true),
            items = o.optJSONArray("items")?.objects()?.map { from(it) } ?: emptyList(),
            not = o.optBoolean("not", false),
            typing = o.optString("typing"),
        )
    }
}

/** What the phone is doing when a notification arrives. */
data class Env(
    val now: Long,
    val screenOn: Boolean,
    val inCall: Boolean,
    val dnd: Boolean,
    /** AudioManager ringer mode: 0 silent, 1 vibrate, 2 normal. */
    val ringer: Int,
)

/** AGE: the notification has been showing for a while. It makes the rule run later instead of on arrival. */
enum class CondType { TIME, SCREEN, CALL, DND, RINGER, AGE }

/** The "+" part of a rule. All conditions of a rule must hold. */
data class Condition(
    val type: CondType,
    /** 1 = Monday … 7 = Sunday. */
    val days: Set<Int> = (1..7).toSet(),
    /** Minutes after midnight. from > to means overnight (22:00–07:00). */
    val from: Int = 22 * 60,
    val to: Int = 7 * 60,
    /** Screen on / in a call / do not disturb on. */
    val on: Boolean = true,
    /** Ringer: 0 silent, 1 vibrate, 2 ring. */
    val mode: Int = 1,
    /** Age: minutes the notification has been showing (since it last changed). */
    val age: Int = 180,
) {
    /** AGE is checked separately (by the timer), so it counts as true here. */
    fun holds(env: Env): Boolean = when (type) {
        CondType.TIME -> inTime(env.now)
        CondType.SCREEN -> env.screenOn == on
        CondType.CALL -> env.inCall == on
        CondType.DND -> env.dnd == on
        CondType.RINGER -> env.ringer == mode
        CondType.AGE -> true
    }

    private fun inTime(now: Long): Boolean {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val today = isoDay(c)
        val yesterday = if (today == 1) 7 else today - 1
        return when {
            from == to -> today in days
            from < to -> today in days && m >= from && m < to
            else -> (m >= from && today in days) || (m < to && yesterday in days)
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("type", type.name)
        .put("days", JSONArray(days.sorted()))
        .put("from", from)
        .put("to", to)
        .put("on", on)
        .put("mode", mode)
        .put("age", age)

    companion object {
        fun from(o: JSONObject): Condition = Condition(
            age = o.optInt("age", 180),
            type = enumOr(o.optString("type"), CondType.TIME),
            days = o.optJSONArray("days")?.ints()?.toSet() ?: (1..7).toSet(),
            from = o.optInt("from", 22 * 60),
            to = o.optInt("to", 7 * 60),
            on = o.optBoolean("on", true),
            mode = o.optInt("mode", 1),
        )
    }
}

/** ISO day of the week: 1 = Monday … 7 = Sunday. */
fun isoDay(c: Calendar): Int = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1

enum class Category { SILENCE, ATTENTION, DELAY, CHANGE, DISMISS, AUTOMATION, COPY, SYSTEM }

/** Every action from the plan. ready = false: shown in the list as "coming later". */
enum class ActionType(val category: Category, val ready: Boolean = true) {
    MUTE(Category.SILENCE),
    COOLDOWN(Category.SILENCE),
    ALARM(Category.ATTENTION, false),
    POCKET(Category.ATTENTION, false),
    SPEAK(Category.ATTENTION),
    REMIND(Category.ATTENTION),
    UNSILENCE(Category.ATTENTION, false),
    SNOOZE_BUTTON(Category.DELAY),
    BATCH(Category.DELAY),
    BATCH_EVERY(Category.DELAY),
    CUSTOM_ALERT(Category.CHANGE),
    FLASHLIGHT(Category.CHANGE, false),
    SECRET(Category.CHANGE),
    STICKY(Category.CHANGE),
    SUMMARIZE(Category.CHANGE, false),
    SHARE_BUTTON(Category.CHANGE, false),
    DISMISS(Category.DISMISS),
    KEEP_IF(Category.DISMISS, false),
    UNDO_DISMISS(Category.DISMISS, false),
    OPEN(Category.AUTOMATION, false),
    PRESS_BUTTON(Category.AUTOMATION, false),
    REPLY(Category.AUTOMATION, false),
    COPY_CODE(Category.COPY),
    REMOVE_HISTORY(Category.SYSTEM),
    SET_RINGER(Category.SYSTEM, false),
    TASKER(Category.SYSTEM, false),
}

/** Actions that make sense for a notification that has been showing a while (its sound already played). */
fun ActionType.worksWhenAged(): Boolean = when (this) {
    ActionType.DISMISS, ActionType.REMIND, ActionType.SPEAK, ActionType.CUSTOM_ALERT,
    ActionType.BATCH, ActionType.BATCH_EVERY, ActionType.SNOOZE_BUTTON -> true
    else -> false
}

/** Actions that can also be run on notifications already showing (after saving a rule, or from its menu). */
fun ActionType.appliesNow(): Boolean = when (this) {
    ActionType.DISMISS, ActionType.BATCH, ActionType.BATCH_EVERY,
    ActionType.SECRET, ActionType.STICKY, ActionType.SNOOZE_BUTTON -> true
    else -> false
}

/** Hush shows its own copy and removes the original, so it must be allowed to show notifications. */
fun ActionType.makesCopy(): Boolean = this == ActionType.SECRET || this == ActionType.STICKY || this == ActionType.SNOOZE_BUTTON

/** One action with all its options; each type uses only the fields it needs. */
data class Action(
    val type: ActionType = ActionType.MUTE,
    /** Cooldown period, reminder interval or snooze length, in minutes. */
    val minutes: Int = 5,
    /** Cooldown: per chat (true) or per app. */
    val perChat: Boolean = true,
    /** Cooldown: dismiss repeats instead of muting them. */
    val dismiss: Boolean = false,
    /** Batch: delivery times in minutes after midnight. */
    val times: List<Int> = listOf(7 * 60, 18 * 60),
    /** Batch every: hours. */
    val hours: Int = 2,
    /** Secret: replacement text. */
    val text: String = "",
    /** Remind me: how many times at most. */
    val repeats: Int = 5,
    /** Custom alert: "app", "none", a preset name or "custom:0,200,100,300". */
    val vibration: String = "app",
    /** Custom alert: "app", "none" or a sound URI. */
    val sound: String = "app",
    val soundName: String = "",
    /** Snooze button: until this time of day (minutes after midnight) instead of for some minutes; -1 = off. */
    val until: Int = -1,
) {
    /** Hush has to take over notification sounds for these to work. */
    fun needsSoundControl(): Boolean =
        type == ActionType.MUTE || type == ActionType.CUSTOM_ALERT || (type == ActionType.COOLDOWN && !dismiss)

    fun toJson(): JSONObject = JSONObject()
        .put("type", type.name)
        .put("minutes", minutes)
        .put("perChat", perChat)
        .put("dismiss", dismiss)
        .put("times", JSONArray(times))
        .put("hours", hours)
        .put("text", text)
        .put("repeats", repeats)
        .put("vibration", vibration)
        .put("sound", sound)
        .put("soundName", soundName)
        .put("until", until)

    companion object {
        fun defaults(t: ActionType): Action = when (t) {
            ActionType.SNOOZE_BUTTON -> Action(t, minutes = 30)
            ActionType.REMIND -> Action(t, minutes = 5, repeats = 5)
            else -> Action(t)
        }

        fun from(o: JSONObject): Action = Action(
            type = enumOr(o.optString("type"), ActionType.MUTE),
            minutes = o.optInt("minutes", 5),
            perChat = o.optBoolean("perChat", true),
            dismiss = o.optBoolean("dismiss", false),
            times = o.optJSONArray("times")?.ints() ?: listOf(7 * 60, 18 * 60),
            hours = o.optInt("hours", 2),
            text = o.optString("text"),
            repeats = o.optInt("repeats", 5),
            vibration = o.optString("vibration", "app"),
            sound = o.optString("sound", "app"),
            soundName = o.optString("soundName"),
            until = o.optInt("until", -1),
        )
    }
}

/**
 * What offers usually say, in English and Dutch. A word also matches inside a longer one, so these are
 * left out on purpose: "sale" (Jerusalem), "deal" (iDEAL), "actiecode" (transactiecode), "promo" (promotie),
 * "shop nu" (workshop nummer). "Free delivery" isn't here either: order confirmations say that too.
 */
val PROMO_WORDS = listOf(
    "korting", "aanbieding", "uitverkoop", "halve prijs", "1+1 gratis", "deal van de dag",
    "discount", "% off", "half price", "half-price", "promo code", "promocode", "special offer", "exclusive offer",
    "limited time offer", "limited-time offer", "flash sale", "summer sale", "winter sale", "season sale",
    "black friday", "cyber monday",
)

/** "When I get a notification from [apps] that [filter] [+ conditions] then [action]". */
data class Rule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val enabled: Boolean = true,
    /** Disabled for a while: the rule does nothing until this time. */
    val pausedUntil: Long = 0,
    /** Package names; empty = any app. */
    val apps: List<String> = emptyList(),
    /** null = any content. */
    val filter: Filter? = null,
    val conditions: List<Condition> = emptyList(),
    val action: Action = Action(),
) {
    fun activeAt(now: Long) = enabled && now >= pausedUntil

    /** Has a "showing for" condition: runs on notifications that have been showing, not on arrival. */
    fun isAged(): Boolean = conditions.any { it.type == CondType.AGE }

    fun ageMinutes(): Int = conditions.firstOrNull { it.type == CondType.AGE }?.age ?: 0

    /** Hush must take over sounds for this rule (never for "showing for" rules: their sound already played). */
    fun needsSoundControl(): Boolean = !isAged() && action.needsSoundControl()

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("enabled", enabled)
        .put("pausedUntil", pausedUntil)
        .put("apps", JSONArray(apps))
        .put("filter", filter?.toJson() ?: JSONObject.NULL)
        .put("conditions", JSONArray(conditions.map { it.toJson() }))
        .put("action", action.toJson())

    companion object {
        /** Does this version know everything in it? If not, reading it would turn it into another rule. */
        fun knows(o: JSONObject): Boolean {
            fun known(f: JSONObject): Boolean = FilterKind.entries.any { it.name == f.optString("kind") } &&
                f.optJSONArray("items")?.objects().orEmpty().all { known(it) }
            val type = o.optJSONObject("action")?.optString("type")
            return ActionType.entries.any { it.ready && it.name == type } &&
                o.optJSONArray("conditions")?.objects().orEmpty().all { c -> CondType.entries.any { it.name == c.optString("type") } } &&
                o.optJSONObject("filter")?.let { known(it) } != false
        }

        fun from(o: JSONObject): Rule = Rule(
            id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
            name = o.optString("name"),
            enabled = o.optBoolean("enabled", true),
            pausedUntil = o.optLong("pausedUntil", 0),
            apps = o.optJSONArray("apps")?.strings() ?: emptyList(),
            filter = o.optJSONObject("filter")?.let { Filter.from(it) },
            conditions = o.optJSONArray("conditions")?.objects()?.map { Condition.from(it) } ?: emptyList(),
            action = o.optJSONObject("action")?.let { Action.from(it) } ?: Action(),
        )
    }
}

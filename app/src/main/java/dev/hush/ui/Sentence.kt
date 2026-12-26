package dev.hush.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import dev.hush.Action
import dev.hush.ActionType
import dev.hush.Apps
import dev.hush.Category
import dev.hush.CondType
import dev.hush.Condition
import dev.hush.Engine
import dev.hush.Filter
import dev.hush.FilterKind
import dev.hush.History
import dev.hush.R
import dev.hush.Rule
import dev.hush.Store
import dev.hush.appliesNow
import dev.hush.makesCopy
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

/** Turns rules into the sentence "When I get a notification from … that … then …". */
object Sentence {

    fun hhmm(minutes: Int): String = String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60)

    fun apps(ctx: Context, apps: List<String>): String = when (apps.size) {
        0 -> ctx.getString(R.string.any_app)
        1 -> Apps.label(ctx, apps[0])
        2 -> Apps.label(ctx, apps[0]) + ", " + Apps.label(ctx, apps[1])
        else -> ctx.getString(R.string.apps_more, Apps.label(ctx, apps[0]), apps.size - 1)
    }

    fun filter(ctx: Context, f: Filter?): String {
        if (f == null) return ctx.getString(R.string.f_anything)
        return when (f.kind) {
            FilterKind.PHRASE -> ctx.getString(if (f.not) R.string.f_not_contains else R.string.f_contains, words(ctx, f))
            FilterKind.GROUP -> ctx.getString(
                when {
                    f.not -> R.string.f_group_not
                    f.all -> R.string.f_group_all
                    else -> R.string.f_group_any
                },
                f.items.size,
            )
        }
    }

    private fun words(ctx: Context, f: Filter): String =
        f.words.take(4).joinToString(" " + ctx.getString(R.string.f_or) + " ") { "“$it”" } + if (f.words.size > 4) " …" else ""

    fun dayShort(ctx: Context, iso: Int): String {
        val locale = ctx.resources.configuration.locales[0] ?: Locale.getDefault()
        val sym = DateFormatSymbols.getInstance(locale).shortWeekdays
        val cal = if (iso == 7) Calendar.SUNDAY else iso + 1
        return sym[cal].replace(".", "")
    }

    fun days(ctx: Context, days: Set<Int>): String = when (days) {
        (1..7).toSet() -> ""
        (1..5).toSet() -> ctx.getString(R.string.d_weekdays)
        setOf(6, 7) -> ctx.getString(R.string.d_weekend)
        else -> days.sorted().joinToString(", ") { dayShort(ctx, it) }
    }

    fun condition(ctx: Context, c: Condition): String = when (c.type) {
        CondType.TIME -> {
            val d = days(ctx, c.days)
            if (d.isEmpty()) ctx.getString(R.string.c_time, hhmm(c.from), hhmm(c.to))
            else ctx.getString(R.string.c_time_days, hhmm(c.from), hhmm(c.to), d)
        }
        CondType.SCREEN -> ctx.getString(if (c.on) R.string.c_screen_on else R.string.c_screen_off)
        CondType.CALL -> ctx.getString(if (c.on) R.string.c_call_on else R.string.c_call_off)
        CondType.DND -> ctx.getString(if (c.on) R.string.c_dnd_on else R.string.c_dnd_off)
        CondType.RINGER -> ctx.getString(
            when (c.mode) {
                0 -> R.string.c_ringer_silent
                1 -> R.string.c_ringer_vibrate
                else -> R.string.c_ringer_normal
            }
        )
        CondType.AGE -> ctx.getString(R.string.c_age, duration(ctx, c.age))
    }

    /** "15 min", "3 hours", "1 day", "2 days". */
    fun duration(ctx: Context, minutes: Int): String = when {
        minutes < 60 -> ctx.getString(R.string.dur_min, minutes)
        minutes % 1440 == 0 && minutes > 1440 -> ctx.getString(R.string.dur_days, minutes / 1440)
        minutes == 1440 -> ctx.getString(R.string.dur_day)
        minutes == 60 -> ctx.getString(R.string.dur_hour)
        minutes % 60 == 0 -> ctx.getString(R.string.dur_h, minutes / 60)
        else -> ctx.getString(R.string.dur_min, minutes)
    }

    @StringRes
    fun condTitle(t: CondType): Int = when (t) {
        CondType.TIME -> R.string.ct_time
        CondType.SCREEN -> R.string.ct_screen
        CondType.CALL -> R.string.ct_call
        CondType.DND -> R.string.ct_dnd
        CondType.RINGER -> R.string.ct_ringer
        CondType.AGE -> R.string.ct_age
    }

    fun vibrationName(ctx: Context, v: String): String = ctx.getString(
        when {
            v == "app" -> R.string.vib_app
            v == "none" -> R.string.vib_none
            v == "short" -> R.string.vib_short
            v == "double" -> R.string.vib_double
            v == "long" -> R.string.vib_long
            v == "heartbeat" -> R.string.vib_heartbeat
            v == "sos" -> R.string.vib_sos
            v.startsWith("custom:") -> R.string.vib_custom
            else -> R.string.vib_app
        }
    )

    fun soundName(ctx: Context, a: Action): String = when (a.sound) {
        "app" -> ctx.getString(R.string.snd_app)
        "none", "" -> ctx.getString(R.string.snd_none)
        else -> a.soundName.ifBlank { ctx.getString(R.string.snd_picked) }
    }

    fun action(ctx: Context, a: Action?): String {
        if (a == null) return ctx.getString(R.string.a_choose)
        return when (a.type) {
            ActionType.MUTE -> ctx.getString(R.string.a_mute)
            ActionType.COOLDOWN -> ctx.getString(
                if (a.dismiss) R.string.a_cooldown_dismiss else R.string.a_cooldown_mute,
                a.minutes,
                ctx.getString(if (a.perChat) R.string.per_chat else R.string.per_app),
            )
            ActionType.DISMISS -> ctx.getString(R.string.a_dismiss)
            ActionType.BATCH -> ctx.getString(
                R.string.a_batch,
                a.times.sorted().joinToString(" " + ctx.getString(R.string.f_or) + " ") { hhmm(it) },
            )
            ActionType.BATCH_EVERY -> ctx.getString(R.string.a_batch_every, a.hours)
            ActionType.SNOOZE_BUTTON ->
                if (a.until >= 0) ctx.getString(R.string.a_snooze_until, hhmm(a.until)) else ctx.getString(R.string.a_snooze, a.minutes)
            ActionType.SECRET -> ctx.getString(R.string.a_secret, a.text.ifBlank { ctx.getString(R.string.secret_default) })
            ActionType.STICKY -> ctx.getString(R.string.a_sticky)
            ActionType.COPY_CODE -> ctx.getString(R.string.a_code)
            ActionType.SPEAK -> ctx.getString(R.string.a_speak)
            ActionType.REMIND -> ctx.getString(R.string.a_remind, a.minutes, a.repeats)
            ActionType.CUSTOM_ALERT -> ctx.getString(R.string.a_custom, vibrationName(ctx, a.vibration), soundName(ctx, a))
            ActionType.REMOVE_HISTORY -> ctx.getString(R.string.a_remove_history)
            else -> ctx.getString(title(a.type))
        }
    }

    @StringRes
    fun title(t: ActionType): Int = when (t) {
        ActionType.MUTE -> R.string.t_mute
        ActionType.COOLDOWN -> R.string.t_cooldown
        ActionType.ALARM -> R.string.t_alarm
        ActionType.POCKET -> R.string.t_pocket
        ActionType.SPEAK -> R.string.t_speak
        ActionType.REMIND -> R.string.t_remind
        ActionType.UNSILENCE -> R.string.t_unsilence
        ActionType.SNOOZE_BUTTON -> R.string.t_snooze
        ActionType.BATCH -> R.string.t_batch
        ActionType.BATCH_EVERY -> R.string.t_batch_every
        ActionType.CUSTOM_ALERT -> R.string.t_custom
        ActionType.FLASHLIGHT -> R.string.t_flashlight
        ActionType.SECRET -> R.string.t_secret
        ActionType.STICKY -> R.string.t_sticky
        ActionType.SUMMARIZE -> R.string.t_summarize
        ActionType.SHARE_BUTTON -> R.string.t_share
        ActionType.DISMISS -> R.string.t_dismiss
        ActionType.KEEP_IF -> R.string.t_keep_if
        ActionType.UNDO_DISMISS -> R.string.t_undo_dismiss
        ActionType.OPEN -> R.string.t_open
        ActionType.PRESS_BUTTON -> R.string.t_press
        ActionType.REPLY -> R.string.t_reply
        ActionType.COPY_CODE -> R.string.t_code
        ActionType.REMOVE_HISTORY -> R.string.t_remove_history
        ActionType.SET_RINGER -> R.string.t_set_ringer
        ActionType.TASKER -> R.string.t_tasker
    }

    @StringRes
    fun help(t: ActionType): Int = when (t) {
        ActionType.MUTE -> R.string.h_mute
        ActionType.COOLDOWN -> R.string.h_cooldown
        ActionType.SPEAK -> R.string.h_speak
        ActionType.REMIND -> R.string.h_remind
        ActionType.SNOOZE_BUTTON -> R.string.h_snooze
        ActionType.BATCH -> R.string.h_batch
        ActionType.BATCH_EVERY -> R.string.h_batch_every
        ActionType.CUSTOM_ALERT -> R.string.h_custom
        ActionType.SECRET -> R.string.h_secret
        ActionType.STICKY -> R.string.h_sticky
        ActionType.DISMISS -> R.string.h_dismiss
        ActionType.COPY_CODE -> R.string.h_code
        ActionType.REMOVE_HISTORY -> R.string.h_remove_history
        else -> R.string.coming_later
    }

    @StringRes
    fun category(c: Category): Int = when (c) {
        Category.SILENCE -> R.string.cat_silence
        Category.ATTENTION -> R.string.cat_attention
        Category.DELAY -> R.string.cat_delay
        Category.CHANGE -> R.string.cat_change
        Category.DISMISS -> R.string.cat_dismiss
        Category.AUTOMATION -> R.string.cat_automation
        Category.COPY -> R.string.cat_copy
        Category.SYSTEM -> R.string.cat_system
    }

    fun ruleName(ctx: Context, r: Rule): String =
        r.name.ifBlank { apps(ctx, r.apps) + " · " + ctx.getString(title(r.action.type)) }

    /** The full sentence with the chosen parts in bold and colour. */
    fun annotated(ctx: Context, r: Rule, accent: Color): AnnotatedString = buildAnnotatedString {
        val bold = SpanStyle(fontWeight = FontWeight.SemiBold, color = accent)
        append(ctx.getString(if (r.isAged()) R.string.s_when_aged else R.string.s_when)); append(" ")
        withStyle(bold) { append(apps(ctx, r.apps)) }
        append(" "); append(ctx.getString(R.string.s_that)); append(" ")
        withStyle(bold) { append(filter(ctx, r.filter)) }
        // "has been showing for …" reads best right after the notification part.
        r.conditions.sortedBy { if (it.type == CondType.AGE) 0 else 1 }.forEachIndexed { i, c ->
            append(if (i == 0) " " else " " + ctx.getString(R.string.s_and) + " ")
            withStyle(bold) { append(condition(ctx, c)) }
        }
        append(" "); append(ctx.getString(R.string.s_then)); append(" ")
        withStyle(bold) { append(action(ctx, r.action)) }
    }

    /** The rule card's first line: what the rule does. */
    fun what(ctx: Context, r: Rule): String = capital(action(ctx, r.action))

    /** The rule card's second line: when it does that. Empty when the name already says it all. */
    fun whenLine(ctx: Context, r: Rule): String {
        val f = r.filter
        val text = when {
            f == null -> null
            f.kind == FilterKind.PHRASE -> ctx.getString(if (f.not) R.string.w_not_contains else R.string.w_contains, words(ctx, f))
            else -> ctx.getString(if (f.not) R.string.w_group_not else if (f.all) R.string.w_group_all else R.string.w_group_any, f.items.size)
        }
        val conditions = r.conditions.sortedBy { if (it.type == CondType.AGE) 0 else 1 }
            .map { if (it.type == CondType.AGE) ctx.getString(R.string.w_age, duration(ctx, it.age)) else condition(ctx, it) }
        // A rule without a name of its own already has the app in its title.
        val app = if (r.name.isBlank()) null else apps(ctx, r.apps)
        return capital((listOfNotNull(app, text) + conditions).joinToString(" · "))
    }

    private fun capital(s: String) = s.replaceFirstChar { it.uppercase() }

    /** Why a rule left (or would leave) a notification from History alone. */
    fun miss(ctx: Context, r: Rule, m: Engine.Miss): String = when (m.part) {
        Engine.Part.APP -> ctx.getString(R.string.miss_app)
        Engine.Part.IMPORTANCE -> ctx.getString(if (m.known) R.string.miss_importance else R.string.miss_importance_unknown)
        Engine.Part.TEXT -> ctx.getString(R.string.miss_text, filter(ctx, r.filter))
        Engine.Part.CODE -> ctx.getString(R.string.o_nocode)
        Engine.Part.CONDITION -> ctx.getString(
            if (m.known) R.string.miss_condition else R.string.miss_unknown,
            m.condition?.let { condition(ctx, it) }.orEmpty(),
        )
    }

    /** What this rule did with a notification from History, or why it did nothing. */
    fun why(ctx: Context, r: Rule, e: History.Entry): String {
        if (r.id in e.rules) {
            // It wanted to take the notification away, but Android doesn't allow that for this one.
            val fixed = "FIXED" in e.outcome.split(',') && (r.action.type.appliesNow() || (r.action.type == ActionType.COOLDOWN && r.action.dismiss))
            return ctx.getString(if (fixed) R.string.o_fixed else R.string.why_ran)
        }
        val (stopped, unknown) = Engine.misses(r, e, Store.minImportance).partition { it.known }
        val answer = when {
            stopped.isNotEmpty() -> stopped.joinToString("\n") { miss(ctx, r, it) }
            "NOSHOW" in e.outcome.split(',') && r.action.type.makesCopy() -> ctx.getString(R.string.o_noshow)
            !r.activeAt(System.currentTimeMillis()) -> ctx.getString(R.string.why_off)
            r.isAged() -> ctx.getString(R.string.why_aged, duration(ctx, r.ageMinutes()))
            else -> ctx.getString(R.string.why_fits)
        }
        return (listOf(answer) + unknown.map { miss(ctx, r, it) }).joinToString("\n")
    }

    /** The colour that goes with an outcome; null when nothing was done. */
    fun outcomeCategory(code: String): Category? {
        val names = code.split(',').map { it.substringBefore(':') }
        if ("FIXED" in names || "NOSHOW" in names) return null
        return names.firstNotNullOfOrNull {
            when (it) {
                "MUTE", "COOLDOWN_MUTE", "COOLDOWN_DISMISS" -> Category.SILENCE
                "DISMISS" -> Category.DISMISS
                "BATCH", "DELIVERED", "SNOOZE_BUTTON" -> Category.DELAY
                "SECRET", "STICKY", "CUSTOM" -> Category.CHANGE
                "CODE" -> Category.COPY
                "SPEAK", "REMIND" -> Category.ATTENTION
                else -> null
            }
        }
    }

    /** History outcome codes ("MUTE,SPEAK") in plain words. */
    fun outcome(ctx: Context, code: String): String = code.split(',').filter { it.isNotEmpty() }.joinToString(" · ") { c ->
        val name = c.substringBefore(':')
        when (name) {
            "MUTE" -> ctx.getString(R.string.o_mute)
            "COOLDOWN_MUTE" -> ctx.getString(R.string.o_cooldown_mute)
            "COOLDOWN_DISMISS" -> ctx.getString(R.string.o_cooldown_dismiss)
            "DISMISS" -> ctx.getString(R.string.o_dismiss)
            "BATCH" -> ctx.getString(R.string.o_batch, dev.hush.clock(c.substringAfter(':').toLongOrNull() ?: 0L))
            "DELIVERED" -> ctx.getString(R.string.o_delivered)
            "SNOOZE_BUTTON" -> ctx.getString(R.string.o_snooze)
            "SECRET" -> ctx.getString(R.string.o_secret)
            "STICKY" -> ctx.getString(R.string.o_sticky)
            "CODE" -> ctx.getString(R.string.o_code)
            "NOCODE" -> ctx.getString(R.string.o_nocode)
            "SPEAK" -> ctx.getString(R.string.o_speak)
            "REMIND" -> ctx.getString(R.string.o_remind)
            "CUSTOM" -> ctx.getString(R.string.o_custom)
            "FIXED" -> ctx.getString(R.string.o_fixed)
            "NOSHOW" -> ctx.getString(R.string.o_noshow)
            "NOW" -> ctx.getString(R.string.o_now)
            "AGED" -> ctx.getString(R.string.o_aged, duration(ctx, c.substringAfter(':').toIntOrNull() ?: 0))
            else -> name
        }
    }
}

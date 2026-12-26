package dev.hush.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hush.Apps
import dev.hush.Engine
import dev.hush.History
import dev.hush.R
import dev.hush.Store
import dev.hush.clock
import dev.hush.hasAccess
import dev.hush.norm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** History keeps 14 days, so the day picker goes back 13 days from today. */
private const val DAYS_KEPT = 14

/** Which days the chips choose: -1 is the last 7 days, 0 today, 1 yesterday, and so on. */
private const val WEEK = -1

private const val ALL = "all"
private const val HANDLED = "handled"
private const val APPS = "apps"

/** Midnight at the start of the day [back] days ago (safe across daylight-saving changes). */
private fun dayStart(back: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, -back)
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** One row of the list. more: how many follow from the same chat (0: none, or this is one of those). */
private class ListRow(val e: History.Entry, val fold: Long, val more: Int, val handled: Int, val inner: Boolean)

/** Messages from one chat right after each other become one row; tapped open, the others are listed below it. */
private fun lines(list: List<History.Entry>, unfolded: List<Long>): List<ListRow> = History.folds(list).flatMap { f ->
    // The oldest one's id: that stays the same when a new message joins the row.
    val id = f.minOf { it.id }
    val rest = f.drop(1)
    listOf(ListRow(f[0], id, rest.size, History.tally(rest).handled, inner = false)) +
        if (id in unfolded) rest.map { ListRow(it, id, 0, 0, inner = true) } else emptyList()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(modifier: Modifier, onMakeRule: (pkg: String, from: History.Entry?) -> Unit, onRule: (id: String) -> Unit) {
    val ctx = LocalContext.current
    /** All, only what a rule handled, or one row per app. */
    var view by rememberSaveable { mutableStateOf(ALL) }
    var day by rememberSaveable { mutableIntStateOf(0) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var open by remember { mutableStateOf<History.Entry?>(null) }
    /** Tapped an app under Apps: everything on the page is about that app only. */
    var onlyApp by rememberSaveable { mutableStateOf<String?>(null) }
    /** Searching looks through all 14 days instead of the chosen one. */
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val searching = query.isNotBlank()
    /** The chats that are tapped open. */
    var unfolded by rememberSaveable { mutableStateOf(listOf<Long>()) }
    val list = rememberLazyListState()
    val appsList = rememberLazyListState()
    val dayList = rememberLazyListState()
    val scope = rememberCoroutineScope()

    fun toTop() { scope.launch { list.scrollToItem(0) } }
    fun closeSearch() { query = ""; searchOpen = false; toTop() }
    fun backToApps() { onlyApp = null; view = APPS }
    // Back from one app's notifications goes to the apps it came from; an open search closes first.
    BackHandler(enabled = onlyApp != null) { backToApps() }
    BackHandler(enabled = searchOpen) { closeSearch() }

    val v = History.version.intValue
    // Looked up again when Hush comes back to the front, so an open page moves along after midnight.
    @Suppress("UNUSED_VARIABLE") val tick = resumeTick()
    val access = hasAccess(ctx)
    val todayStart = dayStart(0)
    val q = norm(query.trim())
    // null until the first load is done. After that the old list stays until the new one is there.
    val result by produceState<Pair<String, List<History.Entry>>?>(null, v, day, todayStart, q) {
        if (q.isNotEmpty()) delay(250) // wait until the typing pauses
        val from = if (day == WEEK) dayStart(6) else dayStart(day)
        val to = if (day <= 0) Long.MAX_VALUE else dayStart(day - 1)
        value = q to withContext(Dispatchers.IO) {
            if (q.isEmpty()) History.between(ctx, from, to)
            else {
                val words = q.split(' ').filter { it.isNotEmpty() }
                History.everything(ctx).filter { e -> norm(e.app + "\n" + e.title + "\n" + e.body).let { text -> words.all { it in text } } }
            }
        }
    }
    val loading = result?.first != q
    // While typing, the last results stay; after closing the search they aren't this day's list.
    val entries = if (loading && q.isEmpty()) emptyList() else result?.second.orEmpty()
    val rules = Store.rules()
    val mode = Store.historyMode

    val app = onlyApp
    val here = remember(entries, app) { if (app == null) entries else entries.filter { it.pkg == app } }
    val tally = remember(here) { History.tally(here) }
    // "Only what a rule handled" is saved: the two numbers and the two lists would be the same.
    val onlyHandledSaved = mode == "matched" && tally.handled == tally.counted.size && here.all { it.rules.isNotEmpty() || it.isFollowUp() }
    val shows = if (onlyHandledSaved && view == HANDLED) ALL else view
    val base = remember(here, shows) { if (shows == HANDLED) here.filter { it.rules.isNotEmpty() } else here }
    val shown = remember(base, newestFirst) { if (newestFirst) base else base.reversed() }
    // One entry per app, busiest first (worked out once per load, not on every redraw).
    val byApp = remember(entries) { entries.groupBy { it.pkg }.map { (pkg, l) -> Triple(pkg, l.first(), History.tally(l)) }.sortedByDescending { it.third.counted.size } }

    val today = stringResource(R.string.range_today)
    val yesterday = stringResource(R.string.range_yesterday)
    val dayFormat = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
    fun dayName(start: Long) = when (start) {
        todayStart -> today
        dayStart(1) -> yesterday
        else -> dayFormat.format(start)
    }
    val severalDays = day == WEEK || searching
    val byDay = remember(shown, severalDays, searching, unfolded) {
        val days = if (severalDays) shown.groupBy { Engine.startOfDay(it.time) } else mapOf(todayStart to shown)
        // A search shows every notification it found.
        days.mapValues { (_, l) -> if (searching) l.map { ListRow(it, it.id, 0, 0, inner = false) } else lines(l, unfolded) }
    }

    Column(modifier.fillMaxSize().imePadding()) {
        if (searchOpen) SearchField(query, stringResource(R.string.history_search), onQuery = { query = it; toTop() }, onClose = ::closeSearch)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            DayPicker(day, todayStart, dayList, ::dayName, Modifier.weight(1f)) { day = it; toTop() }
            IconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, stringResource(R.string.search)) }
        }
        if (result == null) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SkeletonRow(150.dp)
                repeat(4) { SkeletonRow() }
            }
        } else LazyColumn(
            Modifier.fillMaxSize(),
            state = if (shows == APPS && app == null) appsList else list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (app != null) item(key = "app") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::backToApps) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                    AppIcon(app, 24.dp)
                    Text(
                        entries.firstOrNull { it.pkg == app }?.app ?: Apps.label(ctx, app),
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = { onMakeRule(app, null) }) { Text(stringResource(R.string.make_rule)) }
                }
            }
            if (!access && !searchOpen) item(key = "access") { AccessCard(stringResource(R.string.history_empty_access)) }
            if (searching) item(key = "found") {
                Text(
                    // While a search runs, the old list isn't its result.
                    if (loading) "–" else stringResource(R.string.history_found, base.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else if (mode != "off" || here.isNotEmpty()) item(key = "hero") {
                GradientCard(Gradients.header) {
                    val total = tally.counted.size
                    val handled = (if (loading) "–" else tally.handled.toString()) to stringResource(R.string.cap_handled)
                    if (onlyHandledSaved) HeroNumbers(handled)
                    else HeroNumbers((if (loading) "–" else total.toString()) to ctx.resources.getQuantityString(R.plurals.cap_notifications, total), handled)
                    Gap(8.dp)
                    HourBars(tally.counted, highlightNow = day == 0)
                    Text(
                        stringResource(if (day == WEEK) R.string.hours_caption_week else R.string.hours_caption),
                        color = Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            item(key = "view") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        fun pick(to: String) { view = to; toTop() }
                        ChoiceChip(stringResource(R.string.view_all), shows == ALL) { pick(ALL) }
                        if (!onlyHandledSaved) ChoiceChip(stringResource(R.string.view_handled), shows == HANDLED) { pick(HANDLED) }
                        if (app == null) ChoiceChip(stringResource(R.string.view_apps), shows == APPS) { pick(APPS) }
                    }
                    if (shows != APPS) IconButton(onClick = { newestFirst = !newestFirst; toTop() }) {
                        Icon(painterResource(R.drawable.ic_swap_vert), stringResource(if (newestFirst) R.string.sort_newest else R.string.sort_oldest))
                    }
                }
            }
            if (base.isEmpty()) item(key = "empty") {
                if (!loading) PlainCard {
                    Text(
                        stringResource(
                            when {
                                here.isNotEmpty() -> R.string.history_none_handled
                                searching && app != null -> R.string.history_none_found_app
                                searching -> R.string.history_none_found
                                mode == "off" -> R.string.history_off
                                app != null -> R.string.history_none_app
                                mode == "matched" -> R.string.history_none_matched
                                day == WEEK -> R.string.history_none_week
                                day != 0 -> R.string.history_none_day
                                !access -> R.string.history_empty_body
                                else -> R.string.history_none_today
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (shows == APPS && app == null) {
                val max = byApp.maxOfOrNull { it.third.counted.size } ?: 1
                items(byApp, key = { "app:" + it.first }) { (pkg, last, t) ->
                    AppRow(last, t, max, severalDays, Modifier.animateItem()) { onlyApp = pkg; view = ALL; toTop() }
                }
            } else {
                byDay.forEach { (start, l) ->
                    if (severalDays) item(key = "day:$start") {
                        Text(
                            dayName(start),
                            Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(l, key = { it.e.id }) { line ->
                        val isOpen = line.fold in unfolded
                        EntryRow(
                            line.e,
                            withDay = false,
                            Modifier.animateItem().padding(start = if (line.inner) 24.dp else 0.dp),
                            inApp = app != null,
                            more = when {
                                line.more == 0 -> null
                                isOpen -> stringResource(R.string.fold_less)
                                line.handled > 0 -> stringResource(R.string.fold_more_handled, line.more, line.handled)
                                else -> stringResource(R.string.fold_more, line.more)
                            },
                            onMore = { unfolded = if (isOpen) unfolded - line.fold else unfolded + line.fold },
                        ) { open = line.e }
                    }
                }
            }
        }
    }

    open?.let { e ->
        Sheet(onDismiss = { open = null }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(e.pkg, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(e.app, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(dayAndClock(e.time), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (e.title.isNotBlank()) Text(e.title, style = MaterialTheme.typography.titleMedium)
                    if (e.body.isNotBlank()) Text(e.body, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (e.outcome.isNotEmpty()) Outcome(e.outcome)
            // Tap a rule's name to open it.
            val by = e.rules.mapNotNull { id -> rules.firstOrNull { it.id == id } }
            if (by.isNotEmpty()) FlowRow {
                Text(
                    stringResource(R.string.handled_by),
                    Modifier.align(Alignment.CenterVertically),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                by.forEach { r -> TextButton(onClick = { open = null; onRule(r.id) }) { Text(Sentence.ruleName(ctx, r)) } }
            } else if (e.rules.isNotEmpty() || e.outcome.isEmpty()) Text(
                stringResource(if (e.rules.isNotEmpty()) R.string.detail_rule_gone else R.string.detail_no_rule),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Each rule that looks at this app: did it run, and if not, what stopped it?
            val mine = rules.filter { it.apps.isEmpty() || e.pkg in it.apps }
            if (mine.isNotEmpty() && !e.isFollowUp()) {
                var why by remember(e) { mutableStateOf(false) }
                TextButton(onClick = { why = !why }) { Text(stringResource(if (why) R.string.why_hide else R.string.why_show)) }
                if (why) mine.forEach { r ->
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        Text(Sentence.ruleName(ctx, r), style = MaterialTheme.typography.labelLarge)
                        Text(Sentence.why(ctx, r, e), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Gap(4.dp)
            Button(onClick = { open = null; onMakeRule(e.pkg, e) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.make_rule_like))
            }
            OutlinedButton(onClick = { open = null; onMakeRule(e.pkg, null) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.make_rule_for, e.app))
            }
        }
    }
}

/** One app under Apps: how many it sent, how many a rule handled, and when the last one came. */
@Composable
private fun AppRow(last: History.Entry, t: History.Tally, max: Int, withDay: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val n = t.counted.size
    PlainCard(modifier, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(last.pkg, 32.dp)
            Spacer(Modifier.width(10.dp))
            Text(last.app, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(n.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Gap(6.dp)
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Box(Modifier.fillMaxWidth(n.toFloat() / max).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
        }
        Gap(4.dp)
        Text(
            stringResource(R.string.app_caption, t.handled, if (withDay) dayAndClock(last.time) else clock(last.time)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** What Hush did, with the colour of that kind of action (grey: left alone). */
@Composable
private fun Outcome(code: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(Sentence.outcomeCategory(code)?.let { Gradients.solid(it) } ?: MaterialTheme.colorScheme.outline, 8.dp)
        Text(Sentence.outcome(LocalContext.current, code), Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * One notification: its title and text first, then the app and what Hush did with it (or a note instead).
 * inApp: the page is about one app, so its name isn't repeated. more: the button for the rest of the chat.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryRow(e: History.Entry, withDay: Boolean, modifier: Modifier = Modifier, note: String? = null, inApp: Boolean = false, more: String? = null, onMore: () -> Unit = {}, onClick: (() -> Unit)? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(e.pkg, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.title.ifBlank { e.app }, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (withDay) dayAndClock(e.time) else clock(e.time),
                    Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (e.body.isNotBlank()) Text(e.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val app = e.title.isNotBlank() && !inApp
            val outcome = note == null && e.outcome.isNotEmpty()
            if (app || outcome) FlowRow(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (app) Text(e.app, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (outcome) Outcome(e.outcome)
            }
            if (!note.isNullOrEmpty()) Text(note, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            if (more != null) TextButton(onClick = onMore, contentPadding = PaddingValues(0.dp)) { Text(more) }
        }
    }
}

/** "Tue 16 · 14:05": for the app list over several days, the rule test and the detail sheet. */
private fun dayAndClock(ms: Long): String =
    SimpleDateFormat("EEE d", Locale.getDefault()).format(ms) + " · " + clock(ms)

/** Chips for the days History still has: 7 days, Today, Yesterday, then one per earlier day. */
@Composable
private fun DayPicker(selected: Int, todayStart: Long, state: LazyListState, name: (Long) -> String, modifier: Modifier, onPick: (Int) -> Unit) {
    val week = stringResource(R.string.range_week)
    val days = remember(week, todayStart) { listOf(WEEK to week) + (0 until DAYS_KEPT).map { back -> back to name(dayStart(back)) } }
    LazyRow(modifier, state, contentPadding = PaddingValues(start = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(days, key = { it.first }) { (back, label) -> ChoiceChip(label, back == selected) { onPick(back) } }
    }
}

/** 24 small bars: how many notifications came in each hour, with the time below them. */
@Composable
private fun HourBars(entries: List<History.Entry>, highlightNow: Boolean) {
    val ctx = LocalContext.current
    val counts = remember(entries) {
        val c = IntArray(24)
        val cal = Calendar.getInstance()
        entries.forEach { cal.timeInMillis = it.time; c[cal.get(Calendar.HOUR_OF_DAY)]++ }
        c
    }
    val max = counts.max()
    val nowHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    // A screen reader gets the busiest hour instead of 24 bars.
    val spoken = if (max == 0) "" else stringResource(
        R.string.hours_desc, Sentence.hhmm(counts.indexOf(max) * 60), ctx.resources.getQuantityString(R.plurals.n_notifications, max, max),
    )
    Column(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
            for (h in 0 until 24) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(0.06f + 0.94f * counts[h] / max.coerceAtLeast(1))
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = if (highlightNow && h == nowHour) 1f else 0.55f)),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            for (h in 0 until 24 step 6) {
                Text("$h:00", Modifier.weight(1f), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hush.History
import dev.hush.R
import dev.hush.Store
import dev.hush.clock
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

/** Midnight at the start of the day [back] days ago (safe across daylight-saving changes). */
private fun dayStart(back: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, -back)
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(modifier: Modifier, onMakeRule: (pkg: String, from: History.Entry?) -> Unit) {
    val ctx = LocalContext.current
    var view by rememberSaveable { mutableStateOf("all") }
    var day by rememberSaveable { mutableIntStateOf(0) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    /** Only what a rule handled (muted, dismissed, batched, hidden…). */
    var onlyHandled by rememberSaveable { mutableStateOf(false) }
    var open by remember { mutableStateOf<History.Entry?>(null) }
    /** Tapped an app in Summary: the list shows only that app's notifications. */
    var onlyApp by rememberSaveable { mutableStateOf<String?>(null) }
    /** Searching looks through all 14 days instead of the chosen one. */
    var query by rememberSaveable { mutableStateOf("") }
    val searching = query.isNotBlank()
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()

    fun openApp(pkg: String) {
        onlyApp = pkg
        view = "all"
        scope.launch { list.scrollToItem(0) }
    }
    fun backToSummary() {
        onlyApp = null
        view = "summary"
        scope.launch { list.scrollToItem(0) }
    }
    BackHandler(enabled = searching) { query = "" }
    // Back from one app's notifications goes to the Summary it came from.
    BackHandler(enabled = onlyApp != null) { backToSummary() }

    val v = History.version.intValue
    // Looked up again when Hush comes back to the front, so an open page moves along after midnight.
    @Suppress("UNUSED_VARIABLE") val tick = resumeTick()
    val todayStart = dayStart(0)
    // null until the first load is done, so the empty card doesn't flash before the list.
    val result by produceState<Pair<String, List<History.Entry>>?>(null, v, day, todayStart, query.trim()) {
        val q = norm(query.trim())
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
    // While a search runs, the old list isn't its result.
    val loaded = result?.takeIf { it.first == norm(query.trim()) }?.second
    val entries = loaded.orEmpty()
    val all = Store.rules()
    val rules = remember(all) { all.associateBy { it.id } }
    val handled = entries.count { it.rules.isNotEmpty() }
    val base = if (onlyHandled) entries.filter { it.rules.isNotEmpty() } else entries
    val listed = onlyApp?.let { p -> base.filter { it.pkg == p } } ?: base
    val shown = if (newestFirst) listed else listed.reversed()
    // Summary: one entry per app, busiest first (worked out once per load, not on every redraw).
    val byApp = remember(base) { base.groupBy { it.pkg }.map { (pkg, l) -> Triple(pkg, l.first().app, l) }.sortedByDescending { it.third.size } }

    LazyColumn(
        modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, stringResource(R.string.clear_search)) }
                },
                label = { Text(stringResource(R.string.history_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (searching) item {
            Text(
                if (loaded == null) "–" else stringResource(R.string.history_found, listed.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        } else item {
            GradientCard(Gradients.header) {
                val ready = loaded != null
                val caption = when (day) {
                    0 -> R.string.stat_today
                    WEEK -> R.string.stat_week
                    else -> R.string.stat_day
                }
                Row {
                    BigStat(if (ready) entries.size.toString() else "–", stringResource(caption), Modifier.weight(1f))
                    BigStat(if (ready) handled.toString() else "–", stringResource(R.string.stat_handled), Modifier.weight(1f))
                    BigStat(if (ready) entries.map { it.pkg }.distinct().size.toString() else "–", stringResource(R.string.stat_apps), Modifier.weight(1f))
                }
                Gap(12.dp)
                HourBars(entries, highlightNow = day == 0)
                Text(stringResource(R.string.hours_caption), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.labelSmall)
            }
        }
        if (!searching) item {
            DayPicker(day, todayStart) { day = it }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val p = onlyApp
                if (p != null) {
                    // Inside one app: a way back to Summary, and the app as the active filter.
                    val app = entries.firstOrNull { it.pkg == p }?.app ?: p
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = false,
                            onClick = { backToSummary() },
                            label = { Text(stringResource(R.string.view_summary)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp)) },
                        )
                        InputChip(
                            selected = true,
                            onClick = { onlyApp = null },
                            label = { Text(stringResource(R.string.only_app, app), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            avatar = { AppIcon(p, 20.dp) },
                            trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.show_all_apps), Modifier.size(16.dp)) },
                        )
                    }
                    TextButton(onClick = { onMakeRule(p, null) }) { Text(stringResource(R.string.make_rule_for, app)) }
                } else {
                    Choices(listOf("all" to stringResource(R.string.view_all), "summary" to stringResource(R.string.view_summary)), view) { view = it }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = onlyHandled,
                        onClick = { onlyHandled = !onlyHandled },
                        label = { Text(stringResource(R.string.only_handled)) },
                        leadingIcon = if (onlyHandled) CheckIcon else null,
                    )
                    if (view == "all") {
                        FilterChip(selected = newestFirst, onClick = { newestFirst = true }, label = { Text(stringResource(R.string.sort_newest)) })
                        FilterChip(selected = !newestFirst, onClick = { newestFirst = false }, label = { Text(stringResource(R.string.sort_oldest)) })
                    }
                }
            }
        }
        if (loaded == null) {
            items(4, key = { "skeleton:$it" }) { SkeletonRow() }
        } else if (listed.isEmpty()) {
            item {
                PlainCard {
                    Text(stringResource(R.string.history_empty_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(
                            when {
                                Store.historyMode == "off" -> R.string.history_off
                                onlyHandled && entries.any { onlyApp == null || it.pkg == onlyApp } -> R.string.history_none_handled
                                searching -> R.string.history_none_found
                                day != 0 || entries.isNotEmpty() -> R.string.history_none_day
                                else -> R.string.history_empty_body
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (view == "summary") {
            val max = byApp.maxOfOrNull { it.third.size } ?: 1
            items(byApp, key = { it.first }) { (pkg, app, l) ->
                val ruled = l.count { it.rules.isNotEmpty() }
                PlainCard(Modifier.animateItem(), onClick = { openApp(pkg) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(pkg, 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(app, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(l.size.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Gap(6.dp)
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Box(Modifier.fillMaxWidth(l.size.toFloat() / max).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
                    }
                    Gap(4.dp)
                    Text(
                        stringResource(R.string.summary_caption, ruled, clock(l.first().time)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(shown, key = { it.id }) { e ->
                EntryRow(e, withDay = day == WEEK || searching, Modifier.animateItem(), onClick = { open = e })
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
            if (e.title.isNotBlank()) Text(e.title, style = MaterialTheme.typography.titleMedium)
            if (e.body.isNotBlank()) Text(e.body, style = MaterialTheme.typography.bodyMedium)
            val names = e.rules.mapNotNull { rules[it] }.map { Sentence.ruleName(ctx, it) }
            Text(
                if (names.isEmpty()) stringResource(R.string.detail_no_rule) else stringResource(R.string.detail_rules, names.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (e.outcome.isNotEmpty()) Text(Sentence.outcome(ctx, e.outcome), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            // Each rule that looks at this app: did it run, and if not, what stopped it?
            val mine = all.filter { it.apps.isEmpty() || e.pkg in it.apps }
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

/** One notification: app, time, title, text, and what Hush did with it (or a note instead). */
@Composable
fun EntryRow(e: History.Entry, withDay: Boolean, modifier: Modifier = Modifier, note: String? = null, onClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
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
                Text(e.app, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                Text(if (withDay) dayAndClock(e.time) else clock(e.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (e.title.isNotBlank()) Text(e.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (e.body.isNotBlank()) Text(e.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!note.isNullOrEmpty()) Text(note, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            else if (note == null && e.outcome.isNotEmpty()) {
                Gap(4.dp)
                Pill(Sentence.outcome(ctx, e.outcome), MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** The tick on a switched-on filter chip (typed, so it can be passed or left out). */
private val CheckIcon: @Composable () -> Unit = { Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }

/** "Tue 16 · 14:05": for the 7-day list and the detail sheet. */
private fun dayAndClock(ms: Long): String =
    SimpleDateFormat("EEE d", Locale.getDefault()).format(ms) + " · " + clock(ms)

/** Chips for the days History still has: 7 days, Today, Yesterday, then one per earlier day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPicker(selected: Int, todayStart: Long, onPick: (Int) -> Unit) {
    val fmt = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
    val today = stringResource(R.string.range_today)
    val yesterday = stringResource(R.string.range_yesterday)
    val week = stringResource(R.string.range_week)
    val days = remember(today, yesterday, week, todayStart) {
        listOf(WEEK to week) + (0 until DAYS_KEPT).map { back ->
            back to when (back) {
                0 -> today
                1 -> yesterday
                else -> fmt.format(dayStart(back))
            }
        }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(days, key = { it.first }) { (back, label) ->
            FilterChip(selected = back == selected, onClick = { onPick(back) }, label = { Text(label) })
        }
    }
}

/** 24 small bars: how many notifications came in each hour. */
@Composable
private fun HourBars(entries: List<History.Entry>, highlightNow: Boolean) {
    val counts = remember(entries) {
        val c = IntArray(24)
        val cal = Calendar.getInstance()
        entries.forEach { cal.timeInMillis = it.time; c[cal.get(Calendar.HOUR_OF_DAY)]++ }
        c
    }
    val max = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
    val nowHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        for (h in 0 until 24) {
            val f = counts[h].toFloat() / max
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight(0.06f + 0.94f * f)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = if (highlightNow && h == nowHour) 1f else 0.55f)),
            )
        }
    }
}

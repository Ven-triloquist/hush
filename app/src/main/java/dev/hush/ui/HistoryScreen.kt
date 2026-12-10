package dev.hush.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import dev.hush.Engine
import dev.hush.History
import dev.hush.R
import dev.hush.Store
import dev.hush.clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

@Composable
fun HistoryScreen(modifier: Modifier, onMakeRule: (pkg: String, from: History.Entry?) -> Unit) {
    val ctx = LocalContext.current
    var view by rememberSaveable { mutableStateOf("all") }
    var days by rememberSaveable { mutableStateOf(1) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var open by remember { mutableStateOf<History.Entry?>(null) }
    /** Tapped an app in Summary: the list shows only that app's notifications. */
    var onlyApp by rememberSaveable { mutableStateOf<String?>(null) }
    val v = History.version.intValue
    // null until the first load is done, so the empty card doesn't flash before the list.
    val loaded by produceState<List<History.Entry>?>(null, v, days) {
        val from = Engine.startOfDay(System.currentTimeMillis()) - (days - 1) * 24 * 3_600_000L
        value = withContext(Dispatchers.IO) { History.since(ctx, from) }
    }
    val entries = loaded.orEmpty()
    val all = Store.rules()
    val rules = remember(all) { all.associateBy { it.id } }
    val listed = onlyApp?.let { p -> entries.filter { it.pkg == p } } ?: entries
    val shown = if (newestFirst) listed else listed.reversed()
    val handled = entries.count { it.rules.isNotEmpty() }
    // Summary: one entry per app, busiest first (worked out once per load, not on every redraw).
    val byApp = remember(entries) { entries.groupBy { it.pkg }.map { (pkg, list) -> Triple(pkg, list.first().app, list) }.sortedByDescending { it.third.size } }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            GradientCard(Gradients.header) {
                val ready = loaded != null
                Row {
                    BigStat(if (ready) entries.size.toString() else "–", stringResource(if (days == 1) R.string.stat_today else R.string.stat_week), Modifier.weight(1f))
                    BigStat(if (ready) handled.toString() else "–", stringResource(R.string.stat_handled), Modifier.weight(1f))
                    BigStat(if (ready) entries.map { it.pkg }.distinct().size.toString() else "–", stringResource(R.string.stat_apps), Modifier.weight(1f))
                }
                Gap(12.dp)
                HourBars(entries, days)
                Text(stringResource(R.string.hours_caption), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.labelSmall)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Choices(listOf("all" to stringResource(R.string.view_all), "summary" to stringResource(R.string.view_summary)), view) {
                    view = it
                    if (it == "summary") onlyApp = null
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choices(listOf(1 to stringResource(R.string.range_today), 7 to stringResource(R.string.range_week)), days) { days = it }
                }
                if (view == "all") {
                    Choices(listOf(true to stringResource(R.string.sort_newest), false to stringResource(R.string.sort_oldest)), newestFirst) { newestFirst = it }
                    val p = onlyApp
                    if (p != null) {
                        val app = entries.firstOrNull { it.pkg == p }?.app ?: p
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InputChip(
                                selected = true,
                                onClick = { onlyApp = null },
                                label = { Text(stringResource(R.string.only_app, app)) },
                                avatar = { AppIcon(p, 20.dp) },
                                trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.show_all_apps), Modifier.size(16.dp)) },
                            )
                            TextButton(onClick = { onMakeRule(p, null) }) { Text(stringResource(R.string.make_rule_for, app)) }
                        }
                    }
                }
            }
        }
        if (loaded == null) {
            items(4, key = { "skeleton:$it" }) { SkeletonRow() }
        } else if (entries.isEmpty()) {
            item {
                PlainCard {
                    Text(stringResource(R.string.history_empty_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(if (Store.historyMode == "off") R.string.history_off else R.string.history_empty_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (view == "summary") {
            val max = byApp.maxOfOrNull { it.third.size } ?: 1
            items(byApp, key = { it.first }) { (pkg, app, list) ->
                val ruled = list.count { it.rules.isNotEmpty() }
                PlainCard(Modifier.animateItem(), onClick = { onlyApp = pkg; view = "all" }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(pkg, 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(app, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(list.size.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Gap(6.dp)
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Box(Modifier.fillMaxWidth(list.size.toFloat() / max).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
                    }
                    Gap(4.dp)
                    Text(
                        stringResource(R.string.summary_caption, ruled, clock(list.first().time)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(shown, key = { it.id }) { e ->
                Row(
                    Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { open = e }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(e.pkg, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(e.app, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                            Text(clock(e.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (e.title.isNotBlank()) Text(e.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (e.body.isNotBlank()) Text(e.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (e.outcome.isNotEmpty()) {
                            Gap(4.dp)
                            Pill(Sentence.outcome(ctx, e.outcome), MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), MaterialTheme.colorScheme.primary)
                        }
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
                    Text(clock(e.time), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/** 24 small bars: how many notifications came in each hour. */
@Composable
private fun HourBars(entries: List<History.Entry>, days: Int) {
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
                    .background(Color.White.copy(alpha = if (days == 1 && h == nowHour) 1f else 0.55f)),
            )
        }
    }
}

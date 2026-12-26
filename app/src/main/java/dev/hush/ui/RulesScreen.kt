package dev.hush.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hush.Action
import dev.hush.ActionType
import dev.hush.Batches
import dev.hush.Engine
import dev.hush.Filter
import dev.hush.History
import dev.hush.HushListener
import dev.hush.PROMO_WORDS
import dev.hush.R
import dev.hush.Rule
import dev.hush.Suggest
import dev.hush.Store
import dev.hush.Updater
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import dev.hush.clock
import dev.hush.hasAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.saveable.rememberSaveable
import dev.hush.norm
import dev.hush.appliesNow

/** Today's history, reloaded whenever something new is saved; null until the first load is done. */
@Composable
fun rememberToday(): List<History.Entry>? {
    val ctx = LocalContext.current
    val v = History.version.intValue
    val from = Engine.startOfDay(System.currentTimeMillis())
    val list by produceState<List<History.Entry>?>(null, v, from) {
        value = withContext(Dispatchers.IO) { History.since(ctx, from) }
    }
    return list
}

@Composable
fun RulesScreen(
    modifier: Modifier,
    onEdit: (String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    onSuggested: (pkg: String, action: Action) -> Unit,
) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val tick = resumeTick()
    val rules = Store.rules()
    var query by rememberSaveable { mutableStateOf("") }
    // Search the name and the whole sentence (apps, words, conditions, action), without accents or case.
    val found = remember(rules, query) {
        val q = norm(query.trim())
        if (q.isEmpty()) rules
        else rules.filter { r -> norm(r.name + " " + Sentence.annotated(ctx, r, Color.Unspecified).text).contains(q) }
    }
    val today = rememberToday()
    val sv = Suggest.version.intValue
    val suggestions by produceState<List<Suggest.Item>?>(null, tick, sv, rules) {
        value = withContext(Dispatchers.IO) { Suggest.find(ctx) }
    }
    // Rules that may be worth deleting: unused for two weeks, or for an app that's gone.
    val cleanup by produceState<List<Suggest.Cleanup>?>(null, tick, sv, rules) {
        value = withContext(Dispatchers.IO) { Suggest.findCleanup(ctx) }
    }
    @Suppress("UNUSED_VARIABLE") val bv = Batches.version.intValue
    val waiting = remember(bv, tick) { Batches.pending(ctx).size }
    val access = hasAccess(ctx)
    val connected = HushListener.connected.value
    val soundOn = HushListener.soundControlActive.value
    val handled = today?.count { it.rules.isNotEmpty() }
    val perRule = remember(today) {
        val m = HashMap<String, Int>()
        today?.forEach { e -> e.rules.forEach { m[it] = (m[it] ?: 0) + 1 } }
        m
    }
    val view = LocalView.current

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                GradientCard(Gradients.header) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Pill(
                            stringResource(if (!access) R.string.status_no_access else if (connected) R.string.status_on else R.string.status_waiting),
                            Color.White.copy(alpha = 0.2f),
                        )
                    }
                    Text(stringResource(R.string.header_sub), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
                    Gap(16.dp)
                    Row {
                        // "–" until today's history has loaded, instead of a 0 that then jumps.
                        BigStat(today?.size?.toString() ?: "–", stringResource(R.string.stat_today), Modifier.weight(1f))
                        BigStat(handled?.toString() ?: "–", stringResource(R.string.stat_handled), Modifier.weight(1f))
                        BigStat(waiting.toString(), stringResource(R.string.stat_waiting), Modifier.weight(1f))
                    }
                    if (soundOn) {
                        Gap(12.dp)
                        Pill(stringResource(R.string.sound_control_pill), Color.White.copy(alpha = 0.2f))
                    }
                }
            }

            (Updater.state.value as? Updater.State.Available)?.let { up ->
                item(key = "update") { UpdateBanner(up.release.version, onSettings) }
            }

            if (!access) item { AccessCard() }

            items(suggestions.orEmpty(), key = { "suggest:" + it.pkg }) { s ->
                SuggestionCard(
                    s,
                    Modifier.animateItem(),
                    onAdd = { Store.save(Rule(apps = listOf(s.pkg), action = Suggest.action())); view.confirmBuzz() },
                    onEditFirst = { onSuggested(s.pkg, Suggest.action()) },
                )
            }

            items(cleanup.orEmpty(), key = { "cleanup:" + it.rule.id }) { c ->
                CleanupCard(c, Modifier.animateItem())
            }

            if (rules.isEmpty()) {
                item { EmptyRules(onNew) }
            } else {
                if (rules.size > 1) item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, stringResource(R.string.clear_search)) }
                        },
                        label = { Text(stringResource(R.string.rules_search)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (found.isEmpty()) item {
                    Text(
                        stringResource(R.string.rules_search_none, query.trim()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                if (query.isBlank()) item {
                    Text(
                        stringResource(R.string.rules_order_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                items(found, key = { it.id }) { r ->
                    RuleCard(r, perRule[r.id] ?: 0, Modifier.animateItem(), first = r.id == rules.first().id, last = r.id == rules.last().id, onEdit = { onEdit(r.id) }, onSettings = onSettings)
                }
            }
        }
    }
}

/** A new version is on GitHub: tap to go to Settings → Updates. */
@Composable
private fun UpdateBanner(version: String, onSettings: () -> Unit) {
    PlainCard(onClick = onSettings) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(Gradients.solid(dev.hush.Category.CHANGE), 10.dp)
            Text(
                stringResource(R.string.update_banner, version),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 10.dp).weight(1f),
            )
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Notification access is off: explain how to switch it on, including Android's "restricted setting". */
@Composable
fun AccessCard() {
    val ctx = LocalContext.current
    GradientCard(Gradients.warn) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, null, tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.access_title), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Gap(6.dp)
        Text(stringResource(R.string.access_body), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        Gap(6.dp)
        Text(stringResource(R.string.access_restricted), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
        Gap(12.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val cn = ComponentName(ctx, HushListener::class.java).flattenToString()
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, cn))
                    }.onFailure { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brand.WarnInk),
            ) { Text(stringResource(R.string.access_open)) }
            OutlinedButton(
                onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
            ) { Text(stringResource(R.string.access_app_info)) }
        }
    }
}

/** Holds offers until 18:00. Held, not dismissed: a word list guesses, so it's sometimes wrong. */
fun promotionsRule(ctx: Context) = Rule(
    name = ctx.getString(R.string.idea_promo),
    filter = Filter(words = PROMO_WORDS),
    action = Action(ActionType.BATCH, times = listOf(18 * 60)),
)

/** No rules yet: a short explanation and some rules to add with one tap. */
@Composable
private fun EmptyRules(onNew: () -> Unit) {
    val ctx = LocalContext.current
    val ideas = listOf(
        Rule(name = ctx.getString(R.string.idea_codes), action = Action(ActionType.COPY_CODE)),
        Rule(name = ctx.getString(R.string.idea_cooldown), action = Action(ActionType.COOLDOWN, minutes = 3)),
        Rule(
            name = ctx.getString(R.string.idea_night),
            conditions = listOf(dev.hush.Condition(dev.hush.CondType.TIME, from = 23 * 60, to = 7 * 60)),
            filter = Filter(words = listOf(ctx.getString(R.string.idea_night_word)), not = true),
            action = Action(ActionType.MUTE),
        ),
        Rule(
            name = ctx.getString(R.string.idea_old),
            conditions = listOf(dev.hush.Condition(dev.hush.CondType.AGE, age = 1440)),
            action = Action(ActionType.DISMISS),
        ),
        promotionsRule(ctx),
    )
    PlainCard {
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Gap(4.dp)
        Text(stringResource(R.string.empty_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(12.dp)
        Text(stringResource(R.string.empty_ideas), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        ideas.forEach { r ->
            Gap(8.dp)
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Dot(Gradients.solid(r.action.type.category))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(Sentence.annotated(ctx, r, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { Store.save(r) }) { Text(stringResource(R.string.add)) }
            }
        }
        Gap(12.dp)
        Button(onClick = onNew) { Text(stringResource(R.string.empty_own)) }
    }
}

@Composable
private fun RuleCard(r: Rule, matchedToday: Int, modifier: Modifier, first: Boolean, last: Boolean, onEdit: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val notifier = LocalNotifier.current
    val now = System.currentTimeMillis()
    val paused = r.enabled && r.pausedUntil > now
    val cat = r.action.type.category
    val needsSound = r.needsSoundControl() && Store.soundControl == "off"

    // The whole card opens the editor; the switch and the menu keep their own taps.
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onEdit),
    ) {
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(Gradients.solid(cat), 10.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    Sentence.ruleName(ctx, r),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Switch(checked = r.enabled, onCheckedChange = { on -> Store.update(r.id) { it.copy(enabled = on, pausedUntil = 0) } })
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (paused) DropdownMenuItem(text = { Text(stringResource(R.string.menu_resume)) }, onClick = { menu = false; Store.update(r.id) { it.copy(pausedUntil = 0) } })
                        DropdownMenuItem(text = { Text(stringResource(R.string.menu_disable_for)) }, onClick = { menu = false; dialog = "pause" })
                        if (!first) DropdownMenuItem(text = { Text(stringResource(R.string.menu_up)) }, onClick = { menu = false; Store.move(r.id, -1) })
                        if (!last) DropdownMenuItem(text = { Text(stringResource(R.string.menu_down)) }, onClick = { menu = false; Store.move(r.id, 1) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.menu_rename)) }, onClick = { menu = false; dialog = "rename" })
                        if (r.enabled && !r.isAged() && r.action.type.appliesNow()) DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_run_now)) },
                            onClick = { menu = false; offerRunNow(ctx, notifier, r, quietIfNone = false) },
                        )
                        DropdownMenuItem(text = { Text(stringResource(R.string.menu_duplicate)) }, onClick = {
                            menu = false
                            Store.duplicate(r.id, ctx.getString(R.string.copy_of, Sentence.ruleName(ctx, r)))
                        })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(stringResource(R.string.menu_delete), color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; dialog = "delete" })
                    }
                }
            }
            Column(Modifier.padding(end = 12.dp)) {
                Gap(4.dp)
                Text(Sentence.annotated(ctx, r, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.bodyMedium)
                Gap(8.dp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        !r.enabled -> Pill(stringResource(R.string.rule_off), MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant)
                        paused -> Pill(stringResource(R.string.rule_paused_until, clock(r.pausedUntil)), Gradients.solid(dev.hush.Category.ATTENTION))
                        else -> Pill(
                            if (matchedToday == 0) stringResource(R.string.rule_none_today) else stringResource(R.string.rule_matched_today, matchedToday),
                            if (matchedToday == 0) MaterialTheme.colorScheme.surfaceContainerHigh else Gradients.solid(cat),
                            if (matchedToday == 0) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                        )
                    }
                    if (needsSound) TextButton(onClick = onSettings) { Text(stringResource(R.string.rule_needs_sound), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    when (dialog) {
        "pause" -> PauseDialog(onDismiss = { dialog = null }) { until -> Store.update(r.id) { it.copy(enabled = true, pausedUntil = until) }; dialog = null }
        "rename" -> RenameDialog(r.name.ifBlank { Sentence.ruleName(ctx, r) }, onDismiss = { dialog = null }) { name -> Store.update(r.id) { it.copy(name = name) }; dialog = null }
        "delete" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_body, Sentence.ruleName(ctx, r))) },
            confirmButton = { TextButton(onClick = { Store.delete(r.id); dialog = null }) { Text(stringResource(R.string.menu_delete)) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PauseDialog(onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val now = System.currentTimeMillis()
    val tomorrow7 = Engine.startOfDay(now) + 24 * 3_600_000L + 7 * 3_600_000L
    val options = listOf(
        stringResource(R.string.pause_30m) to now + 30 * 60_000L,
        stringResource(R.string.pause_1h) to now + 3_600_000L,
        stringResource(R.string.pause_2h) to now + 2 * 3_600_000L,
        stringResource(R.string.pause_4h) to now + 4 * 3_600_000L,
        stringResource(R.string.pause_8h) to now + 8 * 3_600_000L,
        stringResource(R.string.pause_tomorrow) to tomorrow7,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.menu_disable_for)) },
        text = {
            Column {
                options.forEach { (label, until) ->
                    TextButton(onClick = { onPick(until) }, modifier = Modifier.fillMaxWidth()) {
                        Text(label, Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun RenameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.menu_rename)) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.rule_name)) }) },
        confirmButton = { TextButton(onClick = { onSave(name.trim()) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * If notifications showing now match the rule, offers to run it on them (a button on the message
 * at the bottom). Only for actions that still make sense afterwards. quietIfNone: say nothing when
 * none match (after saving); from the rule's menu, say so.
 */
fun offerRunNow(ctx: Context, notifier: Notifier?, r: Rule, quietIfNone: Boolean) {
    if (notifier == null || r.isAged() || !r.action.type.appliesNow()) return
    val listener = HushListener.instance
    val n = listener?.matchingNow(r)?.size ?: 0
    if (n == 0) {
        if (!quietIfNone) notifier.show(ctx.getString(if (listener == null) R.string.now_not_connected else R.string.now_none))
        return
    }
    notifier.show(
        if (n == 1) ctx.getString(R.string.now_match_one) else ctx.getString(R.string.now_match_many, n),
        ctx.getString(R.string.now_apply),
    ) {
        val done = HushListener.instance?.applyNow(r) ?: 0
        notifier.show(if (done == 1) ctx.getString(R.string.now_done_one) else ctx.getString(R.string.now_done_many, done))
    }
}

/** A rule that may be worth deleting: unused for two weeks, or its app is gone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CleanupCard(c: Suggest.Cleanup, modifier: Modifier) {
    val ctx = LocalContext.current
    val notifier = LocalNotifier.current
    val r = c.rule
    PlainCard(modifier) {
        Text(stringResource(R.string.clean_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Gap(6.dp)
        Text(Sentence.ruleName(ctx, r), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            if (c.gone) stringResource(R.string.clean_gone) else stringResource(R.string.clean_unused, c.days),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Gap(10.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                Store.delete(r.id)
                Suggest.forget(ctx, r.id)
                notifier?.show(ctx.getString(R.string.clean_deleted), ctx.getString(R.string.undo)) {
                    Store.save(r)
                    Suggest.restart(ctx, r.id)
                }
            }) { Text(stringResource(R.string.menu_delete)) }
            if (!c.gone) OutlinedButton(onClick = { Store.update(r.id) { it.copy(enabled = false) } }) {
                Text(stringResource(R.string.clean_off))
            }
            TextButton(onClick = { if (c.gone) Suggest.keepGone(ctx, r.id) else Suggest.restart(ctx, r.id) }) {
                Text(stringResource(R.string.clean_keep))
            }
        }
    }
}

/** "This app sends a lot and you hardly open it": a rule to add with one tap, or to edit first. */
@Composable
private fun SuggestionCard(s: Suggest.Item, modifier: Modifier, onAdd: () -> Unit, onEditFirst: () -> Unit) {
    val ctx = LocalContext.current
    val a = Suggest.action()
    PlainCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(s.pkg, 32.dp)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.sugg_title), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Gap(6.dp)
        Text(
            stringResource(R.string.sugg_body, s.app, s.posted, s.days, s.opened, s.swiped),
            style = MaterialTheme.typography.bodyMedium,
        )
        Gap(10.dp)
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sugg_add, Sentence.hhmm(a.times[0]), Sentence.hhmm(a.times[1])))
        }
        OutlinedButton(onClick = onEditFirst, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sugg_edit))
        }
        Row {
            TextButton(onClick = { Suggest.notNow(ctx, s.pkg) }) { Text(stringResource(R.string.sugg_not_now)) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { Suggest.never(ctx, s.pkg) }) { Text(stringResource(R.string.sugg_never)) }
        }
    }
}

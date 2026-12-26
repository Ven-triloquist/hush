package dev.hush.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
import dev.hush.Own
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
import androidx.compose.runtime.saveable.rememberSaveable
import dev.hush.norm
import dev.hush.appliesNow
import dev.hush.makesCopy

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

/** The rule list. onUpdates and onSound open Settings at the right place. */
@Composable
fun RulesScreen(
    modifier: Modifier,
    onEdit: (String) -> Unit,
    onNew: () -> Unit,
    onUpdates: () -> Unit,
    onSound: () -> Unit,
    onSuggested: (pkg: String, action: Action) -> Unit,
) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val tick = resumeTick()
    val rules = Store.rules()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Search the name and the whole sentence (apps, words, conditions, action), without accents or case.
    val found = remember(rules, query) {
        val q = norm(query.trim())
        if (q.isEmpty()) rules
        else rules.filter { r -> norm(r.name + " " + Sentence.annotated(ctx, r, Color.Unspecified).text).contains(q) }
    }
    fun closeSearch() { query = ""; searchOpen = false }
    BackHandler(enabled = searchOpen) { closeSearch() }
    val today = rememberToday()
    val sv = Suggest.version.intValue
    val suggestions by produceState<List<Suggest.Item>>(emptyList(), tick, sv, rules) {
        value = withContext(Dispatchers.IO) { Suggest.find(ctx) }
    }
    // Rules that may be worth deleting: unused for two weeks, or for an app that's gone.
    val cleanup by produceState<List<Suggest.Cleanup>>(emptyList(), tick, sv, rules) {
        value = withContext(Dispatchers.IO) { Suggest.findCleanup(ctx) }
    }
    @Suppress("UNUSED_VARIABLE") val bv = Batches.version.intValue
    val waiting = remember(bv, tick) { Batches.pending(ctx).size }
    val access = hasAccess(ctx)
    val connected = HushListener.connected.value
    val soundOn = HushListener.soundControlActive.value
    val counting = Store.historyMode != "off"
    val tally = remember(today) { today?.let { History.tally(it) } }
    val perRule = remember(today) { today.orEmpty().flatMap { it.rules }.groupingBy { it }.eachCount() }
    val copyRules = rules.filter { it.enabled && it.action.type.makesCopy() }
    val view = LocalView.current
    /** "suggestions" or "ideas". */
    var sheet by remember { mutableStateOf<String?>(null) }
    // Worked out here, not inside the list: the list only redraws when something it uses has changed.
    val copiesBlocked = copyRules.isNotEmpty() && !Own.mayShow(ctx, Own.CH_COPIES)
    val waitingAdvice = suggestions.size + cleanup.size
    // The last one was answered: the sheet closes, and doesn't open by itself when there's a new one.
    LaunchedEffect(waitingAdvice) { if (waitingAdvice == 0 && sheet == "suggestions") sheet = null }

    Column(modifier.fillMaxSize().imePadding()) {
        if (searchOpen) SearchField(query, stringResource(R.string.rules_search), onQuery = { query = it }, onClose = ::closeSearch)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // While searching only the rules that fit are on the page.
            if (!searchOpen) {
                item(key = "hero") {
                    GradientCard(Gradients.header) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Pill(
                                stringResource(if (!access) R.string.status_no_access else if (connected) R.string.status_on else R.string.status_waiting),
                                Color.White.copy(alpha = 0.2f),
                            )
                        }
                        Gap(4.dp)
                        if (counting) {
                            // "–" until today's history has loaded, instead of a 0 that then jumps.
                            val total = tally?.counted?.size
                            val handled = tally?.handled?.toString() ?: "–"
                            // Only handled ones are saved: how many came in isn't known.
                            if (Store.historyMode == "matched") HeroNumbers(handled to stringResource(R.string.cap_handled_today))
                            else HeroNumbers(
                                (total?.toString() ?: "–") to ctx.resources.getQuantityString(R.plurals.cap_today, total ?: 0),
                                handled to stringResource(R.string.cap_handled),
                            )
                        } else Text(stringResource(R.string.counts_off), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        val now = listOfNotNull(
                            if (waiting > 0) stringResource(R.string.held_now, waiting) else null,
                            if (soundOn) stringResource(R.string.sound_now_short) else null,
                        )
                        if (now.isNotEmpty()) Text(now.joinToString(" · "), Modifier.padding(top = 2.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }

                Updater.waiting()?.let { up -> item(key = "update") { UpdateBanner(up.version, onUpdates) } }

                if (!access) item(key = "access") { AccessCard() }

                if (copiesBlocked) item(key = "noshow") {
                    WarnCard(
                        stringResource(R.string.noshow_title),
                        stringResource(R.string.noshow_body) +
                            if (copyRules.any { it.action.type == ActionType.SECRET }) " " + stringResource(R.string.noshow_secret) else "",
                    ) { WarnButton(stringResource(R.string.allow)) { openOwnNotifications(ctx) } }
                }

                if (waitingAdvice > 0) item(key = "suggestions") {
                    val res = ctx.resources
                    val n = waitingAdvice
                    LinkCard(
                        res.getQuantityString(R.plurals.n_suggestions, n, n),
                        listOfNotNull(
                            if (suggestions.isEmpty()) null else res.getQuantityString(R.plurals.n_busy, suggestions.size, suggestions.size),
                            if (cleanup.isEmpty()) null else res.getQuantityString(R.plurals.n_cleanup, cleanup.size, cleanup.size),
                        ).joinToString(", "),
                    ) { sheet = "suggestions" }
                }
            }

            if (rules.isEmpty()) {
                item(key = "empty") { EmptyRules(onNew) }
            } else {
                if (!searchOpen) item(key = "count") {
                    Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                ctx.resources.getQuantityString(R.plurals.n_rules, rules.size, rules.size),
                                Modifier.semantics { heading() },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (rules.size > 1) Text(stringResource(R.string.rules_order_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            // Rules skip some notifications because of a setting: say so where you'd wonder about it.
                            if (Store.minImportance > 0) Text(
                                stringResource(R.string.rules_look_at, stringResource(if (Store.minImportance == 3) R.string.imp_default else R.string.imp_high)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (rules.size > 1) IconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, stringResource(R.string.rules_search)) }
                    }
                }
                if (found.isEmpty()) item(key = "none") {
                    Text(
                        stringResource(R.string.rules_search_none, query.trim()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                items(found, key = { it.id }) { r ->
                    RuleCard(
                        r,
                        usedToday = if (counting) perRule[r.id] ?: 0 else null,
                        Modifier.animateItem(),
                        // Moving works on the whole list, so not while only a part of it is showing.
                        up = !searchOpen && r.id != rules.first().id,
                        down = !searchOpen && r.id != rules.last().id,
                        onEdit = { onEdit(r.id) },
                        onSound = onSound,
                    )
                }
                if (!searchOpen) item(key = "ideas") { LinkCard(stringResource(R.string.ideas_more), null) { sheet = "ideas" } }
            }
        }
    }

    when (sheet) {
        "ideas" -> Sheet(onDismiss = { sheet = null }) {
            Text(stringResource(R.string.ideas_more), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Ideas()
        }
        "suggestions" -> Sheet(onDismiss = { sheet = null }) {
            suggestions.forEach { s ->
                key(s.pkg) {
                    SuggestionCard(
                        s,
                        onAdd = { Store.save(Rule(apps = listOf(s.pkg), action = Suggest.action())); view.confirmBuzz() },
                        onEditFirst = { sheet = null; onSuggested(s.pkg, Suggest.action()) },
                    )
                }
            }
            // Deleting shows a message with Undo at the bottom of the page, which the sheet would cover.
            cleanup.forEach { c -> key(c.rule.id) { CleanupCard(c, onDeleted = { sheet = null }) } }
        }
    }
}

/** A row that leads somewhere. */
@Composable
private fun LinkCard(title: String, body: String?, onClick: () -> Unit) {
    PlainCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A new version is on GitHub: tap to go to the update in Settings. */
@Composable
private fun UpdateBanner(version: String, onClick: () -> Unit) {
    PlainCard(onClick = onClick) {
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

/** Something stops Hush from working: what, and a button to fix it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WarnCard(title: String, body: String, small: String? = null, buttons: @Composable () -> Unit) {
    GradientCard(Gradients.warn) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, null, tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Gap(6.dp)
        Text(body, color = Color.White, style = MaterialTheme.typography.bodyMedium)
        if (small != null) Text(small, Modifier.padding(top = 6.dp), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
        Gap(12.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
    }
}

@Composable
private fun WarnButton(text: String, onClick: () -> Unit) {
    Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brand.WarnInk)) { Text(text) }
}

/** Android's page with the notification access switch. */
fun openAccess(ctx: Context) {
    val cn = ComponentName(ctx, HushListener::class.java).flattenToString()
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, cn))
    }.onFailure { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
}

/**
 * Notification access is off: how to switch it on, including Android's "restricted setting".
 * short: only this text and the button (History, where the full explanation would push the list away).
 */
@Composable
fun AccessCard(short: String? = null) {
    val ctx = LocalContext.current
    WarnCard(
        stringResource(R.string.access_title),
        short ?: stringResource(R.string.access_body),
        if (short == null) stringResource(R.string.access_restricted) else null,
    ) {
        WarnButton(stringResource(R.string.access_open)) { openAccess(ctx) }
        if (short == null) OutlinedButton(
            onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))) },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        ) { Text(stringResource(R.string.access_app_info)) }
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
    PlainCard {
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Gap(4.dp)
        Text(stringResource(R.string.empty_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(12.dp)
        Text(stringResource(R.string.empty_ideas), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Gap(8.dp)
        Ideas()
        Gap(12.dp)
        Button(onClick = onNew) { Text(stringResource(R.string.empty_own)) }
    }
}

/** Ready-made rules to add with one tap. */
@Composable
private fun Ideas() {
    val ctx = LocalContext.current
    val ideas = remember {
        listOf(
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
    }
    val names = Store.rules().map { it.name }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ideas.forEach { r ->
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
                val there = r.name in names
                TextButton(onClick = { Store.save(r) }, enabled = !there) { Text(stringResource(if (there) R.string.added else R.string.add)) }
            }
        }
    }
}

/**
 * What the rule does, then when. The full sentence is in the editor. usedToday: null when nothing is counted.
 * up/down: can it move that way?
 */
@Composable
private fun RuleCard(r: Rule, usedToday: Int?, modifier: Modifier, up: Boolean, down: Boolean, onEdit: () -> Unit, onSound: () -> Unit) {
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
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val name = Sentence.ruleName(ctx, r)
                Switch(
                    checked = r.enabled,
                    onCheckedChange = { on -> Store.update(r.id) { it.copy(enabled = on, pausedUntil = 0) } },
                    modifier = Modifier.semantics { contentDescription = name },
                )
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (paused) DropdownMenuItem(text = { Text(stringResource(R.string.menu_resume)) }, onClick = { menu = false; Store.update(r.id) { it.copy(pausedUntil = 0) } })
                        // Pausing a rule that's off would switch it on afterwards.
                        if (r.enabled) DropdownMenuItem(text = { Text(stringResource(R.string.menu_disable_for)) }, onClick = { menu = false; dialog = "pause" })
                        val all = Store.rules().size
                        if (up) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_top)) }, onClick = { menu = false; Store.move(r.id, -all) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_up)) }, onClick = { menu = false; Store.move(r.id, -1) })
                        }
                        if (down) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_down)) }, onClick = { menu = false; Store.move(r.id, 1) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_bottom)) }, onClick = { menu = false; Store.move(r.id, all) })
                        }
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
                Text(Sentence.what(ctx, r), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                val whenLine = Sentence.whenLine(ctx, r)
                if (whenLine.isNotEmpty()) Text(whenLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                when {
                    !r.enabled -> Text(stringResource(R.string.rule_off), style = MaterialTheme.typography.labelMedium, color = quiet)
                    paused -> Pill(stringResource(R.string.rule_paused_until, clock(r.pausedUntil)), Gradients.solid(dev.hush.Category.ATTENTION), modifier = Modifier.padding(top = 6.dp))
                    needsSound -> TextButton(onClick = onSound, contentPadding = PaddingValues(0.dp)) {
                        Icon(Icons.Default.Warning, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                        Text(stringResource(R.string.rule_needs_sound), Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.error)
                    }
                    // "Remove from history" rules leave no trace, so there's nothing to count.
                    usedToday == null || r.action.type == ActionType.REMOVE_HISTORY -> {}
                    usedToday == 0 -> Text(stringResource(R.string.rule_none_today), style = MaterialTheme.typography.labelMedium, color = quiet)
                    else -> Text(stringResource(R.string.rule_matched_today, usedToday), style = MaterialTheme.typography.labelMedium)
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
    if (notifier == null) return
    // It would leave every notification alone: say why, also right after saving.
    if (r.enabled && r.action.type.makesCopy() && !Own.mayShow(ctx, Own.CH_COPIES)) {
        notifier.show(ctx.getString(R.string.now_blocked), ctx.getString(R.string.allow)) { openOwnNotifications(ctx) }
        return
    }
    if (r.isAged() || !r.action.type.appliesNow()) return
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
private fun CleanupCard(c: Suggest.Cleanup, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val notifier = LocalNotifier.current
    val r = c.rule
    PlainCard {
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
                // Its place in the list is its priority, so Undo puts it back right there.
                val at = Store.rules().indexOfFirst { it.id == r.id }
                Store.delete(r.id)
                Suggest.forget(ctx, r.id)
                onDeleted()
                notifier?.show(ctx.getString(R.string.clean_deleted), ctx.getString(R.string.undo)) {
                    Store.save(r, at)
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
private fun SuggestionCard(s: Suggest.Item, onAdd: () -> Unit, onEditFirst: () -> Unit) {
    val ctx = LocalContext.current
    val a = Suggest.action()
    PlainCard {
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

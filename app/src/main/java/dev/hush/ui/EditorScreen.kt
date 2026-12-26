package dev.hush.ui

import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.platform.LocalView
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.hush.Action
import dev.hush.ActionType
import dev.hush.Alerter
import dev.hush.Apps
import dev.hush.Category
import dev.hush.CondType
import dev.hush.Condition
import dev.hush.Filter
import dev.hush.FilterKind
import dev.hush.History
import dev.hush.PROMO_WORDS
import dev.hush.R
import dev.hush.Rule
import dev.hush.Store
import dev.hush.Suggest
import dev.hush.norm
import dev.hush.objects
import dev.hush.worksWhenAged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Unsaved choices survive a rotation or a switch to dark mode, stored the same way as rules.
// "" stands for no filter: when a saver returns null, Compose starts over with the first value.
private val FilterSaver = Saver<Filter?, String>({ it?.toJson()?.toString() ?: "" }, { if (it.isEmpty()) null else Filter.from(JSONObject(it)) })
private val EditedFilterSaver = Saver<Filter, String>({ it.toJson().toString() }, { Filter.from(JSONObject(it)) })
private val ActionSaver = Saver<Action?, String>({ it?.toJson()?.toString() }, { Action.from(JSONObject(it)) })
private val ConditionSaver = Saver<Condition?, String>({ it?.toJson()?.toString() }, { Condition.from(JSONObject(it)) })
private val ConditionsSaver = Saver<List<Condition>, String>(
    { l -> JSONArray(l.map { it.toJson() }).toString() },
    { s -> JSONArray(s).objects().map { Condition.from(it) } },
)

/** Builds a rule as a sentence; each coloured part opens a sheet to change it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(ruleId: String?, pkg: String?, from: History.Entry? = null, startAction: Action? = null, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val existing = remember(ruleId) { ruleId?.let { Store.rule(it) } }
    var apps by rememberSaveable { mutableStateOf(existing?.apps ?: listOfNotNull(pkg)) }
    // Made from a history notification: start with its title (the part that repeats); its text is offered as a suggestion.
    val suggestions = remember(from) {
        if (existing != null || from == null) emptyList()
        else listOf(from.title, from.body).map { it.trim() }.filter { it.isNotEmpty() && it.length <= 120 }.distinct()
    }
    var filter by rememberSaveable(stateSaver = FilterSaver) { mutableStateOf(existing?.filter ?: suggestions.firstOrNull()?.let { Filter(words = listOf(it)) }) }
    var conditions by rememberSaveable(stateSaver = ConditionsSaver) { mutableStateOf(existing?.conditions ?: emptyList()) }
    var action by rememberSaveable(stateSaver = ActionSaver) { mutableStateOf(existing?.action ?: startAction) }
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    val cat = action?.type?.category ?: Category.SILENCE
    val aged = conditions.any { it.type == CondType.AGE }
    val canSave = action != null && (!aged || action?.type?.worksWhenAged() == true)
    val view = LocalView.current
    val notifier = LocalNotifier.current

    // What the editor opened with, to tell whether closing would throw something away.
    fun snapshot() = listOf(apps, filter?.toJson(), conditions.map { it.toJson() }, action?.toJson(), name).toString()
    val start = rememberSaveable { snapshot() }
    val edited = snapshot() != start
    var askDiscard by remember { mutableStateOf(false) }
    fun close() { if (edited) askDiscard = true else onDone() }
    BackHandler { close() }

    fun save() {
        val a = action ?: return
        if (!canSave) return
        val base = existing ?: Rule()
        val saved = base.copy(apps = apps, filter = filter?.cleaned(), conditions = conditions, action = a, name = name.trim())
        Store.save(saved)
        // An edited rule gets two fresh weeks before Hush suggests deleting it.
        if (existing != null) Suggest.restart(ctx, saved.id)
        view.confirmBuzz()
        offerRunNow(ctx, notifier, saved, quietIfNone = true)
        onDone()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (existing == null) R.string.new_rule else R.string.edit_rule)) },
                navigationIcon = { IconButton(onClick = { close() }) { Icon(Icons.Default.Close, stringResource(R.string.close)) } },
                actions = { TextButton(onClick = { save() }, enabled = canSave) { Text(stringResource(R.string.save)) } },
            )
        },
        snackbarHost = { LocalSnackbar.current?.let { SnackbarHost(it) } },
    ) { pad ->
        Column(
            // Edge to edge: make room for the keyboard ourselves, so the focused field scrolls into view.
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GradientCard(Gradients.of(cat)) {
                Text(stringResource(R.string.editor_tap_hint), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.labelMedium)
                Gap(10.dp)
                // Every chip reserves 48dp of height, so the rows need no extra gap.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Words(stringResource(if (aged) R.string.s_when_aged else R.string.s_when))
                    SentenceChip(Sentence.apps(ctx, apps)) { sheet = "apps" }
                    Words(stringResource(R.string.s_that))
                    SentenceChip(Sentence.filter(ctx, filter)) { sheet = "filter" }
                    // "has been showing for …" first: it reads best right after the notification part.
                    conditions.withIndex().sortedBy { if (it.value.type == CondType.AGE) 0 else 1 }.forEachIndexed { n, (i, c) ->
                        if (n > 0) Words(stringResource(R.string.s_and))
                        SentenceChip(Sentence.condition(ctx, c)) { sheet = "cond:$i" }
                    }
                    SentenceChip("+ " + stringResource(R.string.add_condition), faint = true) { sheet = "cond:new" }
                    Words(stringResource(R.string.s_then))
                    SentenceChip(Sentence.action(ctx, action), faint = action == null) { sheet = "action" }
                }
            }

            // Notes are plain lines with an icon, not a stack of cards; only the action options get a card.
            if (from != null && existing == null) Note(stringResource(R.string.note_from_history, from.app))
            if (aged) Note(stringResource(R.string.note_aged))
            val a = action
            if (a != null && aged && !a.type.worksWhenAged()) Note(stringResource(R.string.note_aged_action), warn = true)
            if (a != null) {
                PlainCard {
                    Text(stringResource(Sentence.title(a.type)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(Sentence.help(a.type)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Gap(8.dp)
                    ActionOptions(a) { action = it }
                }
                if (!aged && a.needsSoundControl()) {
                    if (Store.soundControl == "off") Note(stringResource(R.string.note_sound_off), warn = true)
                    else Note(stringResource(R.string.note_sound))
                }
                if (a.type == ActionType.SECRET || a.type == ActionType.STICKY || a.type == ActionType.SNOOZE_BUTTON) {
                    Note(stringResource(R.string.note_copy))
                }
            } else {
                Note(stringResource(R.string.editor_pick_action))
                // A new rule without words yet can start from the ready-made list; chosen apps and conditions stay.
                if (existing == null && filter == null) OutlinedButton(
                    onClick = {
                        val r = promotionsRule(ctx)
                        filter = r.filter
                        action = r.action
                        if (name.isBlank()) name = r.name
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.promo_start)) }
            }
            if (filter?.words == PROMO_WORDS) Note(stringResource(R.string.promo_note))

            OutlinedButton(onClick = { sheet = "test" }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.test_button)) }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.rule_name_optional)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { save() }, enabled = canSave, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.save_rule))
            }
            Gap(24.dp)
        }
    }

    if (askDiscard) AlertDialog(
        onDismissRequest = { askDiscard = false },
        title = { Text(stringResource(R.string.discard_title)) },
        text = { Text(stringResource(R.string.discard_body)) },
        confirmButton = { TextButton(onClick = { askDiscard = false; onDone() }) { Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { askDiscard = false }) { Text(stringResource(R.string.keep_editing)) } },
    )

    val s = sheet
    when {
        s == "apps" -> AppsSheet(apps, onDismiss = { sheet = null }) { apps = it; sheet = null }
        s == "filter" -> FilterSheet(filter, suggestions, onDismiss = { sheet = null }) { filter = it; sheet = null }
        s == "test" -> TestSheet(
            remember(apps, filter, conditions, action) { Rule(apps = apps, filter = filter?.cleaned(), conditions = conditions, action = action ?: Action()) },
            onDismiss = { sheet = null },
        )
        s == "action" -> ActionSheet(action?.type, aged, onDismiss = { sheet = null }) { t ->
            action = if (action?.type == t) action else Action.defaults(t)
            sheet = null
        }
        s == "cond:new" -> ConditionSheet(null, allowAge = !aged, onDismiss = { sheet = null }, onRemove = null) { c ->
            conditions = conditions + c; sheet = null
        }
        s != null && s.startsWith("cond:") -> {
            val i = s.removePrefix("cond:").toIntOrNull() ?: -1
            val c = conditions.getOrNull(i)
            if (c == null) sheet = null
            else ConditionSheet(
                c,
                allowAge = false,
                onDismiss = { sheet = null },
                onRemove = { conditions = conditions.filterIndexed { j, _ -> j != i }; sheet = null },
            ) { nc -> conditions = conditions.toMutableList().also { it[i] = nc }; sheet = null }
        }
    }
}

@Composable
private fun Words(text: String) {
    text.split(" ").filter { it.isNotEmpty() }.forEach {
        Text(it, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight())
    }
}

@Composable
private fun SentenceChip(text: String, faint: Boolean = false, onClick: () -> Unit) {
    Text(
        text,
        Modifier
            // 48dp touch target around a smaller-looking chip.
            .minimumInteractiveComponentSize()
            .clip(MaterialTheme.shapes.small)
            .background(Color.White.copy(alpha = if (faint) 0.14f else 0.28f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = Color.White,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
    )
}

// ---------- apps ----------

@Composable
private fun AppsSheet(selected: List<String>, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    var chosen by remember { mutableStateOf(selected.toSet()) }
    var query by remember { mutableStateOf("") }
    val all by produceState<List<Pair<String, String>>?>(null) {
        value = withContext(Dispatchers.IO) {
            (selected + Apps.launchable(ctx) + History.packages(ctx))
                .distinct()
                .filter { it != ctx.packageName }
                .map { it to Apps.label(ctx, it) }
                .sortedWith(compareBy<Pair<String, String>> { it.first !in selected }.thenBy { it.second.lowercase() })
        }
    }
    Sheet(onDismiss, scroll = false) {
        Text(stringResource(R.string.apps_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            label = { Text(stringResource(R.string.apps_search)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { chosen = emptySet() }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Notifications, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.any_app_long), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Checkbox(checked = chosen.isEmpty(), onCheckedChange = { chosen = emptySet() })
        }
        val list = all
        if (list == null) {
            repeat(5) { SkeletonRow(48.dp) }
        } else {
            val q = norm(query.trim())
            val shown = if (q.isEmpty()) list else list.filter { norm(it.second).contains(q) || it.first.contains(q) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                items(shown, key = { it.first }) { (p, label) ->
                    fun toggle() { chosen = if (p in chosen) chosen - p else chosen + p }
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { toggle() }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(p)
                        Spacer(Modifier.width(12.dp))
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Checkbox(checked = p in chosen, onCheckedChange = { toggle() })
                    }
                }
            }
        }
        Button(onClick = { onDone(chosen.toList()) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (chosen.isEmpty()) stringResource(R.string.any_app_long) else stringResource(R.string.apps_done, chosen.size))
        }
    }
}

// ---------- contains ----------

@Composable
private fun FilterSheet(initial: Filter?, suggestions: List<String>, onDismiss: () -> Unit, onDone: (Filter?) -> Unit) {
    var mode by rememberSaveable {
        mutableStateOf(
            when {
                initial == null -> 0
                initial.kind == FilterKind.PHRASE -> 1
                else -> 2
            }
        )
    }
    var phrase by rememberSaveable(stateSaver = EditedFilterSaver) { mutableStateOf(if (initial != null && initial.kind == FilterKind.PHRASE) initial else Filter()) }
    var group by rememberSaveable(stateSaver = EditedFilterSaver) {
        mutableStateOf(if (initial != null && initial.kind == FilterKind.GROUP) initial else Filter(kind = FilterKind.GROUP, items = listOf(Filter())))
    }
    Sheet(onDismiss) {
        Text(stringResource(R.string.filter_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Choices(
            listOf(0 to stringResource(R.string.filter_anything), 1 to stringResource(R.string.filter_words), 2 to stringResource(R.string.filter_groups)),
            mode,
        ) { mode = it }
        when (mode) {
            1 -> {
                Text(stringResource(R.string.filter_words_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PhraseEditor(phrase) { phrase = it }
                val left = suggestions.filter { it !in phrase.words }
                if (left.isNotEmpty()) {
                    Text(stringResource(R.string.filter_from_notification), style = MaterialTheme.typography.labelLarge)
                    left.forEach { w ->
                        SuggestionChip(onClick = { phrase = phrase.copy(words = phrase.words + w) }, label = { Text("+ $w", maxLines = 2) })
                    }
                }
            }
            2 -> {
                Text(stringResource(R.string.filter_groups_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                GroupEditor(group, depth = 0, onChange = { group = it }, onRemove = null)
            }
            else -> Text(stringResource(R.string.filter_anything_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Gap(4.dp)
        Button(
            onClick = { onDone(when (mode) { 0 -> null; 1 -> phrase.cleaned(); else -> group.cleaned() }) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.done)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhraseEditor(f: Filter, onChange: (Filter) -> Unit) {
    // The typed word lives in the filter, so "Done" keeps it even without a tap on +.
    fun add() {
        val w = f.typing.trim()
        onChange(f.copy(words = if (w.isEmpty() || w in f.words) f.words else f.words + w, typing = ""))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = f.typing,
            onValueChange = { onChange(f.copy(typing = it)) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.filter_word_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
        )
        IconButton(onClick = { add() }) { Icon(Icons.Default.Add, stringResource(R.string.add)) }
    }
    if (f.words.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            f.words.forEach { w ->
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(w, style = MaterialTheme.typography.bodyMedium)
                    IconButton(onClick = { onChange(f.copy(words = f.words - w)) }) {
                        Icon(Icons.Default.Close, stringResource(R.string.remove), Modifier.size(16.dp))
                    }
                }
            }
        }
    }
    SettingRow(stringResource(R.string.filter_not), stringResource(R.string.filter_not_help)) {
        Switch(checked = f.not, onCheckedChange = { onChange(f.copy(not = it)) })
    }
}

@Composable
private fun GroupEditor(g: Filter, depth: Int, onChange: (Filter) -> Unit, onRemove: (() -> Unit)?) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f + 0.04f * depth))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (depth == 0) R.string.group_title else R.string.group_inner),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Default.Delete, stringResource(R.string.remove)) }
        }
        Choices(listOf(true to stringResource(R.string.group_all), false to stringResource(R.string.group_any)), g.all) { onChange(g.copy(all = it)) }
        SettingRow(stringResource(R.string.group_not)) {
            Switch(checked = g.not, onCheckedChange = { onChange(g.copy(not = it)) })
        }
        g.items.forEachIndexed { i, item ->
            key(i) {
                if (i > 0) Text(
                    stringResource(if (g.all) R.string.word_and else R.string.word_or),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                fun replace(n: Filter) = onChange(g.copy(items = g.items.toMutableList().also { it[i] = n }))
                fun drop() = onChange(g.copy(items = g.items.filterIndexed { j, _ -> j != i }))
                if (item.kind == FilterKind.PHRASE) {
                    Column(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(10.dp),
                    ) {
                        PhraseEditor(item) { replace(it) }
                        TextButton(onClick = { drop() }) { Text(stringResource(R.string.remove)) }
                    }
                } else {
                    GroupEditor(item, depth + 1, onChange = { replace(it) }, onRemove = { drop() })
                }
            }
        }
        Row {
            TextButton(onClick = { onChange(g.copy(items = g.items + Filter())) }) { Text("+ " + stringResource(R.string.group_add_words)) }
            if (depth < 2) TextButton(onClick = { onChange(g.copy(items = g.items + Filter(kind = FilterKind.GROUP, items = listOf(Filter())))) }) {
                Text("+ " + stringResource(R.string.group_add_group))
            }
        }
    }
}

// ---------- conditions ----------

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ConditionSheet(initial: Condition?, allowAge: Boolean, onDismiss: () -> Unit, onRemove: (() -> Unit)?, onSave: (Condition) -> Unit) {
    val ctx = LocalContext.current
    var c by rememberSaveable(stateSaver = ConditionSaver) { mutableStateOf(initial) }
    Sheet(onDismiss) {
        val cur = c
        if (cur == null) {
            Text(stringResource(R.string.cond_add_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            CondType.entries.filter { allowAge || it != CondType.AGE }.forEach { t ->
                SettingRow(stringResource(Sentence.condTitle(t)), stringResource(condHelp(t)), onClick = {
                    c = when (t) {
                        CondType.SCREEN -> Condition(t, on = false)
                        else -> Condition(t)
                    }
                })
            }
        } else {
            Text(stringResource(Sentence.condTitle(cur.type)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            when (cur.type) {
                CondType.TIME -> {
                    Text(stringResource(R.string.cond_days), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..7).forEach { d ->
                            FilterChip(
                                selected = d in cur.days,
                                onClick = {
                                    val next = if (d in cur.days) cur.days - d else cur.days + d
                                    if (next.isNotEmpty()) c = cur.copy(days = next)
                                },
                                label = { Text(Sentence.dayShort(ctx, d)) },
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.cond_from))
                        OutlinedButton(onClick = { pickTime(ctx, cur.from) { m -> c = c?.copy(from = m) } }) { Text(Sentence.hhmm(cur.from)) }
                        Text(stringResource(R.string.cond_to))
                        OutlinedButton(onClick = { pickTime(ctx, cur.to) { m -> c = c?.copy(to = m) } }) { Text(Sentence.hhmm(cur.to)) }
                    }
                    Text(stringResource(R.string.cond_time_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                CondType.SCREEN -> Choices(
                    listOf(true to stringResource(R.string.c_screen_on), false to stringResource(R.string.c_screen_off)), cur.on,
                ) { c = cur.copy(on = it) }
                CondType.CALL -> Choices(
                    listOf(true to stringResource(R.string.c_call_on), false to stringResource(R.string.c_call_off)), cur.on,
                ) { c = cur.copy(on = it) }
                CondType.DND -> Choices(
                    listOf(true to stringResource(R.string.c_dnd_on), false to stringResource(R.string.c_dnd_off)), cur.on,
                ) { c = cur.copy(on = it) }
                CondType.RINGER -> Choices(
                    listOf(
                        2 to stringResource(R.string.ringer_normal),
                        1 to stringResource(R.string.ringer_vibrate),
                        0 to stringResource(R.string.ringer_silent),
                    ),
                    cur.mode,
                ) { c = cur.copy(mode = it) }
                CondType.AGE -> {
                    Choices(
                        listOf(15, 60, 180, 720, 1440, 4320, 10080).map { it to Sentence.duration(ctx, it) },
                        cur.age,
                    ) { c = cur.copy(age = it) }
                    Text(stringResource(R.string.cond_age_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Gap(4.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onRemove != null) TextButton(onClick = onRemove) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.weight(1f))
                Button(onClick = { onSave(cur) }) { Text(stringResource(R.string.done)) }
            }
        }
    }
}

private fun condHelp(t: CondType): Int = when (t) {
    CondType.TIME -> R.string.ch_time
    CondType.SCREEN -> R.string.ch_screen
    CondType.CALL -> R.string.ch_call
    CondType.DND -> R.string.ch_dnd
    CondType.RINGER -> R.string.ch_ringer
    CondType.AGE -> R.string.ch_age
}

// ---------- actions ----------

@Composable
private fun ActionSheet(current: ActionType?, aged: Boolean, onDismiss: () -> Unit, onPick: (ActionType) -> Unit) {
    Sheet(onDismiss) {
        Text(stringResource(R.string.action_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Category.entries.forEach { cat ->
            // The category's colour sits once on its heading, not on every row.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(Gradients.solid(cat), 10.dp)
                Spacer(Modifier.width(8.dp))
                SectionTitle(stringResource(Sentence.category(cat)))
            }
            ActionType.entries.filter { it.category == cat }.forEach { t ->
                val usable = t.ready && (!aged || t.worksWhenAged())
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(if (t == current) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
                        .then(if (usable) Modifier.clickable { onPick(t) } else Modifier)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(Sentence.title(t)),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (usable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                        Text(
                            stringResource(if (t.ready && !usable) R.string.not_when_aged else Sentence.help(t)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (usable) 1f else 0.6f),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ActionOptions(a: Action, onChange: (Action) -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val label = MaterialTheme.typography.labelLarge
    when (a.type) {
        ActionType.COOLDOWN -> {
            Text(stringResource(R.string.opt_quiet_for, a.minutes), style = label)
            Slider(
                value = a.minutes.toFloat(),
                onValueChange = { val m = it.roundToInt().coerceIn(1, 60); if (m != a.minutes) { view.tick(); onChange(a.copy(minutes = m)) } },
                valueRange = 1f..60f,
            )
            Choices(listOf(true to stringResource(R.string.opt_per_chat), false to stringResource(R.string.opt_per_app)), a.perChat) {
                onChange(a.copy(perChat = it))
            }
            Choices(listOf(false to stringResource(R.string.opt_mute_repeats), true to stringResource(R.string.opt_dismiss_repeats)), a.dismiss) {
                onChange(a.copy(dismiss = it))
            }
        }
        ActionType.BATCH -> {
            Text(stringResource(R.string.opt_deliver_at), style = label)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                a.times.distinct().sorted().forEach { t ->
                    if (a.times.size > 1) {
                        FilterChip(
                            selected = true,
                            onClick = { onChange(a.copy(times = a.times - t)) },
                            label = { Text(Sentence.hhmm(t)) },
                            trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.remove), Modifier.size(16.dp)) },
                        )
                    } else {
                        FilterChip(selected = true, onClick = {}, label = { Text(Sentence.hhmm(t)) })
                    }
                }
                FilterChip(
                    selected = false,
                    onClick = { pickTime(ctx, 12 * 60) { m -> onChange(a.copy(times = (a.times + m).distinct())) } },
                    label = { Text("+ " + stringResource(R.string.opt_add_time)) },
                )
            }
            Text(stringResource(R.string.opt_batch_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ActionType.BATCH_EVERY -> {
            Text(stringResource(R.string.opt_every_hours, a.hours), style = label)
            Slider(
                value = a.hours.toFloat(),
                onValueChange = { val h = it.roundToInt().coerceIn(1, 12); if (h != a.hours) { view.tick(); onChange(a.copy(hours = h)) } },
                valueRange = 1f..12f,
                steps = 10,
            )
            Text(stringResource(R.string.opt_batch_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ActionType.SNOOZE_BUTTON -> {
            Text(stringResource(R.string.opt_snooze_for), style = label)
            Choices(
                listOf(15, 30, 60, 120).map { it to stringResource(R.string.min_short, it) } +
                    (-1 to if (a.until >= 0) stringResource(R.string.opt_until, Sentence.hhmm(a.until)) else stringResource(R.string.opt_until_pick)),
                if (a.until >= 0) -1 else a.minutes,
            ) { m ->
                if (m > 0) onChange(a.copy(minutes = m, until = -1))
                else pickTime(ctx, if (a.until >= 0) a.until else 18 * 60) { onChange(a.copy(until = it)) }
            }
        }
        ActionType.SECRET -> OutlinedTextField(
            value = a.text,
            onValueChange = { onChange(a.copy(text = it)) },
            label = { Text(stringResource(R.string.opt_secret_text)) },
            placeholder = { Text(stringResource(R.string.secret_default)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ActionType.REMIND -> {
            Text(stringResource(R.string.opt_remind_every), style = label)
            Choices(listOf(1, 2, 5, 10, 15, 30).map { it to stringResource(R.string.min_short, it) }, a.minutes) { onChange(a.copy(minutes = it)) }
            Text(stringResource(R.string.opt_remind_times, a.repeats), style = label)
            Slider(
                value = a.repeats.toFloat(),
                onValueChange = { val n = it.roundToInt().coerceIn(1, 20); if (n != a.repeats) { view.tick(); onChange(a.copy(repeats = n)) } },
                valueRange = 1f..20f,
            )
        }
        ActionType.CUSTOM_ALERT -> CustomAlertOptions(a, onChange)
        else -> {}
    }
}

@Composable
private fun CustomAlertOptions(a: Action, onChange: (Action) -> Unit) {
    val ctx = LocalContext.current
    val current by rememberUpdatedState(a)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val uri = res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        if (uri != null) {
            val title = runCatching { RingtoneManager.getRingtone(ctx, uri)?.getTitle(ctx) }.getOrNull().orEmpty()
            onChange(current.copy(sound = uri.toString(), soundName = title))
        }
    }
    val label = MaterialTheme.typography.labelLarge
    val notify = rememberNotify()
    Text(stringResource(R.string.opt_vibration), style = label)
    val isCustom = a.vibration.startsWith("custom:")
    Choices(
        listOf("app", "short", "double", "long", "heartbeat", "sos", "custom:", "none").map { it to Sentence.vibrationName(ctx, it) },
        if (isCustom) "custom:" else a.vibration,
    ) { v ->
        onChange(
            a.copy(
                vibration = if (v == "custom:") {
                    if (isCustom) a.vibration else "custom:0,200,150,200"
                } else v
            )
        )
    }
    if (isCustom) {
        TapPad { pattern -> onChange(current.copy(vibration = "custom:" + pattern.joinToString(","))) }
    }
    Gap(4.dp)
    Text(stringResource(R.string.opt_sound), style = label)
    val soundSel = when (a.sound) {
        "app" -> "app"
        "none", "" -> "none"
        else -> "pick"
    }
    Choices(
        listOf(
            "app" to stringResource(R.string.snd_app_chip),
            "none" to stringResource(R.string.snd_none_chip),
            "pick" to if (soundSel == "pick") a.soundName.ifBlank { stringResource(R.string.snd_picked) } else stringResource(R.string.snd_pick),
        ),
        soundSel,
    ) { v ->
        if (v == "pick") {
            picker.launch(
                Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, ctx.getString(R.string.snd_pick))
            )
        } else onChange(a.copy(sound = v, soundName = ""))
    }
    Gap(4.dp)
    OutlinedButton(onClick = {
        val r = Alerter.play(ctx, Alerter.custom(a, Alerter.default()), force = true)
        if (r == "silent") notify(ctx.getString(R.string.phone_silent))
    }) { Text(stringResource(R.string.test_alert)) }
}

/** Hold to buzz, let go to pause: records your own vibration rhythm. */
@Composable
private fun TapPad(onPattern: (LongArray) -> Unit) {
    val ctx = LocalContext.current
    val cb by rememberUpdatedState(onPattern)
    var timings by remember { mutableStateOf(listOf<Long>()) }
    var lastUp by remember { mutableLongStateOf(0L) }
    var holding by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(110.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(if (holding) Gradients.of(Category.ATTENTION) else Gradients.of(Category.CHANGE))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val down = SystemClock.uptimeMillis()
                    val gap = if (timings.isEmpty()) 0L else (down - lastUp).coerceIn(50L, 2000L)
                    holding = true
                    Alerter.hold(ctx)
                    tryAwaitRelease()
                    val up = SystemClock.uptimeMillis()
                    Alerter.stopVibration(ctx)
                    holding = false
                    lastUp = up
                    if (timings.size < 40) {
                        timings = timings + gap + (up - down).coerceIn(30L, 3000L)
                        cb(timings.toLongArray())
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (timings.isEmpty()) stringResource(R.string.pad_hint) else stringResource(R.string.pad_count, timings.size / 2),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
        )
    }
    Row {
        TextButton(onClick = { timings = emptyList() }) { Text(stringResource(R.string.pad_clear)) }
        TextButton(onClick = { if (timings.size >= 2) Alerter.vibrate(ctx, timings.toLongArray()) }) { Text(stringResource(R.string.pad_play)) }
    }
}

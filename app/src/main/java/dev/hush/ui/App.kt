package dev.hush.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.res.stringResource
import dev.hush.Action
import dev.hush.History
import dev.hush.R
import dev.hush.Updater

/** What the editor needs of the notification a rule starts from, kept through a rotation. */
private val DraftSaver = Saver<History.Entry?, ArrayList<String>>(
    { e -> e?.let { arrayListOf(it.pkg, it.app, it.title, it.body) } },
    { History.Entry(time = 0, pkg = it[0], app = it[1], title = it[2], body = it[3], rules = emptyList(), outcome = "") },
)

/**
 * Three tabs (Rules, History, Settings) and screens on top of them:
 * "edit/<id>", "new", "new/<package>", "log".
 */
@Composable
fun App() {
    var tab by rememberSaveable { mutableStateOf("rules") }
    var stack by rememberSaveable { mutableStateOf(listOf<String>()) }
    /** Keeps each tab's choices and scroll position while another tab or screen is showing. */
    val tabs = rememberSaveableStateHolder()
    /** The history notification a new rule starts from (app, title and text as suggestions). */
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf<History.Entry?>(null) }
    /** The action a new rule starts with (from a suggestion's "Edit first"). */
    var draftAction by remember { mutableStateOf<Action?>(null) }
    /** The choice Settings should open with (from a rule that needs sound control). */
    var openSetting by remember { mutableStateOf<String?>(null) }

    fun go(r: String) { stack = stack + r }
    fun back() { stack = stack.dropLast(1) }

    // The update notification (or "Update now") opens Settings → Updates. An open rule editor stays,
    // so nothing unsaved is lost; Settings shows when the editor closes.
    val openUpdates = Updater.openUpdates.value
    LaunchedEffect(openUpdates) {
        if (openUpdates) {
            if (stack.lastOrNull() == "log") stack = emptyList()
            tab = "settings"
        }
    }

    BackHandler(enabled = stack.isNotEmpty()) { back() }
    BackHandler(enabled = stack.isEmpty() && tab != "rules") { tab = "rules" }

    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val notifier = remember { Notifier(snack, scope) }
    val top = stack.lastOrNull()
    CompositionLocalProvider(LocalSnackbar provides snack, LocalNotifier provides notifier) {
    when {
        top == null -> Scaffold(
            snackbarHost = { SnackbarHost(snack) },
            // In the Scaffold (not the Rules page) so messages appear above it instead of under it.
            floatingActionButton = {
                if (tab == "rules") ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.new_rule)) },
                    icon = { Icon(Icons.Default.Add, null) },
                    onClick = { go("new") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == "rules", onClick = { tab = "rules" },
                        icon = { Icon(Icons.AutoMirrored.Filled.List, null) },
                        label = { Text(stringResource(R.string.tab_rules)) },
                    )
                    NavigationBarItem(
                        selected = tab == "history", onClick = { tab = "history" },
                        icon = { Icon(Icons.Default.DateRange, null) },
                        label = { Text(stringResource(R.string.tab_history)) },
                    )
                    NavigationBarItem(
                        selected = tab == "settings", onClick = { tab = "settings" },
                        icon = { Icon(Icons.Default.Settings, null) },
                        label = { Text(stringResource(R.string.tab_settings)) },
                    )
                }
            },
        ) { pad ->
            // Consumed, so the keyboard's height isn't added on top of the bottom bar's.
            val m = Modifier.padding(pad).consumeWindowInsets(pad)
            tabs.SaveableStateProvider(tab) {
                when (tab) {
                    "history" -> HistoryScreen(m, onMakeRule = { pkg, from -> draft = from; draftAction = null; go("new/$pkg") }, onRule = { go("edit/$it") })
                    "settings" -> SettingsScreen(m, open = openSetting, onOpened = { openSetting = null }, onLog = { go("log") })
                    else -> RulesScreen(
                        m,
                        onEdit = { go("edit/$it") },
                        onNew = { go("new") },
                        onUpdates = { Updater.openUpdates.value = true },
                        onSound = { openSetting = "sound"; tab = "settings" },
                        onSuggested = { pkg, a -> draft = null; draftAction = a; go("new/$pkg") },
                    )
                }
            }
        }
        top == "log" -> LogScreen(onBack = ::back)
        top.startsWith("edit/") -> EditorScreen(ruleId = top.removePrefix("edit/"), pkg = null, onDone = ::back)
        top.startsWith("new/") -> EditorScreen(ruleId = null, pkg = top.removePrefix("new/"), from = draft, startAction = draftAction, onDone = ::back)
        else -> EditorScreen(ruleId = null, pkg = null, onDone = ::back)
    }
    if (top == null) UpdatePrompt()
    }
}

/**
 * Pop-up when the app opens and a new version is waiting. "Later" keeps quiet until a newer
 * version; the card on the Rules page stays. Tapping outside only closes it until the next start.
 */
@Composable
private fun UpdatePrompt() {
    val ctx = LocalContext.current
    val up = Updater.state.value as? Updater.State.Available ?: return
    if (Updater.promptDone.value || Updater.openUpdates.value) return
    val version = up.release.version
    if (Updater.dismissedVersion(ctx) == version) return
    val notes = up.release.notes.lines()
        .map { it.trim().removePrefix("- ").replace("**", "") }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .take(3)
    AlertDialog(
        onDismissRequest = { Updater.promptDone.value = true },
        title = { Text(stringResource(R.string.update_dialog_title)) },
        text = {
            Text(
                (listOf(stringResource(R.string.update_dialog_body, version)) + notes.map { "• $it" }).joinToString("\n\n"),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                Updater.promptDone.value = true
                if (ctx.packageManager.canRequestPackageInstalls()) Updater.update(ctx, up.release)
                // Settings → Updates shows the download, or the one-time "Allow updates" step.
                Updater.openUpdates.value = true
            }) { Text(stringResource(R.string.update_now)) }
        },
        dismissButton = {
            TextButton(onClick = {
                Updater.promptDone.value = true
                Updater.dismiss(ctx, version)
            }) { Text(stringResource(R.string.later)) }
        },
    )
}

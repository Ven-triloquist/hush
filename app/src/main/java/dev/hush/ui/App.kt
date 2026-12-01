package dev.hush.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.res.stringResource
import dev.hush.R

/**
 * Three tabs (Rules, History, Settings) and screens on top of them:
 * "edit/<id>", "new", "new/<package>", "log".
 */
@Composable
fun App() {
    var tab by rememberSaveable { mutableStateOf("rules") }
    var stack by rememberSaveable { mutableStateOf(listOf<String>()) }

    fun go(r: String) { stack = stack + r }
    fun back() { stack = stack.dropLast(1) }

    BackHandler(enabled = stack.isNotEmpty()) { back() }
    BackHandler(enabled = stack.isEmpty() && tab != "rules") { tab = "rules" }

    val top = stack.lastOrNull()
    when {
        top == null -> Scaffold(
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
            val m = Modifier.padding(pad)
            when (tab) {
                "history" -> HistoryScreen(m, onMakeRule = { pkg -> go("new/$pkg") })
                "settings" -> SettingsScreen(m, onLog = { go("log") })
                else -> RulesScreen(m, onEdit = { go("edit/$it") }, onNew = { go("new") }, onSettings = { tab = "settings" })
            }
        }
        top == "log" -> LogScreen(onBack = ::back)
        top.startsWith("edit/") -> EditorScreen(ruleId = top.removePrefix("edit/"), pkg = null, onDone = ::back)
        top.startsWith("new/") -> EditorScreen(ruleId = null, pkg = top.removePrefix("new/"), onDone = ::back)
        else -> EditorScreen(ruleId = null, pkg = null, onDone = ::back)
    }
}

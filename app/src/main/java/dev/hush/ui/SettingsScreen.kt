package dev.hush.ui

import android.app.LocaleManager
import android.app.NotificationManager
import android.content.Intent
import android.os.LocaleList
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.hush.Alerter
import dev.hush.History
import dev.hush.HushListener
import dev.hush.HushLog
import dev.hush.Own
import dev.hush.R
import dev.hush.Store
import dev.hush.Suggest
import dev.hush.Updater
import dev.hush.hasAccess

/**
 * What works and what doesn't on top, then the update, then the settings in groups. Each row shows the
 * current choice; tapping it opens a sheet with the choices. open: the sheet to open with.
 */
@Composable
fun SettingsScreen(modifier: Modifier, open: String?, onOpened: () -> Unit, onLog: () -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val tick = resumeTick()
    @Suppress("UNUSED_VARIABLE") val sv = Store.version.intValue
    /** "sound", "look", "keep", "lang", or an explanation: "suggest", "restore". */
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    /** Read from a backup file, waiting for a yes. */
    var incoming by remember { mutableStateOf<Store.Backup?>(null) }
    val version = remember { Updater.installed(ctx) }
    val lm = ctx.getSystemService(LocaleManager::class.java)
    val lang = lm.applicationLocales.toLanguageTags().substringBefore('-').ifEmpty { null }
    val notify = rememberNotify()

    LaunchedEffect(open) {
        if (open != null) {
            sheet = open
            onOpened()
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            // No stream is a failure too, not a saved file.
            val ok = runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(Store.exportJson().toByteArray()) } }.isSuccess
            notify(ctx.getString(if (ok) R.string.backup_saved else R.string.backup_failed))
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val b = runCatching { Store.readBackup(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) }.getOrNull()
            when {
                b == null -> notify(ctx.getString(R.string.backup_bad))
                b.rules.isEmpty() -> notify(ctx.getString(if (b.skipped > 0) R.string.import_unknown else R.string.import_empty))
                else -> incoming = b
            }
        }
    }

    // Opened from the update notification or pop-up: scroll to the update once its place is known.
    val scroll = rememberScrollState()
    var updatesY by remember { mutableIntStateOf(-1) }
    val openUpdates = Updater.openUpdates.value
    LaunchedEffect(openUpdates) {
        if (openUpdates) {
            sheet = null
            val y = snapshotFlow { updatesY }.first { it >= 0 }
            scroll.animateScrollTo(y)
            Updater.openUpdates.value = false
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // A quiet page header: the colour budget goes to the Rules and History heroes.
        Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.settings_private),
            Modifier.padding(top = 4.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Status { sheet = "sound" }
        Gap(4.dp)
        Column(Modifier.onGloballyPositioned { updatesY = it.positionInParent().y.toInt() }) { UpdateSection(version) }

        // ---- rules ----
        SectionTitle(stringResource(R.string.tab_rules))
        Group {
            SettingRow(
                stringResource(R.string.set_sound),
                stringResource(
                    when (Store.soundControl) {
                        "auto" -> R.string.sound_auto_help
                        "always" -> R.string.sound_always_help
                        else -> R.string.sound_off_help
                    }
                ),
                onClick = { sheet = "sound" },
            ) { More() }
            Line()
            SettingRow(
                stringResource(R.string.set_look),
                stringResource(
                    when (Store.minImportance) {
                        0 -> R.string.imp_all
                        3 -> R.string.imp_default
                        else -> R.string.imp_high
                    }
                ),
                onClick = { sheet = "look" },
            ) { More() }
            Line()
            SwitchRow(stringResource(R.string.suggest_on), stringResource(R.string.suggest_short), Store.suggestions, onInfo = { sheet = "suggest" }) {
                // Switching it off deletes what was counted, so that's asked first.
                if (it) Store.suggestions = true else confirm = "suggest"
            }
            @Suppress("UNUSED_VARIABLE") val gv = Suggest.version.intValue
            val dismissed = Suggest.dismissedCount(ctx)
            if (dismissed > 0) {
                Line()
                SettingRow(stringResource(R.string.suggest_reset, dismissed), onClick = {
                    Suggest.reset(ctx)
                    notify(ctx.getString(R.string.suggest_reset_done))
                })
            }
        }

        // ---- speak ----
        SectionTitle(stringResource(R.string.set_speak))
        Group {
            SwitchRow(stringResource(R.string.speak_screen_on), stringResource(R.string.speak_screen_on_help), Store.speakScreenOn) { Store.speakScreenOn = it }
            Line()
            SettingRow(stringResource(R.string.speak_voice), stringResource(R.string.speak_voice_help), onClick = {
                runCatching { ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            }) { More() }
        }

        // ---- history and privacy ----
        SectionTitle(stringResource(R.string.set_privacy))
        Group {
            SettingRow(
                stringResource(R.string.set_keep),
                stringResource(
                    when (Store.historyMode) {
                        "all" -> R.string.hist_all
                        "matched" -> R.string.hist_matched
                        else -> R.string.hist_off
                    }
                ),
                onClick = { sheet = "keep" },
            ) { More() }
            Line()
            // Putting back needs saved texts, so it can't be on while nothing is saved.
            val saves = Store.historyMode != "off"
            SwitchRow(
                stringResource(R.string.restore_on),
                stringResource(if (saves) R.string.restore_short else R.string.restore_no_history),
                checked = Store.restoreWanted(),
                enabled = saves,
                onInfo = { sheet = "restore" },
            ) { Store.restore = it }
            Line()
            SettingRow(stringResource(R.string.hist_clear), onClick = { confirm = "history" })
        }

        // ---- the app ----
        SectionTitle(stringResource(R.string.set_app))
        Group {
            SettingRow(
                stringResource(R.string.set_language),
                stringResource(
                    when (lang) {
                        null -> R.string.lang_system
                        "nl" -> R.string.lang_nl
                        else -> R.string.lang_en
                    }
                ),
                onClick = { sheet = "lang" },
            ) { More() }
            Line()
            SettingRow(stringResource(R.string.backup_export), stringResource(R.string.backup_export_help), onClick = { exporter.launch("hush-rules.json") })
            Line()
            SettingRow(stringResource(R.string.backup_import), stringResource(R.string.backup_import_help), onClick = {
                importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            })
            Line()
            SettingRow(stringResource(R.string.set_log), stringResource(R.string.log_help), onClick = onLog) { More() }
        }

        // ---- on its own, away from what you tap every day ----
        if (Store.rules().isNotEmpty()) {
            Gap(12.dp)
            Group { SettingRow(stringResource(R.string.delete_all), onClick = { confirm = "rules" }, color = MaterialTheme.colorScheme.error) }
        }
        Gap(24.dp)
    }

    sheet?.let { which ->
        Sheet(onDismiss = { sheet = null }) {
            @Composable
            fun Title(id: Int, help: Int? = null) {
                Text(stringResource(id), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (help != null) Text(stringResource(help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (which) {
                "sound" -> {
                    Title(R.string.set_sound, R.string.sound_help)
                    Radio(R.string.sound_auto, R.string.sound_auto_help, Store.soundControl == "auto") { Store.soundControl = "auto" }
                    Radio(R.string.sound_always, R.string.sound_always_help, Store.soundControl == "always") { Store.soundControl = "always" }
                    Radio(R.string.sound_off, R.string.sound_off_help, Store.soundControl == "off") { Store.soundControl = "off" }
                    // Said here: a message at the bottom of the page would be behind this sheet.
                    var why by remember { mutableStateOf<Int?>(null) }
                    OutlinedButton(onClick = {
                        val r = Alerter.play(ctx, Alerter.default(), force = true)
                        why = when {
                            r == "silent" -> R.string.phone_silent
                            r == "in a call" -> R.string.test_in_call
                            "sound" in r -> null
                            r == "vibration" -> R.string.test_vibrate
                            else -> R.string.test_no_sound
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sound_test)) }
                    why?.let { Note(stringResource(it)) }
                }
                "look" -> {
                    Title(R.string.set_look)
                    Radio(R.string.imp_all, null, Store.minImportance == 0) { Store.minImportance = 0 }
                    Radio(R.string.imp_default, R.string.imp_default_help, Store.minImportance == 3) { Store.minImportance = 3 }
                    Radio(R.string.imp_high, R.string.imp_high_help, Store.minImportance == 4) { Store.minImportance = 4 }
                }
                "keep" -> {
                    Title(R.string.set_keep)
                    Radio(R.string.hist_all, null, Store.historyMode == "all") { Store.historyMode = "all" }
                    Radio(R.string.hist_matched, null, Store.historyMode == "matched") { Store.historyMode = "matched" }
                    Radio(R.string.hist_off, R.string.hist_off_help, Store.historyMode == "off") { Store.historyMode = "off" }
                }
                "lang" -> {
                    Title(R.string.set_language)
                    listOf(null to R.string.lang_system, "en" to R.string.lang_en, "nl" to R.string.lang_nl).forEach { (tag, label) ->
                        Radio(label, null, lang == tag) {
                            sheet = null
                            lm.applicationLocales = if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
                        }
                    }
                }
                "suggest" -> Title(R.string.suggest_on, R.string.suggest_help)
                "restore" -> Title(R.string.restore_on, R.string.restore_help)
            }
        }
    }

    when (confirm) {
        "history" -> Confirm(R.string.hist_clear, stringResource(R.string.hist_clear_body), R.string.clear, { confirm = null }) { History.clear(ctx); HushLog.clear() }
        "rules" -> Confirm(R.string.delete_all, stringResource(R.string.delete_all_body, Store.rules().size), R.string.menu_delete, { confirm = null }) { Store.deleteAll() }
        "suggest" -> Confirm(R.string.suggest_off_title, stringResource(R.string.suggest_off_body), R.string.clean_off, { confirm = null }) {
            Store.suggestions = false
            History.clearUsage(ctx)
        }
    }
    incoming?.let { b ->
        val l = b.rules
        val have = Store.rules().map { it.id }.toSet()
        val replaces = l.count { it.id in have }
        Confirm(
            R.string.backup_import,
            listOfNotNull(
                stringResource(R.string.import_new, l.size - replaces),
                if (replaces > 0) stringResource(R.string.import_replace, replaces) else null,
                if (b.skipped > 0) stringResource(R.string.import_skipped, b.skipped) else null,
            ).joinToString("\n"),
            R.string.import_do,
            { incoming = null },
        ) {
            Store.addAll(l)
            notify(ctx.resources.getQuantityString(R.plurals.n_imported, l.size, l.size))
        }
    }
}

/** Does Hush work: access, its own notifications, and the sounds. */
@Composable
private fun Status(onSound: () -> Unit) {
    val ctx = LocalContext.current
    val access = hasAccess(ctx)
    val connected = HushListener.connected.value
    if (!access) {
        AccessCard()
        Gap(4.dp)
    }
    Group {
        if (access) StatusLine(connected, stringResource(if (connected) R.string.access_ok else R.string.access_waiting)) { openAccess(ctx) }
        val any = ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        val all = listOf(Own.CH_COPIES, Own.CH_INFO, Own.CH_RESTORED).all { Own.mayShow(ctx, it) }
        StatusLine(all, stringResource(if (all) R.string.notif_on else if (any) R.string.noshow_channel else R.string.noshow_title)) { openOwnNotifications(ctx) }
        // Read back from Android; without a connection nothing is known about it.
        if (connected) {
            val active = HushListener.soundControlActive.value
            val needed = Store.rules().any { it.enabled && it.needsSoundControl() }
            StatusLine(
                ok = active || !(needed || Store.soundControl == "always"),
                text = stringResource(
                    when {
                        active -> if (Store.soundControl == "always") R.string.sound_st_on else R.string.sound_st_rule
                        needed && Store.soundControl == "off" -> R.string.sound_st_off
                        needed || Store.soundControl == "always" -> R.string.sound_st_failed
                        else -> R.string.sound_st_android
                    }
                ),
                onFix = onSound,
            )
        }
    }
}

/** Rows that belong together. */
@Composable
internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        content = content,
    )
}

@Composable
private fun Line() = HorizontalDivider(Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)

@Composable
private fun More() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Radio(title: Int, body: Int?, selected: Boolean, onClick: () -> Unit) {
    SettingRow(stringResource(title), body?.let { stringResource(it) }, modifier = Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)) {
        RadioButton(selected = selected, onClick = null)
    }
}

/** Asks before something that can't be undone. */
@Composable
private fun Confirm(title: Int, body: String, yes: Int, onClose: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(title)) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = { onClose(); onYes() }) { Text(stringResource(yes)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Everything Hush decided, newest at the bottom; can be saved to Downloads to send along. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val v = HushLog.version.intValue
    val text = HushLog.text()
    val scroll = rememberScrollState()
    val notify = rememberNotify()
    Scaffold(
        snackbarHost = { LocalSnackbar.current?.let { SnackbarHost(it) } },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.set_log)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    TextButton(onClick = {
                        val name = HushLog.saveToDownloads(ctx)
                        notify(if (name != null) ctx.getString(R.string.log_saved, name) else ctx.getString(R.string.log_save_failed))
                    }) { Text(stringResource(R.string.log_save)) }
                    TextButton(onClick = { HushLog.clear() }) { Text(stringResource(R.string.clear)) }
                },
            )
        },
    ) { pad ->
        SelectionContainer(Modifier.padding(pad).fillMaxSize()) {
            Text(
                text.ifEmpty { stringResource(R.string.log_empty) },
                Modifier.fillMaxSize().verticalScroll(scroll).padding(12.dp),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

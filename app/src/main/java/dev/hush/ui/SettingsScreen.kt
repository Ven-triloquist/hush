package dev.hush.ui

import android.Manifest
import android.app.LocaleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.LocaleList
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.hush.Alerter
import dev.hush.History
import dev.hush.HushListener
import dev.hush.HushLog
import dev.hush.R
import dev.hush.Store
import dev.hush.Suggest
import dev.hush.Updater
import dev.hush.hasAccess

@Composable
fun SettingsScreen(modifier: Modifier, onLog: () -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val tick = resumeTick()
    @Suppress("UNUSED_VARIABLE") val sv = Store.version.intValue
    var confirm by remember { mutableStateOf<String?>(null) }
    val access = hasAccess(ctx)
    val connected = HushListener.connected.value
    val soundActive = HushListener.soundControlActive.value
    val notificationsOn = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    val lm = ctx.getSystemService(LocaleManager::class.java)
    val lang = lm.applicationLocales.toLanguageTags().substringBefore('-').ifEmpty { null }
    val notify = rememberNotify()

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val ok = runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(Store.exportJson().toByteArray()) } }.isSuccess
            notify(ctx.getString(if (ok) R.string.backup_saved else R.string.backup_failed))
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val n = runCatching {
                val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: ""
                Store.importJson(text)
            }.getOrNull()
            notify(if (n != null) ctx.getString(R.string.backup_imported, n) else ctx.getString(R.string.backup_bad))
        }
    }

    // Opened from the update notification or pop-up: scroll to Updates once its place is known.
    val scroll = rememberScrollState()
    var updatesY by remember { mutableIntStateOf(-1) }
    val openUpdates = Updater.openUpdates.value
    LaunchedEffect(openUpdates) {
        if (openUpdates) {
            val y = snapshotFlow { updatesY }.first { it >= 0 }
            scroll.animateScrollTo(y)
            Updater.openUpdates.value = false
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // A quiet page header: the colour budget goes to the Rules and History heroes.
        Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Row(Modifier.padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Lock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.settings_private), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // ---- access ----
        SectionTitle(stringResource(R.string.set_access))
        if (!access) AccessCard()
        else StatusLine(
            ok = connected,
            text = stringResource(if (connected) R.string.access_ok else R.string.access_waiting),
        )
        StatusLine(ok = notificationsOn, text = stringResource(if (notificationsOn) R.string.notif_on else R.string.notif_off)) {
            ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
        }

        // ---- sound control ----
        SectionTitle(stringResource(R.string.set_sound))
        Text(stringResource(R.string.sound_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Radio(stringResource(R.string.sound_auto), stringResource(R.string.sound_auto_help), Store.soundControl == "auto") { Store.soundControl = "auto" }
        Radio(stringResource(R.string.sound_always), stringResource(R.string.sound_always_help), Store.soundControl == "always") { Store.soundControl = "always" }
        Radio(stringResource(R.string.sound_off), stringResource(R.string.sound_off_help), Store.soundControl == "off") { Store.soundControl = "off" }
        StatusLine(
            ok = true,
            text = when {
                !connected -> stringResource(R.string.sound_now_unknown)
                soundActive -> stringResource(R.string.sound_now_on)
                else -> stringResource(R.string.sound_now_off)
            },
        )
        OutlinedButton(onClick = {
            val r = Alerter.play(ctx, Alerter.default(), force = true)
            if (r == "silent") notify(ctx.getString(R.string.phone_silent))
        }) { Text(stringResource(R.string.sound_test)) }

        // ---- rules trigger on ----
        SectionTitle(stringResource(R.string.set_importance))
        Radio(stringResource(R.string.imp_all), null, Store.minImportance == 0) { Store.minImportance = 0 }
        Radio(stringResource(R.string.imp_default), stringResource(R.string.imp_default_help), Store.minImportance == 3) { Store.minImportance = 3 }
        Radio(stringResource(R.string.imp_high), stringResource(R.string.imp_high_help), Store.minImportance == 4) { Store.minImportance = 4 }

        // ---- speak ----
        SectionTitle(stringResource(R.string.set_speak))
        SettingRow(stringResource(R.string.speak_screen_on), stringResource(R.string.speak_screen_on_help)) {
            Switch(checked = Store.speakScreenOn, onCheckedChange = { Store.speakScreenOn = it })
        }
        SettingRow(stringResource(R.string.speak_voice), stringResource(R.string.speak_voice_help), onClick = {
            runCatching { ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
        })

        // ---- rule suggestions ----
        SectionTitle(stringResource(R.string.set_suggest))
        SettingRow(stringResource(R.string.suggest_on), stringResource(R.string.suggest_help)) {
            Switch(checked = Store.suggestions, onCheckedChange = {
                Store.suggestions = it
                if (!it) History.clearUsage(ctx)
            })
        }
        @Suppress("UNUSED_VARIABLE") val sv = Suggest.version.intValue
        val dismissed = Suggest.dismissedCount(ctx)
        if (dismissed > 0) {
            TextButton(onClick = {
                Suggest.reset(ctx)
                notify(ctx.getString(R.string.suggest_reset_done))
            }) { Text(stringResource(R.string.suggest_reset, dismissed)) }
        }

        // ---- history ----
        SectionTitle(stringResource(R.string.set_history))
        Radio(stringResource(R.string.hist_all), null, Store.historyMode == "all") { Store.historyMode = "all" }
        Radio(stringResource(R.string.hist_matched), null, Store.historyMode == "matched") { Store.historyMode = "matched" }
        Radio(stringResource(R.string.hist_off), null, Store.historyMode == "off") { Store.historyMode = "off" }
        TextButton(onClick = { confirm = "history" }) { Text(stringResource(R.string.hist_clear)) }

        // ---- after a restart ----
        SectionTitle(stringResource(R.string.set_restore))
        SettingRow(stringResource(R.string.restore_on), stringResource(R.string.restore_help)) {
            Switch(checked = Store.restore, onCheckedChange = { Store.restore = it })
        }

        // ---- backup ----
        SectionTitle(stringResource(R.string.set_backup))
        Text(stringResource(R.string.backup_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            Button(onClick = { exporter.launch("hush-rules.json") }) { Text(stringResource(R.string.backup_export)) }
            OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                Text(stringResource(R.string.backup_import))
            }
        }

        // ---- language ----
        SectionTitle(stringResource(R.string.set_language))
        listOf(null to R.string.lang_system, "en" to R.string.lang_en, "nl" to R.string.lang_nl).forEach { (tag, label) ->
            Radio(stringResource(label), null, lang == tag) {
                lm.applicationLocales = if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
            }
        }

        // ---- log ----
        SectionTitle(stringResource(R.string.set_log))
        SettingRow(stringResource(R.string.log_open), stringResource(R.string.log_help), onClick = onLog)

        // ---- updates ----
        SectionTitle(stringResource(R.string.set_updates), Modifier.onGloballyPositioned { updatesY = it.positionInParent().y.toInt() })
        UpdateSection(version)

        // ---- danger ----
        SectionTitle(stringResource(R.string.set_advanced))
        TextButton(onClick = { confirm = "rules" }) { Text(stringResource(R.string.delete_all), color = MaterialTheme.colorScheme.error) }
        Gap(24.dp)
    }

    when (confirm) {
        "history" -> AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.hist_clear)) },
            text = { Text(stringResource(R.string.hist_clear_body)) },
            confirmButton = { TextButton(onClick = { History.clear(ctx); HushLog.clear(); confirm = null }) { Text(stringResource(R.string.clear)) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
        "rules" -> AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.delete_all)) },
            text = { Text(stringResource(R.string.delete_all_body, Store.rules().size)) },
            confirmButton = { TextButton(onClick = { Store.deleteAll(); confirm = null }) { Text(stringResource(R.string.menu_delete)) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Radio(title: String, body: String?, selected: Boolean, onClick: () -> Unit) {
    SettingRow(title, body, onClick = onClick) { RadioButton(selected = selected, onClick = onClick) }
}

/** A line that says whether something works, with an optional fix button. */
@Composable
internal fun StatusLine(ok: Boolean, text: String, onFix: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(if (ok) Gradients.solid(dev.hush.Category.CHANGE) else MaterialTheme.colorScheme.error)
        Text(text, Modifier.padding(start = 10.dp).weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (!ok && onFix != null) TextButton(onClick = onFix) { Text(stringResource(R.string.fix)) }
    }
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

package dev.hush.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.hush.Category
import dev.hush.R
import dev.hush.Updater

/** The update card in Settings: the version, check, download and install from inside the app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateSection(version: String) {
    val ctx = LocalContext.current
    val st = Updater.state.value
    // Re-read when coming back from Android's "Install unknown apps" screen.
    val tick = resumeTick()
    val mayInstall = remember(tick) { ctx.packageManager.canRequestPackageInstalls() }
    fun openNotes() = ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.RELEASES)))
    fun install(rel: Updater.Release) {
        if (ctx.packageManager.canRequestPackageInstalls()) Updater.update(ctx, rel)
        else ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)))
    }

    if (st is Updater.State.Available) GradientCard(Gradients.of(Category.CHANGE)) {
        Text(stringResource(R.string.update_available, st.release.version), color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
        val notes = st.release.notes.lines().filter { it.isNotBlank() }.take(6).joinToString("\n").take(600)
        if (notes.isNotBlank()) {
            Text(notes.replace("**", ""), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
        if (!mayInstall) {
            Text(stringResource(R.string.allow_installs), color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        }
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { install(st.release) },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Gradients.solid(Category.CHANGE)),
            ) { Text(stringResource(if (mayInstall) R.string.update_now else R.string.allow_installs_button)) }
            TextButton(onClick = ::openNotes, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text(stringResource(R.string.open_github)) }
        }
    } else Group {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.version, version), style = MaterialTheme.typography.bodyLarge)
                if (st == Updater.State.UpToDate) Text(stringResource(R.string.up_to_date), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val canCheck = st == Updater.State.Idle || st == Updater.State.UpToDate || (st is Updater.State.Failed && st.release == null)
            if (canCheck) TextButton(onClick = { Updater.check(ctx) }) { Text(stringResource(R.string.check_updates)) }
        }
        Column(Modifier.padding(horizontal = 4.dp)) {
            when (st) {
                is Updater.State.Downloading -> {
                    Text(stringResource(R.string.downloading_update, st.release.version, st.percent), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                }
                Updater.State.Installing -> Busy(stringResource(R.string.installing_update))
                Updater.State.Checking -> Busy(stringResource(R.string.checking_updates))
                is Updater.State.Failed -> {
                    Text(stringResource(R.string.update_failed, st.message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    st.release?.let { rel ->
                        Text(stringResource(R.string.update_available, rel.version), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { install(rel) }, modifier = Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.try_again)) }
                    }
                }
                else -> {}
            }
        }
        TextButton(onClick = ::openNotes, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(stringResource(R.string.open_github)) }
    }
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

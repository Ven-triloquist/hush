package dev.hush.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.hush.Engine
import dev.hush.History
import dev.hush.R
import dev.hush.Rule
import dev.hush.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which notifications from History this rule would have caught, and why it would have left the others alone. */
@Composable
fun TestSheet(rule: Rule, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var caughtTab by remember { mutableStateOf(true) }
    // Caught first (also when a part can't be checked), then the ones it leaves alone. Other apps don't count.
    val tested by produceState<Pair<List<Pair<History.Entry, List<Engine.Miss>>>, List<Pair<History.Entry, List<Engine.Miss>>>>?>(null, rule) {
        value = withContext(Dispatchers.IO) {
            History.everything(ctx)
                .filter { !it.isFollowUp() && (rule.apps.isEmpty() || it.pkg in rule.apps) }
                .map { it to Engine.misses(rule, it, Store.minImportance) }
                .partition { (_, misses) -> misses.none { it.known } }
        }
    }
    Sheet(onDismiss, scroll = false) {
        Text(stringResource(R.string.test_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        val t = tested
        if (t == null) {
            repeat(4) { SkeletonRow() }
            return@Sheet
        }
        val (caught, left) = t
        if (caught.isEmpty() && left.isEmpty()) {
            Text(stringResource(if (Store.historyMode == "off") R.string.history_off else R.string.test_none), style = MaterialTheme.typography.bodyMedium)
            return@Sheet
        }
        Text(stringResource(R.string.test_count, caught.size, caught.size + left.size), style = MaterialTheme.typography.bodyLarge)
        Note(stringResource(if (rule.isAged()) R.string.test_note_aged else R.string.test_note))
        if (Store.historyMode == "matched") Note(stringResource(R.string.test_note_matched), warn = true)
        Choices(
            listOf(true to stringResource(R.string.test_caught, caught.size), false to stringResource(R.string.test_left, left.size)),
            caughtTab,
        ) { caughtTab = it }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(if (caughtTab) caught else left, key = { it.first.id }) { (e, misses) ->
                EntryRow(e, withDay = true, note = misses.joinToString("\n") { Sentence.miss(ctx, rule, it) })
            }
        }
    }
}

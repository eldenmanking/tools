package screentime.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import screentime.app.data.AppEntry
import screentime.core.countdownText

/** What the gate shows over a locked app. */
data class GateState(
    val title: String,
    /** The locked app's name, when known. */
    val blocked: String? = null,
    val line: String,
    val allowed: List<AppEntry>,
    val extraLeftMs: Long,
    /** "Break at 14:30" when one is waiting; null when you can ask for one. */
    val breakText: String?,
    val breakStarts: String,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GateScreen(
    state: GateState,
    onExtra: () -> Unit,
    onBreak: (Int) -> Unit,
    onLaunch: (String) -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var breakChoice by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(state.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 48.dp))
        Text(state.line, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        state.blocked?.let { Text("$it isn't on the list.", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }

        if (state.allowed.isNotEmpty()) {
            Text("You can still use", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), modifier = Modifier.fillMaxWidth()) {
                state.allowed.forEach { a ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(72.dp).padding(vertical = 4.dp).clickableRow { onLaunch(a.packageName) },
                    ) {
                        AppIcon(a.packageName, a.label, size = 48.dp)
                        Text(a.label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Button(onClick = onExtra, enabled = state.extraLeftMs > 0, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.extraLeftMs > 0) "Use extra time (${countdownText(state.extraLeftMs)} left)" else "No extra time left")
        }
        when {
            state.breakText != null -> Text(state.breakText, style = MaterialTheme.typography.bodyMedium)
            breakChoice -> {
                Text("A break starts at ${state.breakStarts}.", style = MaterialTheme.typography.bodyMedium)
                ChipChoice(screentime.core.BREAK_MINUTES, -1, { "$it min" }, { breakChoice = false; onBreak(it) })
            }
            else -> FilledTonalButton(onClick = { breakChoice = true }, modifier = Modifier.fillMaxWidth()) { Text("Take a break in 30 min") }
        }
        OutlinedButton(onClick = onHome, modifier = Modifier.fillMaxWidth()) { Text("Go home") }
    }
}

package screentime.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import screentime.app.Need
import screentime.core.Action
import screentime.core.Allowlist
import screentime.core.Settings

@Composable
fun SettingsScreen(
    settings: Settings,
    lists: List<Allowlist>,
    missing: List<Need>,
    waiting: Boolean,
    onSave: (Settings) -> Unit,
    onGrant: (Need) -> Unit,
    modifier: Modifier = Modifier,
) {
    var s by remember(settings) { mutableStateOf(settings) }
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (missing.isNotEmpty()) {
            Text("Permissions", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            missing.forEach { n ->
                Card {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(n.title + if (n.required) "" else " (optional)", style = MaterialTheme.typography.titleSmall)
                            Text(n.why, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = { onGrant(n) }) { Text("Allow") }
                    }
                }
            }
        }

        Text("When no rule applies", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ChipChoice(listOf(Action.OPEN, Action.LOCK), s.defaultAction, { if (it == Action.OPEN) "Everything open" else "Locked" }, {
            s = s.copy(defaultAction = it, defaultAllowlistId = s.defaultAllowlistId ?: lists.firstOrNull()?.id)
        })
        if (s.defaultAction == Action.LOCK) {
            Text("Allow only", style = MaterialTheme.typography.labelLarge)
            lists.forEach { l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = l.id == s.defaultAllowlistId, onClick = { s = s.copy(defaultAllowlistId = l.id) })
                    Text(l.name)
                }
            }
            Text("Open schedules and places, and breaks, still open everything.", style = MaterialTheme.typography.bodySmall)
        }

        Text("Extra time", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text("Minutes that get you past any lock. They count down only while a locked app is open.", style = MaterialTheme.typography.bodySmall)
        Stepper(s.extraMinutes, { s = s.copy(extraMinutes = it) }, min = 0, max = 60, step = 5, text = { "$it min" })
        Text("Refills to full this long after you first use it", style = MaterialTheme.typography.labelLarge)
        Stepper(s.rechargeHours, { s = s.copy(rechargeHours = it) }, min = 1, max = 24, text = { if (it == 1) "1 hour" else "$it hours" })

        LooseningNote()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { onSave(s) }, enabled = s != settings) { Text("Save") }
            if (s != settings) OutlinedButton(onClick = { s = settings }) { Text("Undo") }
        }
        if (waiting) Text("A change to these settings is waiting; it shows here as you saved it.", style = MaterialTheme.typography.bodySmall)
    }
}

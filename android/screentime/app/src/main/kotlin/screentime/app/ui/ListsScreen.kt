package screentime.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import screentime.app.data.AppEntry
import screentime.core.Allowlist

@Composable
fun ListsScreen(lists: List<Allowlist>, pendingKeys: Set<String>, onEdit: (String?) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Allowlists",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onEdit(null) }) { Text("Add") }
            }
        }
        if (lists.isEmpty()) item { Empty("A list is the apps you can still use while locked, e.g. Work: mail, calendar, docs.") }
        items(lists, key = { it.id }) { l ->
            ListItem(
                headlineContent = { Text(l.name) },
                supportingContent = {
                    Text(listOfNotNull(appsText(l.apps.size), "waiting".takeIf { "allowlist:${l.id}" in pendingKeys }).joinToString(" · "))
                },
                modifier = Modifier.clickableRow { onEdit(l.id) },
            )
        }
    }
}

/** Name and apps of a list. [inUse] names what uses it, which keeps it from being deleted. */
@Composable
fun ListEditor(
    list: Allowlist,
    apps: List<AppEntry>,
    isNew: Boolean,
    inUse: String?,
    onSave: (Allowlist) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var l by remember(list) { mutableStateOf(list) }
    var query by remember { mutableStateOf("") }
    val shown = apps.filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }
        .sortedByDescending { it.packageName in list.apps }
    LazyColumn(modifier) {
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(l.name, { l = l.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("${appsText(l.apps.size)} allowed. Adding apps takes effect half an hour after you save; removing them applies at once.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onSave(l.copy(name = l.name.trim())) }, enabled = l.name.isNotBlank()) { Text("Save") }
                    if (!isNew) OutlinedButton(onClick = onDelete, enabled = inUse == null) { Text("Delete") }
                }
                inUse?.let { Text("Used by $it, so it can't be deleted.", style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(query, { query = it }, label = { Text("Search apps") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        items(shown, key = { it.packageName }) { a ->
            val on = a.packageName in l.apps
            ListItem(
                leadingContent = { AppIcon(a.packageName, a.label) },
                headlineContent = { Text(a.label) },
                trailingContent = { Checkbox(checked = on, onCheckedChange = null) },
                modifier = Modifier.clickableRow { l = l.copy(apps = if (on) l.apps - a.packageName else l.apps + a.packageName) },
            )
        }
    }
}

/** "1 app", "3 apps". */
internal fun appsText(n: Int) = if (n == 1) "1 app" else "$n apps"

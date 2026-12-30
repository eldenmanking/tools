package screentime.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import screentime.core.Action
import screentime.core.Allowlist
import screentime.core.Place
import screentime.core.Schedule
import screentime.core.daysText
import screentime.core.spanText
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** Schedules and places, each with an on/off switch. */
@Composable
fun RulesScreen(
    schedules: List<Schedule>,
    places: List<Place>,
    lists: List<Allowlist>,
    placesNote: String?,
    pendingKeys: Set<String>,
    onToggleSchedule: (Schedule) -> Unit,
    onTogglePlace: (Place) -> Unit,
    onEditSchedule: (String?) -> Unit,
    onEditPlace: (String?) -> Unit,
    modifier: Modifier = Modifier,
    /** Why the places that exist aren't being watched right now, e.g. location accuracy is off. */
    placesError: String? = null,
) {
    fun listName(id: String?) = lists.firstOrNull { it.id == id }?.name ?: "no list"
    LazyColumn(modifier) {
        item { Header("Schedules") { TextButton(onClick = { onEditSchedule(null) }) { Text("Add") } } }
        if (schedules.isEmpty()) item { Empty("Lock or open apps at set times, e.g. work hours.") }
        items(schedules, key = { it.id }) { s ->
            ListItem(
                headlineContent = { Text(s.name) },
                supportingContent = {
                    Text(
                        listOfNotNull(
                            "${daysText(s.days)} ${spanText(s.start, s.end)}",
                            if (s.action == Action.LOCK) "Lock to ${listName(s.allowlistId)}" else "Open",
                            "waiting".takeIf { "schedule:${s.id}" in pendingKeys },
                        ).joinToString(" · "),
                    )
                },
                trailingContent = { Switch(checked = s.enabled, onCheckedChange = { onToggleSchedule(s.copy(enabled = it)) }) },
                modifier = Modifier.clickableRow { onEditSchedule(s.id) },
            )
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item {
            Header("Places") { TextButton(onClick = { onEditPlace(null) }, enabled = placesNote == null) { Text("Add") } }
        }
        placesNote?.let { item { Empty(it) } }
        if (placesNote == null) placesError?.let {
            item {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
        val named = places.filter { it.action != null }
        if (named.isEmpty() && placesNote == null) item { Empty("Lock or open apps while you're somewhere, e.g. the office.") }
        items(named, key = { it.id }) { p ->
            ListItem(
                headlineContent = { Text(p.name) },
                supportingContent = {
                    Text(
                        listOfNotNull(
                            "${p.radiusM} m",
                            if (p.action == Action.LOCK) "Lock to ${listName(p.allowlistId)}" else "Open",
                            "after ${p.graceMin} min",
                            "waiting".takeIf { "place:${p.id}" in pendingKeys },
                        ).joinToString(" · "),
                    )
                },
                trailingContent = { Switch(checked = p.enabled, onCheckedChange = { onTogglePlace(p.copy(enabled = it)) }) },
                modifier = Modifier.clickableRow { onEditPlace(p.id) },
            )
        }
    }
}

@Composable
private fun Header(title: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
internal fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

internal fun Modifier.clickableRow(onClick: () -> Unit) = clickable(onClick = onClick)

/** Lock or Open, and for a lock the list it allows. */
@Composable
private fun ActionAndList(action: Action, listId: String?, lists: List<Allowlist>, onAction: (Action) -> Unit, onList: (String) -> Unit) {
    ChipChoice(listOf(Action.LOCK, Action.OPEN), action, { if (it == Action.LOCK) "Lock" else "Open everything" }, onAction)
    if (action == Action.LOCK) {
        Text("Allow only", style = MaterialTheme.typography.labelLarge)
        if (lists.isEmpty()) Text("No lists yet: nothing will be allowed.", style = MaterialTheme.typography.bodySmall)
        lists.forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = l.id == listId, onClick = { onList(l.id) })
                Text(l.name)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleEditor(schedule: Schedule, lists: List<Allowlist>, isNew: Boolean, onSave: (Schedule) -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    var s by remember(schedule) { mutableStateOf(schedule) }
    var picking by remember { mutableStateOf<Boolean?>(null) } // true: start, false: end
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(s.name, { s = s.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Days", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..7).forEach { d ->
                FilterChip(
                    selected = d in s.days,
                    onClick = { s = s.copy(days = if (d in s.days) s.days - d else s.days + d) },
                    label = { Text(DayOfWeek.of(d).getDisplayName(TextStyle.SHORT, Locale.getDefault())) },
                )
            }
        }
        Text("Hours", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { picking = true }) { Text("From ${screentime.core.clockText(s.start)}") }
            OutlinedButton(onClick = { picking = false }) { Text("To ${screentime.core.clockText(s.end)}") }
        }
        Text(
            when {
                s.start == s.end -> "All day."
                s.end < s.start -> "Runs past midnight into the next day."
                else -> spanText(s.start, s.end)
            },
            style = MaterialTheme.typography.bodySmall,
        )
        ActionAndList(s.action, s.allowlistId, lists, { s = s.copy(action = it) }, { s = s.copy(allowlistId = it) })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("On", modifier = Modifier.weight(1f))
            Switch(checked = s.enabled, onCheckedChange = { s = s.copy(enabled = it) })
        }
        LooseningNote()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(s.copy(name = s.name.trim())) }, enabled = s.name.isNotBlank() && s.days.isNotEmpty()) { Text("Save") }
            if (!isNew) OutlinedButton(onClick = onDelete) { Text("Delete") }
        }
    }
    picking?.let { start ->
        TimeDialog(if (start) s.start else s.end, onDismiss = { picking = null }) {
            s = if (start) s.copy(start = it) else s.copy(end = it)
            picking = null
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(minute: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val state = rememberTimePickerState(initialHour = minute / 60 % 24, initialMinute = minute % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state) },
        confirmButton = { Button(onClick = { onPick(state.hour * 60 + state.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun LooseningNote() {
    Text(
        "Changes that loosen the rules take effect half an hour after you save them; stricter ones apply at once.",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
fun PlaceEditor(
    place: Place,
    lists: List<Allowlist>,
    isNew: Boolean,
    onHere: suspend () -> Pair<Double, Double>?,
    onSave: (Place) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var p by remember(place) { mutableStateOf(place) }
    var lat by remember(place) { mutableStateOf(if (isNew) "" else place.lat.toString()) }
    var lng by remember(place) { mutableStateOf(if (isNew) "" else place.lng.toString()) }
    var locating by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(p.name, { p = p.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Where", style = MaterialTheme.typography.labelLarge)
        OutlinedButton(
            onClick = {
                locating = true
                scope.launch {
                    val here = onHere()
                    locating = false
                    if (here == null) note = "Couldn't get your location." else {
                        lat = "%.6f".format(Locale.ROOT, here.first)
                        lng = "%.6f".format(Locale.ROOT, here.second)
                        note = null
                    }
                }
            },
            enabled = !locating,
        ) { Text(if (locating) "Finding you…" else "Use where I am now") }
        note?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            OutlinedTextField(lat, { lat = it }, label = { Text("Latitude") }, singleLine = true, keyboardOptions = number, modifier = Modifier.weight(1f))
            OutlinedTextField(lng, { lng = it }, label = { Text("Longitude") }, singleLine = true, keyboardOptions = number, modifier = Modifier.weight(1f))
        }
        Text("Radius: ${p.radiusM} m", style = MaterialTheme.typography.labelLarge)
        Slider(
            value = p.radiusM.toFloat(),
            onValueChange = { p = p.copy(radiusM = (it / 25).toInt() * 25) },
            valueRange = 50f..500f,
        )
        Text("Grace period", style = MaterialTheme.typography.labelLarge)
        Text("The rule starts once you've been there this long.", style = MaterialTheme.typography.bodySmall)
        Stepper(p.graceMin, { p = p.copy(graceMin = it) }, min = 0, max = 60, step = 5, text = { "$it min" })
        ActionAndList(p.action ?: Action.LOCK, p.allowlistId, lists, { p = p.copy(action = it) }, { p = p.copy(allowlistId = it) })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("On", modifier = Modifier.weight(1f))
            Switch(checked = p.enabled, onCheckedChange = { p = p.copy(enabled = it) })
        }
        LooseningNote()
        val la = lat.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
        val ln = lng.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(p.copy(name = p.name.trim(), lat = la!!, lng = ln!!)) }, enabled = p.name.isNotBlank() && la != null && ln != null) { Text("Save") }
            if (!isNew) OutlinedButton(onClick = onDelete) { Text("Delete") }
        }
    }
}

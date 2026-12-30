package screentime.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import screentime.core.Allowlist
import screentime.core.BREAK_DELAY_MS
import screentime.core.BREAK_MINUTES
import screentime.core.EDIT_DELAY_MS
import screentime.core.Gate
import screentime.core.LockLength
import screentime.core.Pending
import screentime.core.Session
import screentime.core.Snapshot
import screentime.core.changeText
import screentime.core.countdownText
import screentime.core.gateLine
import screentime.core.gateTitle
import screentime.core.whenText
import java.time.ZoneId

/** A pending edit as the Now screen lists it. */
data class PendingItem(val pending: Pending, val text: String, val at: String)

/** What the Now screen shows. */
data class NowState(
    val title: String,
    val line: String,
    val locked: Boolean,
    /** The running lock you started, with when it ends ("17:00", "you leave here") and whether you asked to end it. */
    val lock: Session? = null,
    val lockEnds: String? = null,
    val endRequested: Boolean = false,
    /** A break waiting or running, and "Starts at 14:30" or "Until 14:45". */
    val breakSession: Session? = null,
    val breakText: String? = null,
    val extraLeftMs: Long = 0,
    val extraInUse: Boolean = false,
    val rechargeText: String? = null,
    val pending: List<PendingItem> = emptyList(),
    val lists: List<Allowlist> = emptyList(),
    val canUntilLeave: Boolean = false,
    val now: Long = 0,
    val zone: ZoneId = ZoneId.systemDefault(),
)

fun nowState(s: Snapshot, now: Long, zone: ZoneId, canUntilLeave: Boolean): NowState {
    val e = s.evaluate(now, zone)
    val rules = s.rules(now)
    val lock = s.sessions.filter { it.kind == Session.Kind.LOCK && it.runs(now, s.presence) }.maxByOrNull { it.startsAt }
    val brk = s.sessions.filter { it.kind == Session.Kind.BREAK && !it.over(now, s.presence) }.minByOrNull { it.startsAt }
    val extraCovers = e.gate is Gate.Locked && s.extra.covers(rules.settings, now)
    return NowState(
        title = if (extraCovers) "Extra time" else gateTitle(e.gate),
        line = gateLine(e, now, zone),
        locked = e.gate is Gate.Locked && !extraCovers,
        lock = lock,
        lockEnds = lock?.endAt(s.presence)?.let { whenText(it, now, zone) } ?: lock?.let { "you leave here" },
        endRequested = lock?.endRequestedAt != null,
        breakSession = brk,
        breakText = brk?.let {
            if (it.startsAt > now) "Starts at ${whenText(it.startsAt, now, zone)}" else "Until ${whenText(it.endsAt!!, now, zone)}"
        },
        extraLeftMs = s.extra.remainingMs(rules.settings, now),
        extraInUse = s.extra.covers(rules.settings, now),
        rechargeText = s.extra.rechargesAt(rules.settings, now)?.let { "Refills at ${whenText(it, now, zone)}" },
        pending = s.waiting(now).map { PendingItem(it, changeText(it.change, rules), whenText(it.effectiveAt, now, zone)) },
        lists = rules.allowlists,
        canUntilLeave = canUntilLeave,
        now = now,
        zone = zone,
    )
}

@Composable
fun NowScreen(
    state: NowState,
    onLock: (Allowlist, LockLength) -> Unit,
    onBreak: (Int) -> Unit,
    onEndLock: (Session) -> Unit,
    onCancelBreak: (Session) -> Unit,
    onStopExtra: () -> Unit,
    onCancelPending: (Pending) -> Unit,
    modifier: Modifier = Modifier,
) {
    var lockDialog by remember { mutableStateOf(false) }
    var breakDialog by remember { mutableStateOf(false) }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (state.locked) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(state.title, style = MaterialTheme.typography.headlineMedium)
                Text(state.line, style = MaterialTheme.typography.bodyLarge)
            }
        }

        Section("Lock now") {
            val lock = state.lock
            if (lock != null) {
                Text(
                    if (state.endRequested) "Ends at ${state.lockEnds}, half an hour after you asked."
                    else "Locked until ${state.lockEnds}.",
                )
                if (!state.endRequested) {
                    OutlinedButton(onClick = { onEndLock(lock) }) { Text("End early (in 30 min)") }
                }
            } else {
                Text("Lock everything except one list, starting now.")
                Button(onClick = { lockDialog = true }, enabled = state.lists.isNotEmpty()) { Text("Lock now") }
                if (state.lists.isEmpty()) Text("Make a list first.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Section("Break") {
            val brk = state.breakSession
            if (brk != null) {
                Text(state.breakText.orEmpty())
                OutlinedButton(onClick = { onCancelBreak(brk) }) { Text(if (brk.startsAt > state.now) "Cancel" else "End break") }
            } else {
                Text("Open every app for a while. It starts half an hour after you ask.")
                Button(onClick = { breakDialog = true }) { Text("Take a break") }
            }
        }

        Section("Extra time") {
            Text(
                if (state.extraInUse) "In use: ${countdownText(state.extraLeftMs)} left."
                else "${countdownText(state.extraLeftMs)} left. When an app is locked, tap Use extra time on the screen that covers it.",
            )
            state.rechargeText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (state.extraInUse) OutlinedButton(onClick = onStopExtra) { Text("Stop using extra time") }
        }

        if (state.pending.isNotEmpty()) {
            Section("Waiting") {
                Text(
                    "Changes that loosen the rules take effect ${EDIT_DELAY_MS / 60_000} minutes after you make them.",
                    style = MaterialTheme.typography.bodySmall,
                )
                state.pending.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.text)
                            Text("At ${p.at}", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { onCancelPending(p.pending) }) { Text("Cancel") }
                    }
                }
            }
        }
    }

    if (lockDialog) LockDialog(state, onDismiss = { lockDialog = false }, onLock = { l, len -> lockDialog = false; onLock(l, len) })
    if (breakDialog) BreakDialog(state, onDismiss = { breakDialog = false }, onBreak = { breakDialog = false; onBreak(it) })
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
fun LockDialog(state: NowState, onDismiss: () -> Unit, onLock: (Allowlist, LockLength) -> Unit) {
    var list by remember { mutableStateOf(state.lists.first()) }
    var length by remember { mutableStateOf(LockLength.HOUR) }
    val lengths = LockLength.entries.filter { it != LockLength.UNTIL_I_LEAVE || state.canUntilLeave }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lock now") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Allow only", style = MaterialTheme.typography.labelLarge)
                state.lists.forEach { l ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = l == list, onClick = { list = l })
                        Text("${l.name} (${l.apps.size})")
                    }
                }
                Text("For", style = MaterialTheme.typography.labelLarge)
                ChipChoice(lengths, length, { it.label }, { length = it })
                Text("Ending it early takes half an hour.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = { onLock(list, length) }) { Text("Lock") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun BreakDialog(state: NowState, onDismiss: () -> Unit, onBreak: (Int) -> Unit) {
    var minutes by remember { mutableStateOf(BREAK_MINUTES[1]) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Take a break") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChipChoice(BREAK_MINUTES, minutes, { "$it min" }, { minutes = it })
                Text("Starts at ${whenText(state.now + BREAK_DELAY_MS, state.now, state.zone)}, in half an hour.")
            }
        },
        confirmButton = { Button(onClick = { onBreak(minutes) }) { Text("Start in 30 min") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

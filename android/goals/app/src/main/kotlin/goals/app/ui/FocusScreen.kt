package goals.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import goals.core.Breaks
import goals.core.FocusBlock
import goals.core.FocusView
import goals.core.MAX_FOCUS_BLOCKS
import goals.core.Window
import goals.core.focusErrors
import goals.core.windowText

/**
 * The focus editor's state: [draft] is the blocks so far, [saved] what it started from and
 * [inEffect] the blocks in effect today, to star what changes.
 */
class FocusUi(
    val draft: List<FocusBlock>,
    val saved: List<FocusBlock>,
    val inEffect: List<FocusBlock>,
    val saving: Boolean,
    val errors: List<String>,
    val notice: String?,
    val onOpen: (Int) -> Unit,
    val onAdd: () -> Unit,
    val onSave: () -> Unit,
)

/**
 * The Focus tab: blocks of time that lock apps whatever the workouts, each with its free periods
 * and breaks. With [ui] they can be opened, added and saved; without it [focus] shows read-only,
 * or [message] says why.
 */
@Composable
fun FocusScreen(focus: FocusView?, message: String?, onRetry: (() -> Unit)?, ui: FocusUi? = null) {
    TabPage("Focus.") {
        val blocks = ui?.draft ?: focus?.current
        if (blocks == null) {
            InkText(message ?: "Loading…")
            if (onRetry != null) InkButton("Try again", onRetry, Modifier.fillMaxWidth(), filled = false)
            return@TabPage
        }
        InkText("Apps are locked in a focus block, whatever your workouts, except in its free periods.", size = 20.sp)
        val starred = ui?.let { u -> blocks.filter { b -> b !in u.inEffect }.toSet() }.orEmpty()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (blocks.isEmpty()) InkNote("No focus blocks.")
            else InkList(
                modifier = Modifier.weight(1f, fill = false),
                rows = blocks.mapIndexed { i, b ->
                    @Composable {
                        Column(
                            Modifier.fillMaxWidth()
                                .then(if (ui != null) Modifier.clickable(interactionSource = null, indication = null, role = Role.Button) { ui.onOpen(i) } else Modifier)
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            InkText(starred(b.name.ifBlank { "(no name)" }, b in starred), size = 24.sp, bold = true)
                            InkText("${daysText(b.days)} · ${windowText(b.gated)}", size = 20.sp)
                            if (b.free.isNotEmpty()) InkText("Free ${b.free.mapNotNull(Window::parse).joinToString(", ", transform = ::windowText)}", size = 20.sp)
                            InkText(breaksLine(b.breaks ?: Breaks.DEFAULT), size = 20.sp, color = Ink.Gray)
                        }
                    }
                },
            )
            val removed = ui != null && ui.inEffect.any { o -> blocks.none { it.name.equals(o.name, true) } }
            if (starred.isNotEmpty() || removed) InkNote("* A change starts today, or tomorrow if its block starts within the hour")
            if (ui != null && blocks.size < MAX_FOCUS_BLOCKS) InkButton("Add focus block", ui.onAdd, Modifier.fillMaxWidth(), filled = false)
        }
        if (ui == null) {
            focus?.pending?.let { InkText("Changed blocks start ${dayHeader(it.from)}.", size = 20.sp, bold = true) }
            return@TabPage
        }
        val changed = ui.draft != ui.saved
        val problems = (if (changed) focusErrors(ui.draft) else emptyList()) + ui.errors
        if (problems.isNotEmpty()) InkError(problems.joinToString(" "))
        else if (ui.notice != null && !changed) InkNote(ui.notice, bold = true)
        val canSave = changed && problems.isEmpty() && !ui.saving
        InkButton(if (ui.saving) "Saving…" else "Save focus", { if (canSave) ui.onSave() }, Modifier.fillMaxWidth(), filled = canSave)
    }
}

/**
 * One focus block: its name, days, hours, free periods and breaks. Tapping the hours, a free
 * period ([onFree] with its index) or the breaks opens its page; [onFree] with null adds one.
 */
@Composable
fun FocusEditor(
    block: FocusBlock,
    onChange: (FocusBlock) -> Unit,
    onWindow: () -> Unit,
    onFree: (Int?) -> Unit,
    onBreaks: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
) {
    TabPage(title = null) {
        InkLabel("Block name")
        InkField(block.name, { onChange(block.copy(name = it)) })
        DayToggles(block.days) { onChange(block.copy(days = it)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            InkList(
                modifier = Modifier.weight(1f, fill = false),
                rows = listOf(
                    @Composable { InkRow("Locks apps", windowText(block.gated), onClick = onWindow, bold = true) },
                    @Composable { InkRow("Breaks", breaksText(block.breaks ?: Breaks.DEFAULT), onClick = onBreaks, bold = true) },
                ) + block.free.mapIndexed { i, f ->
                    @Composable {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f).clickable(interactionSource = null, indication = null, role = Role.Button) { onFree(i) }) {
                                InkText("Free ${Window.parse(f)?.let(::windowText) ?: f}", size = 22.sp, bold = true)
                            }
                            SmallButton("×") { onChange(block.copy(free = block.free.toMutableList().also { it.removeAt(i) })) }
                        }
                    }
                },
            )
            InkButton("Add free period", { onFree(null) }, Modifier.fillMaxWidth(), filled = false)
        }
        val problems = focusErrors(listOf(block))
        if (problems.isNotEmpty()) InkError(problems.joinToString(" "))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            InkButton("Delete", onDelete, Modifier.weight(1f), filled = false)
            InkButton("Done", onDone, Modifier.weight(1f))
        }
    }
}

/** Seven boxes, Sunday first; a filled box is a day the block runs. */
@Composable
private fun DayToggles(days: List<Int>, onChange: (List<Int>) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DAY_LETTERS.forEachIndexed { d, letter ->
            val on = d in days
            Box(
                Modifier.weight(1f).height(56.dp)
                    .then(if (on) Modifier.background(Ink.Black) else Modifier.border(Ink.Rule, Ink.Black))
                    .clickable(interactionSource = null, indication = null, role = Role.Checkbox) {
                        onChange(if (on) days - d else (days + d).sorted())
                    },
                contentAlignment = Alignment.Center,
            ) {
                InkText(letter, size = 22.sp, bold = true, color = if (on) Ink.White else Ink.Black)
            }
        }
    }
}

/** Choices for a break's length and how often one comes, in minutes. */
private val BREAK_MINUTES = listOf(0, 1, 2, 3, 5, 10, 15, 20, 30, 45, 60)
private val BREAK_EVERY = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 240)

/** Choosing breaks: how long one lasts (0: none) and how long from one starting to the next. */
@Composable
fun BreaksEditor(title: String, breaks: Breaks, onChange: (Breaks) -> Unit, onDone: () -> Unit) {
    fun step(list: List<Int>, v: Int, d: Int): Int {
        val i = list.indexOfFirst { it >= v }.let { if (it < 0) list.size - 1 else it }
        return list[(i + d).coerceIn(0, list.size - 1)]
    }
    val every: @Composable () -> Unit = {
        StepRow("Every", minutesText(breaks.every),
            { onChange(breaks.copy(every = maxOf(step(BREAK_EVERY, breaks.every, -1), BREAK_EVERY.first { it >= breaks.minutes }))) },
            { onChange(breaks.copy(every = step(BREAK_EVERY, breaks.every, 1))) })
    }
    TabPage(title) {
        InkText("While apps are locked, a break opens them for a while, then they lock again.", size = 20.sp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            InkList(
                rows = listOfNotNull<@Composable () -> Unit>(
                    @Composable {
                        StepRow("Lasts", minutesText(breaks.minutes),
                            { onChange(breaks.copy(minutes = step(BREAK_MINUTES, breaks.minutes, -1))) },
                            {
                                val m = step(BREAK_MINUTES, breaks.minutes, 1)
                                onChange(Breaks(m, maxOf(breaks.every, BREAK_EVERY.first { it >= m })))
                            })
                    },
                    every.takeIf { breaks.minutes > 0 },
                ),
            )
            InkNote(
                if (breaks.minutes == 0) "No breaks."
                else "Apps open for ${minutesText(breaks.minutes)} at a time, once every ${minutesText(breaks.every)}.",
            )
        }
        InkButton("Usual (2 min every hour)", { onChange(Breaks.DEFAULT) }, Modifier.fillMaxWidth(), filled = false)
        InkButton("Done", onDone, Modifier.fillMaxWidth())
    }
}

@Composable
private fun StepRow(label: String, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InkText(label, size = 22.sp, bold = true, modifier = Modifier.weight(1f))
        SmallButton("−", onLess)
        InkText(value, size = 26.sp, bold = true, align = TextAlign.Center, modifier = Modifier.width(120.dp))
        SmallButton("+", onMore)
    }
}

private val DAY_LETTERS = listOf("S", "M", "T", "W", "T", "F", "S")
private val DAY_NAMES = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

/** "Mon–Fri", "Every day", "Sat, Sun", "No days". Sunday is 0. */
fun daysText(days: List<Int>): String {
    val d = days.distinct().sorted()
    return when {
        d.isEmpty() -> "No days"
        d.size == 7 -> "Every day"
        d == listOf(1, 2, 3, 4, 5) -> "Mon–Fri"
        d == listOf(0, 6) -> "Sat, Sun"
        else -> d.joinToString(", ") { DAY_NAMES.getOrElse(it) { "?" } }
    }
}

/** "5 min", "1 hr", "1 hr 30 min". */
fun minutesText(m: Int): String = when {
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60} hr"
    else -> "${m / 60} hr ${m % 60} min"
}

/** "Breaks 5 min every 50 min", or "No breaks". */
fun breaksLine(b: Breaks): String = if (b.minutes <= 0) "No breaks" else "Breaks ${breaksText(b)}"

/** "2 min every 1 hr", or "none". */
fun breaksText(b: Breaks): String = if (b.minutes <= 0) "none" else "${minutesText(b.minutes)} every ${minutesText(b.every)}"

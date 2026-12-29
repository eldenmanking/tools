package screentime.app.ui

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import screentime.core.Action

/** Material 3 with the wallpaper's colours (dynamic colour), light or dark with the system. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = when {
        // Previews and screenshot tests have no wallpaper.
        LocalInspectionMode.current -> if (dark) darkColorScheme() else lightColorScheme()
        dark -> dynamicDarkColorScheme(LocalContext.current)
        else -> dynamicLightColorScheme(LocalContext.current)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** An installed app's icon, or its first letter where it can't be loaded (screenshot tests). */
@Composable
fun AppIcon(pkg: String, label: String, size: Dp = 40.dp) {
    val context = LocalContext.current
    val preview = LocalInspectionMode.current
    val icon by produceState<Drawable?>(null, pkg) {
        if (!preview) value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull() }
    }
    val d = icon
    if (d != null) {
        val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
        Image(d.toBitmap(px, px).asImageBitmap(), contentDescription = null, modifier = Modifier.size(size))
    } else {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(size)) {
            Box(contentAlignment = Alignment.Center) { Text(label.take(1).uppercase(), style = MaterialTheme.typography.titleMedium) }
        }
    }
}

/** Single choice from [options], as a row of chips. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun <T> ChipChoice(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}

/** A number with − and + buttons, between [min] and [max] in steps of [step]. */
@Composable
fun Stepper(value: Int, onChange: (Int) -> Unit, min: Int, max: Int, step: Int = 1, text: (Int) -> String = { "$it" }) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedIconButton(onClick = { onChange((value - step).coerceAtLeast(min)) }, enabled = value > min) { Text("−") }
        Text(text(value), style = MaterialTheme.typography.titleMedium)
        OutlinedIconButton(onClick = { onChange((value + step).coerceAtMost(max)) }, enabled = value < max) { Text("+") }
    }
}

fun actionText(a: Action?): String = when (a) {
    Action.LOCK -> "Lock"
    Action.OPEN -> "Open"
    null -> "Marker"
}

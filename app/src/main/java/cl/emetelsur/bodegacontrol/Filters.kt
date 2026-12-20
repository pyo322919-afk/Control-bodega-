package cl.emetelsur.bodegacontrol

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Calendar

/** Rango de fecha y hora. Un extremo en null significa "sin límite". */
data class TimeRange(val from: Long? = null, val to: Long? = null) {
    val isActive: Boolean get() = from != null || to != null

    fun contains(t: Long): Boolean = (from == null || t >= from) && (to == null || t <= to)
}

private val TimeRangeSaver = listSaver<TimeRange, Long>(
    save = { listOf(it.from ?: -1L, it.to ?: -1L) },
    restore = { TimeRange(it[0].takeIf { v -> v >= 0 }, it[1].takeIf { v -> v >= 0 }) }
)

/** Rango que sobrevive a girar la pantalla. */
@Composable
internal fun rememberTimeRange(): MutableState<TimeRange> =
    rememberSaveable(stateSaver = TimeRangeSaver) { mutableStateOf(TimeRange()) }

private fun startOfToday(): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private const val DAY_MS = 24L * 60 * 60 * 1000

/** Abre el selector de fecha y luego el de hora (formato 24 h). */
internal fun pickDateTime(ctx: Context, initial: Long?, endOfDay: Boolean, onPicked: (Long) -> Unit) {
    val base = Calendar.getInstance().apply { if (initial != null) timeInMillis = initial }
    val hour = if (initial != null) base.get(Calendar.HOUR_OF_DAY) else if (endOfDay) 23 else 0
    val minute = if (initial != null) base.get(Calendar.MINUTE) else if (endOfDay) 59 else 0
    DatePickerDialog(
        ctx,
        { _, y, m, d ->
            TimePickerDialog(
                ctx,
                { _, h, min ->
                    val picked = Calendar.getInstance().apply {
                        set(y, m, d, h, min, if (endOfDay) 59 else 0)
                        set(Calendar.MILLISECOND, if (endOfDay) 999 else 0)
                    }
                    onPicked(picked.timeInMillis)
                },
                hour, minute, true
            ).show()
        },
        base.get(Calendar.YEAR), base.get(Calendar.MONTH), base.get(Calendar.DAY_OF_MONTH)
    ).show()
}

/** Filtro por fecha y hora: atajos (Todo, Hoy, 7 días, 30 días) y límites "Desde" / "Hasta". */
@Composable
internal fun TimeRangeFilter(range: TimeRange, onChange: (TimeRange) -> Unit) {
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = !range.isActive, onClick = { onChange(TimeRange()) },
                    label = { Text("Todas las fechas") }
                )
            }
            item {
                FilterChip(
                    selected = false, onClick = { onChange(TimeRange(startOfToday(), null)) },
                    label = { Text("Hoy") }
                )
            }
            item {
                FilterChip(
                    selected = false,
                    onClick = { onChange(TimeRange(System.currentTimeMillis() - 7 * DAY_MS, null)) },
                    label = { Text("7 días") }
                )
            }
            item {
                FilterChip(
                    selected = false,
                    onClick = { onChange(TimeRange(System.currentTimeMillis() - 30 * DAY_MS, null)) },
                    label = { Text("30 días") }
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { pickDateTime(ctx, range.from, endOfDay = false) { onChange(range.copy(from = it)) } },
                modifier = Modifier.weight(1f)
            ) { Text(range.from?.let { "Desde: ${formatTime(it)}" } ?: "Desde: sin límite") }
            OutlinedButton(
                onClick = { pickDateTime(ctx, range.to, endOfDay = true) { onChange(range.copy(to = it)) } },
                modifier = Modifier.weight(1f)
            ) { Text(range.to?.let { "Hasta: ${formatTime(it)}" } ?: "Hasta: sin límite") }
        }
    }
}

/** Fila de chips para elegir una opción entre varias. */
@Composable
internal fun <T> OptionChips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options) { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

package cl.emetelsur.bodegacontrol

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private const val DAY = 24L * 60 * 60 * 1000

private fun dayStart(offsetDays: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_MONTH, -offsetDays)
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** Una barra horizontal proporcional a [value] respecto de [max]. */
@Composable
private fun BarRow(label: String, value: Int, max: Int, color: Color) {
    val fraction = if (max <= 0) 0f else (value.toFloat() / max).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(value.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(color)
            )
        }
    }
}

@Composable
private fun Kpi(title: String, value: String, modifier: Modifier = Modifier, alert: Boolean = false) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = if (alert) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(title, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private data class DayTotals(val label: String, val entered: Int, val withdrawn: Int)

/**
 * Panel con estadísticas y gráficos de las compañías, e informes en PDF o Excel.
 * [onReport] recibe: ¿todas las compañías?, período y ¿Excel? (si no, PDF).
 */
@Composable
internal fun DashboardTab(
    companies: List<Company>,
    stock: List<MaterialItem>,
    movements: List<Movement>,
    currentCompany: String,
    onReport: (Boolean, ReportPeriod, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var chartCompany by rememberSaveable { mutableStateOf("Todas") }
    var allCompanies by rememberSaveable { mutableStateOf(false) }
    var periodName by rememberSaveable { mutableStateOf(ReportPeriod.TODAY.name) }
    val period = ReportPeriod.valueOf(periodName)

    val now = System.currentTimeMillis()
    val since30 = now - 30 * DAY
    val todayStart = dayStart(0)
    val totalUnits = stock.sumOf { it.qty }
    val breaks = stock.count { it.needsAlert }
    val movesToday = movements.count { it.time >= todayStart }
    val moves30 = movements.filter { it.time >= since30 }

    val maxUnits = companies.maxOfOrNull { c -> stock.filter { it.company == c.name }.sumOf { it.qty } } ?: 0
    val warehouses = stock.map { it.warehouse }.distinct().sorted()
    val maxWh = warehouses.maxOfOrNull { w -> stock.filter { it.warehouse == w }.sumOf { it.qty } } ?: 0

    val chartMoves = if (chartCompany == "Todas") movements else movements.filter { it.company == chartCompany }
    val dayFmt = SimpleDateFormat("EEE d", Locale.getDefault())
    val days = (6 downTo 0).map { off ->
        val from = dayStart(off)
        val to = from + DAY
        val mv = chartMoves.filter { it.time in from until to }
        DayTotals(dayFmt.format(from), mv.sumOf { it.entered }, mv.sumOf { it.withdrawn })
    }
    val maxDay = maxOf(1, days.maxOf { maxOf(it.entered, it.withdrawn) })

    val topOut = chartMoves.filter { it.time >= since30 && it.withdrawn > 0 }
        .groupBy { it.company to it.code }
        .map { (key, list) -> Triple(list.first().name, key.first, list.sumOf { it.withdrawn }) }
        .sortedByDescending { it.third }
        .take(5)

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Kpi("Unidades en stock", totalUnits.toString(), Modifier.weight(1f))
                    Kpi("Materiales", stock.size.toString(), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Kpi("En quiebre", breaks.toString(), Modifier.weight(1f), alert = breaks > 0)
                    Kpi("Movimientos hoy", movesToday.toString(), Modifier.weight(1f))
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Existencias por compañía", style = MaterialTheme.typography.titleMedium)
                    companies.forEach { c ->
                        BarRow(
                            c.name, stock.filter { it.company == c.name }.sumOf { it.qty },
                            maxUnits, Color(c.color)
                        )
                    }
                }
            }
        }
        if (warehouses.size > 1) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Existencias por bodega", style = MaterialTheme.typography.titleMedium)
                        warehouses.forEach { w ->
                            BarRow(
                                w, stock.filter { it.warehouse == w }.sumOf { it.qty },
                                maxWh, MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Comparación (últimos 30 días)", style = MaterialTheme.typography.titleMedium)
                    companies.forEach { c ->
                        val its = stock.filter { it.company == c.name }
                        val mv = moves30.filter { it.company == c.name }
                        Text(c.name, style = MaterialTheme.typography.titleSmall, color = Color(c.color))
                        Text(
                            "${its.size} materiales · ${its.sumOf { it.qty }} unidades · " +
                                    "${its.count { it.needsAlert }} en quiebre",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "Ingresos ${mv.sumOf { it.entered }} · Rebajas ${mv.sumOf { it.withdrawn }} · " +
                                    "Traslados ${mv.count { it.kindLabel == "Traslado" }}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Movimientos de los últimos 7 días", style = MaterialTheme.typography.titleMedium)
                    OptionChips(
                        options = listOf("Todas" to "Todas") + companies.map { it.name to it.name },
                        selected = chartCompany,
                        onSelect = { chartCompany = it }
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        days.forEach { d ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.Bottom
                                ) {
                                    Box(
                                        Modifier
                                            .width(10.dp)
                                            .height((100f * d.entered / maxDay).dp)
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                    Box(
                                        Modifier
                                            .width(10.dp)
                                            .height((100f * d.withdrawn / maxDay).dp)
                                            .background(MaterialTheme.colorScheme.error)
                                    )
                                }
                                Text(d.label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            "■ Ingresos ${days.sumOf { it.entered }}",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "■ Rebajas ${days.sumOf { it.withdrawn }}",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Más retirados (30 días)", style = MaterialTheme.typography.titleMedium)
                    if (topOut.isEmpty()) Text("Sin salidas en el período.", style = MaterialTheme.typography.bodySmall)
                    topOut.forEachIndexed { i, (name, company, qty) ->
                        Text("${i + 1}. $name · $company · $qty u.")
                    }
                }
            }
        }
        item {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Informes", style = MaterialTheme.typography.titleMedium)
                    Text("Compañía", style = MaterialTheme.typography.labelLarge)
                    OptionChips(
                        options = listOf(false to currentCompany, true to "Todas las compañías"),
                        selected = allCompanies,
                        onSelect = { allCompanies = it }
                    )
                    Text("Período", style = MaterialTheme.typography.labelLarge)
                    OptionChips(
                        options = ReportPeriod.values().map { it.name to it.label },
                        selected = periodName,
                        onSelect = { periodName = it }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onReport(allCompanies, period, false) }, modifier = Modifier.weight(1f)) {
                            Text("Informe PDF")
                        }
                        OutlinedButton(
                            onClick = { onReport(allCompanies, period, true) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Informe Excel") }
                    }
                    Text(
                        "Incluye resumen por compañía, quiebres y todos los movimientos del período.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

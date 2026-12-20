package cl.emetelsur.bodegacontrol

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

// ================================================================ Menú "Más"

internal data class MoreEntry(val id: Int, val icon: String, val title: String, val desc: String, val badge: Int = 0)

@Composable
internal fun MoreTab(entries: List<MoreEntry>, onOpen: (Int) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Text("Más opciones", style = MaterialTheme.typography.titleMedium) }
        items(entries, key = { it.id }) { e ->
            Card(modifier = Modifier.fillMaxWidth().clickable { onOpen(e.id) }) {
                Row(
                    Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(e.icon, style = MaterialTheme.typography.headlineSmall)
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(e.desc, style = MaterialTheme.typography.bodySmall)
                    }
                    if (e.badge > 0) Badge { Text(e.badge.toString()) }
                }
            }
        }
    }
}

// ================================================================ Cálculos del panel

private fun dayStart(offsetDays: Int): Long {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, 0)
    c.set(Calendar.MINUTE, 0)
    c.set(Calendar.SECOND, 0)
    c.set(Calendar.MILLISECOND, 0)
    c.add(Calendar.DAY_OF_YEAR, offsetDays)
    return c.timeInMillis
}

private class DayBar(val label: String, val entered: Int, val withdrawn: Int)

private fun lastDays(movements: List<Movement>, n: Int): List<DayBar> {
    val fmt = SimpleDateFormat("EEE", Locale.getDefault())
    return (n - 1 downTo 0).map { back ->
        val from = dayStart(-back)
        val to = dayStart(-back + 1)
        val day = movements.filter { it.time in from until to }
        DayBar(
            fmt.format(java.util.Date(from)).take(2).replaceFirstChar { it.uppercase() },
            day.sumOf { it.entered }, day.sumOf { it.withdrawn }
        )
    }
}

private fun key(company: String, code: String) = "$company|${code.lowercase()}"

// ================================================================ Panel

@Composable
internal fun DashboardTab(
    companies: List<Company>,
    stock: List<MaterialItem>,
    movements: List<Movement>,
    onOpenCompany: (String) -> Unit,
    onOpenBreaks: () -> Unit,
    modifier: Modifier = Modifier
) {
    val now = System.currentTimeMillis()
    val today0 = dayStart(0)
    val units = stock.sumOf { it.qty }
    val breaks = stock.filter { it.needsAlert }
    val todayMoves = movements.count { it.time >= today0 }
    val days = lastDays(movements, 7)
    val maxDay = maxOf(days.maxOfOrNull { maxOf(it.entered, it.withdrawn) } ?: 0, 1)

    val since30 = dayStart(-29)
    val recent = movements.filter { it.time >= since30 }
    val topMoved = recent.groupBy { key(it.company, it.code) }
        .map { (_, list) ->
            val last = list.maxByOrNull { it.time }!!
            Triple(last.name, last.company, list.sumOf { it.entered + it.withdrawn })
        }
        .filter { it.third > 0 }
        .sortedByDescending { it.third }
        .take(5)

    // Consumo diario promedio (retiros de los últimos 30 días) y días que alcanzaría el stock.
    val consumption = recent.groupBy { key(it.company, it.code) }.mapValues { (_, l) -> l.sumOf { it.withdrawn } / 30.0 }
    val atRisk = stock.filter { it.qty > 0 && (consumption[key(it.company, it.code)] ?: 0.0) > 0.0 }
        .map { it to it.qty / consumption.getValue(key(it.company, it.code)) }
        .filter { it.second <= 15.0 }
        .sortedBy { it.second }
        .take(5)

    // Materiales con stock sin movimiento en 60 días (solo si se conoce su último movimiento).
    val lastMove = movements.groupBy { key(it.company, it.code) }.mapValues { (_, l) -> l.maxOf { it.time } }
    val idle = stock.filter { it.qty > 0 }
        .map { it to maxOf(it.activity, lastMove[key(it.company, it.code)] ?: 0L) }
        .filter { it.second > 0L && it.second < now - 60L * 24 * 60 * 60 * 1000 }
        .sortedBy { it.second }
        .take(5)

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Panel general", style = MaterialTheme.typography.titleLarge)
            Text("Actualizado: ${formatTime(now)}", style = MaterialTheme.typography.bodySmall)
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Metric("Unidades en stock", units.toString(), Modifier.weight(1f))
                    Metric("Materiales", stock.size.toString(), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Metric(
                        "En quiebre", breaks.size.toString(), Modifier.weight(1f),
                        alert = breaks.isNotEmpty(), onClick = onOpenBreaks
                    )
                    Metric("Movimientos hoy", todayMoves.toString(), Modifier.weight(1f))
                }
            }
        }

        item { Text("Compañías", style = MaterialTheme.typography.titleMedium) }
        items(companies, key = { it.name }) { c ->
            val list = stock.filter { it.company == c.name }
            val low = list.count { it.needsAlert }
            val moves7 = movements.count { it.company == c.name && it.time >= dayStart(-6) }
            Card(modifier = Modifier.fillMaxWidth().clickable { onOpenCompany(c.name) }) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(Modifier.size(14.dp).background(Color(c.color), CircleShape))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "${list.sumOf { it.qty }} unidades · ${list.size} materiales · $moves7 mov. en 7 días",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (low > 0) Badge { Text("$low") }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ingresos y retiros · últimos 7 días", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Legend(MaterialTheme.colorScheme.primary, "Ingresos ${days.sumOf { it.entered }}")
                        Legend(MaterialTheme.colorScheme.tertiary, "Retiros ${days.sumOf { it.withdrawn }}")
                    }
                    Row(
                        Modifier.fillMaxWidth().height(150.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        days.forEach { d ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.height(120.dp)) {
                                    Bar(d.entered, maxDay, MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(3.dp))
                                    Bar(d.withdrawn, maxDay, MaterialTheme.colorScheme.tertiary)
                                }
                                Text(d.label, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Stock por compañía", style = MaterialTheme.typography.titleSmall)
                    val perCompany = companies.map { c -> c to stock.filter { it.company == c.name }.sumOf { it.qty } }
                    val maxC = maxOf(perCompany.maxOfOrNull { it.second } ?: 0, 1)
                    perCompany.forEach { (c, qty) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                c.name, modifier = Modifier.width(96.dp), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall
                            )
                            Box(Modifier.weight(1f)) {
                                Box(
                                    Modifier.fillMaxWidth(qty.toFloat() / maxC).height(16.dp)
                                        .background(Color(c.color), RoundedCornerShape(4.dp))
                                )
                            }
                            Text("  $qty", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item {
            Section("Más movidos · últimos 30 días", topMoved.isEmpty(), "Aún no hay movimientos.") {
                topMoved.forEach { (name, company, total) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("$name · $company", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("$total u.", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item {
            Section("Riesgo de quiebre próximo", atRisk.isEmpty(), "Ningún material se agotaría en los próximos 15 días según su consumo.") {
                atRisk.forEach { (m, d) ->
                    Text("${m.name} (${m.company}): quedan ${m.qty}, alcanza ~${maxOf(d.toInt(), 1)} día(s)")
                }
            }
        }
        item {
            Section("Con stock y sin movimiento hace más de 60 días", idle.isEmpty(), "Sin materiales detenidos.") {
                idle.forEach { (m, t) ->
                    Text("${m.name} (${m.company}): ${m.qty} u. · último movimiento ${formatTime(t)}")
                }
            }
        }
        if (breaks.isNotEmpty()) {
            item {
                Section("Quiebre de stock", false, "") {
                    breaks.take(8).forEach { m ->
                        Text(
                            "${m.name} (${m.company}): ${if (m.qty == 0) "sin stock" else "${m.qty} de mín. ${m.minQty}"}",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (breaks.size > 8) Text("… y ${breaks.size - 8} más", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Metric(
    label: String, value: String, modifier: Modifier, alert: Boolean = false, onClick: (() -> Unit)? = null
) {
    Card(
        modifier = modifier.let { if (onClick != null) it.clickable { onClick() } else it },
        colors = CardDefaults.cardColors(
            containerColor = if (alert) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text("  $text", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Bar(value: Int, max: Int, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
        if (value > 0) Text(value.toString(), style = MaterialTheme.typography.labelSmall)
        Box(Modifier.width(14.dp).height((90f * value / max).dp).background(color, RoundedCornerShape(3.dp)))
    }
}

@Composable
private fun Section(title: String, empty: Boolean, emptyText: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (empty) Text(emptyText, style = MaterialTheme.typography.bodySmall) else content()
        }
    }
}

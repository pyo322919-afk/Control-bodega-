package cl.emetelsur.bodegacontrol

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Series que aparecen más de una vez en el inventario (misma compañía o distintas).
 * La clave es la serie en mayúsculas; el valor, los materiales que la tienen.
 */
internal fun duplicateSerials(stock: List<MaterialItem>): Map<String, List<MaterialItem>> =
    stock.flatMap { item -> parseSerials(item.serials).map { it.uppercase() to item } }
        .groupBy({ it.first }, { it.second })
        .filter { it.value.size > 1 }

private fun hasSerial(serials: String, serial: String): Boolean =
    parseSerials(serials).any { it.equals(serial, ignoreCase = true) }

/**
 * Seguimiento individual por serie: dónde está hoy, y su historial (ingreso, retiros, ajustes)
 * con fecha, hora y responsable. [movements] y [stock] son los de la compañía elegida;
 * [allStock] es todo el inventario y sirve para detectar series duplicadas.
 */
internal fun LazyListScope.serialTraceItems(
    movements: List<Movement>,
    stock: List<MaterialItem>,
    allStock: List<MaterialItem>,
    query: String,
    onQuery: (String) -> Unit
) {
    val dups = duplicateSerials(allStock)
    val q = query.trim()
    val known = (movements.flatMap { parseSerials(it.serials) } + stock.flatMap { parseSerials(it.serials) })
        .groupBy { it.uppercase() }
        .map { it.value.first() }
    val matches = if (q.isEmpty()) emptyList()
    else known.filter { it.contains(q, ignoreCase = true) }.sortedBy { it.uppercase() }

    item {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(Modifier.padding(12.dp)) {
                Text("Trazabilidad por serie", style = MaterialTheme.typography.titleMedium)
                Text("Series conocidas: ${known.size}  ·  Duplicadas: ${dups.size}")
                Text(
                    "Busca o escanea una serie para ver dónde está y todo lo que le ha pasado.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
    if (dups.isNotEmpty()) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Series duplicadas",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    dups.entries.sortedBy { it.key }.take(20).forEach { (serial, owners) ->
                        Text(
                            "$serial: " + owners.joinToString(" y ") { "${it.name} (${it.company})" },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (dups.size > 20) Text("… y ${dups.size - 20} más", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    item {
        val ctx = LocalContext.current
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = query, onValueChange = onQuery,
                label = { Text("Número de serie") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = { scanQr(ctx, onResult = { onQuery(it.trim()) }, onError = {}) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Escanear serie") }
        }
    }
    if (q.isNotEmpty() && matches.isEmpty()) {
        item { Text("No hay ninguna serie que coincida.") }
    }
    items(matches.take(30)) { serial ->
        val holder = stock.firstOrNull { hasSerial(it.serials, serial) }
        val history = movements.filter { hasSerial(it.serials, serial) }.sortedBy { it.time }
        val isDup = serial.uppercase() in dups
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = if (isDup) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            else CardDefaults.cardColors()
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(serial, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (holder != null) {
                        "En bodega: ${holder.name} (${holder.code}) · ${holder.warehouse}" +
                                if (holder.location.isNotBlank()) " · ${holder.location}" else ""
                    }
                    else "Ya no está en la bodega"
                )
                if (isDup) {
                    Text("¡Serie duplicada en el inventario!", color = MaterialTheme.colorScheme.error)
                }
                if (history.isEmpty()) {
                    Text("Sin movimientos registrados.", style = MaterialTheme.typography.bodySmall)
                }
                history.forEach { m ->
                    val who = if (m.person.isBlank()) "" else {
                        when (m.kindLabel) {
                            "Ingreso" -> " · recibido por "
                            "Traslado" -> " · responsable "
                            else -> " · entregado a "
                        } + m.person
                    }
                    Text(
                        "${formatTime(m.time)} · ${m.kindLabel}$who" +
                                (if (m.reason.isNotBlank()) " · ${m.reason}" else "") +
                                (if (m.receipt.isNotBlank()) " · ${m.receipt}" else "") +
                                if (m.note.isNotBlank()) " · ${m.note}" else "",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

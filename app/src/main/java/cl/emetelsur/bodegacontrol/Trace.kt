package cl.emetelsur.bodegacontrol

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// ================================================================ Tipos de evento

internal const val K_IN = "INGRESO"
internal const val K_OUT = "RETIRO"
internal const val K_ADJ = "AJUSTE"
internal const val K_MOVE = "TRASLADO"
internal const val K_EDIT = "EDICION"
internal const val K_DEL = "ELIMINACION"
internal const val K_COUNT = "CONTEO"

/** Los movimientos guardados antes de la trazabilidad no tienen tipo: se deduce de las cantidades. */
internal fun kindOf(m: Movement): String = when {
    m.kind.isNotBlank() -> m.kind
    m.entered > 0 -> K_IN
    m.withdrawn > 0 -> K_OUT
    else -> K_EDIT
}

internal fun kindLabel(kind: String): String = when (kind) {
    K_IN -> "Ingreso"
    K_OUT -> "Retiro"
    K_ADJ -> "Ajuste de cantidad"
    K_MOVE -> "Traslado"
    K_EDIT -> "Cambio de datos"
    K_DEL -> "Eliminado"
    K_COUNT -> "Inventario físico"
    else -> "Movimiento"
}

private fun personLabel(kind: String): String = when (kind) {
    K_IN -> "Recibido por"
    K_OUT -> "Retirado por"
    K_MOVE -> "Traslado hecho por"
    else -> "Responsable"
}

/** Resume qué cambió entre dos versiones del mismo material. Vacío si no hay diferencias. */
internal fun describeChanges(old: MaterialItem, new: MaterialItem): String {
    fun dash(s: String) = s.ifBlank { "-" }
    val c = mutableListOf<String>()
    if (old.name != new.name) c += "Descripción: \"${old.name}\" → \"${new.name}\""
    if (old.code != new.code) c += "Código: ${old.code} → ${new.code}"
    if (old.qty != new.qty) c += "Cantidad: ${old.qty} → ${new.qty}"
    if (old.minQty != new.minQty) c += "Mínimo: ${old.minQty} → ${new.minQty}"
    if (old.location != new.location) c += "Ubicación: ${dash(old.location)} → ${dash(new.location)}"
    if (old.serials != new.serials) c += "Series modificadas"
    if (old.photo != new.photo) c += if (new.photo == null) "Foto quitada" else "Foto cambiada"
    return c.joinToString("; ")
}

// ================================================================ Tarjeta de un evento

@Composable
internal fun MovementCard(m: Movement) {
    val kind = kindOf(m)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "${formatTime(m.time)} · ${kindLabel(kind)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(m.name, style = MaterialTheme.typography.titleSmall)
            Text("Código: ${m.code}")
            if (m.serials.isNotBlank()) Text("Serie(s): ${m.serials}")
            if (m.entered > 0 || m.withdrawn > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Ingresada: ${m.entered}")
                    Text("Rebajada: ${m.withdrawn}")
                }
            }
            Text("Stock total: ${m.stockAfter}", fontWeight = FontWeight.Bold)
            if (m.person.isNotBlank()) Text("${personLabel(kind)}: ${m.person}")
            if (m.deliveredTo.isNotBlank()) Text("Entregado a: ${m.deliveredTo}")
            if (m.warehouse.isNotBlank()) {
                Text(if (kind == K_MOVE) "Bodega destino: ${m.warehouse}" else "Bodega: ${m.warehouse}")
            }
            if (m.note.isNotBlank()) Text(m.note, style = MaterialTheme.typography.bodySmall)
            if (m.user.isNotBlank()) {
                Text("Registrado por: ${m.user}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ================================================================ Historial de un material

@Composable
internal fun HistoryDialog(item: MaterialItem, history: List<Movement>, onDismiss: () -> Unit) {
    val asc = history.sortedBy { it.time }
    val first = asc.firstOrNull { kindOf(it) == K_IN }
    val lastOut = asc.lastOrNull { kindOf(it) == K_OUT }
    val lastMove = asc.lastOrNull { kindOf(it) == K_MOVE }
    val bodegas = (asc.map { it.warehouse }.filter { it.isNotBlank() } + item.warehouse).distinct()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Historial · ${item.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Código: ${item.code} · Stock actual: ${item.qty}")
                Text("Bodega actual: ${item.warehouse}", fontWeight = FontWeight.Bold)
                if (bodegas.size > 1) Text("Ha estado en: ${bodegas.joinToString(", ")}")
                if (first != null) {
                    Text(
                        "Ingresó: ${formatTime(first.time)}" +
                                if (first.person.isNotBlank()) " · recibido por ${first.person}" else ""
                    )
                } else if (item.addedAt > 0L) {
                    Text("Ingresó: ${formatTime(item.addedAt)}")
                }
                lastOut?.let {
                    Text(
                        "Último retiro: ${formatTime(it.time)}" +
                                (if (it.person.isNotBlank()) " · retirado por ${it.person}" else "") +
                                (if (it.deliveredTo.isNotBlank()) " · entregado a ${it.deliveredTo}" else "")
                    )
                }
                lastMove?.let { Text("Último traslado: ${formatTime(it.time)} · ${it.note}") }
                HorizontalDivider()
                if (asc.isEmpty()) Text("Este material aún no tiene eventos registrados.")
                asc.reversed().forEach { MovementCard(it) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } }
    )
}

// ================================================================ Traslado entre bodegas

@Composable
internal fun TransferDialog(
    item: MaterialItem,
    warehouses: List<String>,
    onConfirm: (destination: String, person: String) -> Unit,
    onDismiss: () -> Unit
) {
    var dest by remember { mutableStateOf("") }
    var person by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val others = warehouses.filter { !it.equals(item.warehouse, ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trasladar material") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("${item.name} (${item.code}) · ${item.qty} unidades")
                Text("Bodega actual: ${item.warehouse}")
                Text("Se traslada el material completo.", style = MaterialTheme.typography.bodySmall)
                if (others.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(others) { w ->
                            FilterChip(
                                selected = dest.equals(w, ignoreCase = true),
                                onClick = { dest = w; error = null },
                                label = { Text(w) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = dest, onValueChange = { dest = it; error = null },
                    label = { Text("Bodega de destino") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = person, onValueChange = { person = it },
                    label = { Text("Quién realiza el traslado (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val d = dest.trim()
                when {
                    d.isEmpty() -> error = "Indica la bodega de destino."
                    d.equals(item.warehouse, ignoreCase = true) -> error = "El material ya está en esa bodega."
                    else -> onConfirm(d, person.trim())
                }
            }) { Text("Trasladar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

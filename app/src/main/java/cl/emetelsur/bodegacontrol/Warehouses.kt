package cl.emetelsur.bodegacontrol

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/**
 * Crear, renombrar y eliminar bodegas. Los callbacks devuelven un mensaje de error,
 * o null si la operación se hizo.
 */
@Composable
internal fun WarehousesDialog(
    warehouses: List<String>,
    stock: List<MaterialItem>,
    onAdd: (String) -> String?,
    onRename: (String, String) -> String?,
    onDelete: (String) -> String?,
    onDismiss: () -> Unit
) {
    var newName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bodegas") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                warehouses.forEach { w ->
                    if (renaming == w) {
                        OutlinedTextField(
                            value = renameText, onValueChange = { renameText = it },
                            label = { Text("Nuevo nombre") },
                            singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        Row {
                            TextButton(onClick = {
                                val e = onRename(w, renameText.trim())
                                error = e
                                if (e == null) renaming = null
                            }) { Text("Guardar") }
                            TextButton(onClick = { renaming = null }) { Text("Cancelar") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(w, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${stock.count { it.warehouse == w }} materiales",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            TextButton(onClick = { renaming = w; renameText = w; error = null }) {
                                Text("Renombrar")
                            }
                            TextButton(onClick = { error = onDelete(w) }) { Text("Eliminar") }
                        }
                    }
                }
                HorizontalDivider()
                OutlinedTextField(
                    value = newName, onValueChange = { newName = it },
                    label = { Text("Nueva bodega") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = {
                    val e = onAdd(newName.trim())
                    error = e
                    if (e == null) newName = ""
                }) { Text("Agregar bodega") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text(
                    "Cada bodega lleva su propio stock. En cada material puedes anotar el pasillo y la " +
                            "estantería, y trasladar unidades de una bodega a otra.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } }
    )
}

/** Datos de un traslado ya validados. */
internal data class TransferInfo(
    val warehouse: String,
    val location: String,
    val qty: Int,
    val serials: List<String>,
    val person: String
)

/** Traslada unidades de un material a otra bodega (y, si quieres, a otro pasillo o estantería). */
@Composable
internal fun TransferDialog(
    item: MaterialItem,
    warehouses: List<String>,
    onConfirm: (TransferInfo) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val others = warehouses.filter { it != item.warehouse }
    var dest by remember { mutableStateOf(others.firstOrNull() ?: "") }
    var location by remember { mutableStateOf("") }
    var qty by remember { mutableStateOf("1") }
    var serials by remember { mutableStateOf("") }
    var person by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trasladar material") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("${item.name} (${item.code}) · en ${item.warehouse}: ${item.qty}")
                if (others.isEmpty()) {
                    Text("Primero crea otra bodega (menú ⋮ → Gestionar bodegas).")
                } else {
                    Text("Bodega de destino", style = MaterialTheme.typography.labelLarge)
                    OptionChips(options = others.map { it to it }, selected = dest, onSelect = { dest = it })
                    OutlinedTextField(
                        value = location, onValueChange = { location = it },
                        label = { Text("Pasillo / estantería en destino (opcional)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = qty, onValueChange = { qty = it.filter(Char::isDigit) },
                        label = { Text("Cantidad a trasladar") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (item.serials.isNotBlank()) {
                        OutlinedTextField(
                            value = serials, onValueChange = { serials = it },
                            label = { Text("Series que se trasladan (separadas por coma)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = {
                                scanQr(ctx, onResult = { raw ->
                                    val v = raw.trim()
                                    serials = if (serials.isBlank()) v else "${serials.trim().trimEnd(',')}, $v"
                                    error = null
                                }, onError = { error = it })
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Escanear serie") }
                        Text("Series disponibles: ${item.serials}", style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = person, onValueChange = { person = it },
                        label = { Text("Responsable del traslado (opcional)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = others.isNotEmpty(), onClick = {
                val q = qty.toIntOrNull() ?: 0
                val moved = parseSerials(serials)
                val movedU = moved.map { it.uppercase() }
                val have = parseSerials(item.serials)
                val haveU = have.map { it.uppercase() }.toSet()
                val msg = when {
                    dest.isBlank() -> "Elige la bodega de destino."
                    q < 1 -> "La cantidad debe ser al menos 1."
                    q > item.qty -> "Solo hay ${item.qty} unidades."
                    movedU.size != movedU.toSet().size -> "Hay series repetidas."
                    movedU.any { it !in haveU } -> "Alguna serie no pertenece a este material."
                    moved.size > q -> "Indicaste más series que unidades a trasladar."
                    have.size - moved.size > item.qty - q -> "Indica las series de las unidades que trasladas."
                    else -> null
                }
                if (msg != null) error = msg
                else onConfirm(TransferInfo(dest, location.trim(), q, moved, person.trim()))
            }) { Text("Trasladar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

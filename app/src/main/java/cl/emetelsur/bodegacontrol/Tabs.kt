package cl.emetelsur.bodegacontrol

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

// ================================================================ Ingresos y rebajas

@Composable
internal fun MovementsTab(
    movements: List<Movement>,
    stock: List<MaterialItem>,
    allStock: List<MaterialItem>,
    onExport: (List<Movement>) -> Unit,
    onReceipt: (Movement) -> Unit,
    modifier: Modifier = Modifier
) {
    var view by rememberSaveable { mutableStateOf(0) } // 0 movimientos, 1 trazabilidad por serie
    var kind by rememberSaveable { mutableStateOf("Todos") }
    var range by rememberTimeRange()
    var query by rememberSaveable { mutableStateOf("") }
    var serialQuery by rememberSaveable { mutableStateOf("") }
    val q = query.trim()
    val ordered = movements.sortedByDescending { it.time }
    val shown = ordered.filter { m ->
        (kind == "Todos" || m.kindLabel == kind) &&
                range.contains(m.time) &&
                (q.isEmpty() ||
                        m.code.contains(q, ignoreCase = true) ||
                        m.name.contains(q, ignoreCase = true) ||
                        m.serials.contains(q, ignoreCase = true) ||
                        m.person.contains(q, ignoreCase = true))
    }
    val filtered = kind != "Todos" || range.isActive || q.isNotEmpty()

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OptionChips(
                options = listOf(0 to "Movimientos", 1 to "Series (trazabilidad)"),
                selected = view,
                onSelect = { view = it }
            )
        }
        if (view == 1) {
            serialTraceItems(movements, stock, allStock, serialQuery) { serialQuery = it }
            return@LazyColumn
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Ingresos y rebajas", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Total ingresado: ${shown.sumOf { it.entered }}  ·  " +
                                "Total rebajado: ${shown.sumOf { it.withdrawn }}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        if (filtered) "Mostrando ${shown.size} de ${movements.size} movimientos (filtrado)."
                        else "Cada ingreso, retiro o ajuste de cantidad queda registrado aquí automáticamente.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        item {
            OptionChips(
                options = listOf(
                    "Todos" to "Todos", "Ingreso" to "Ingresos", "Retiro" to "Retiros",
                    "Traslado" to "Traslados", "Ajuste" to "Ajustes"
                ),
                selected = kind,
                onSelect = { kind = it }
            )
        }
        item { TimeRangeFilter(range = range, onChange = { range = it }) }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                label = { Text("Buscar por código, nombre, serie o responsable") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedButton(
                enabled = shown.isNotEmpty(),
                onClick = { onExport(shown) },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (filtered) "Exportar lo filtrado (CSV)" else "Exportar movimientos (CSV)") }
        }
        if (movements.isEmpty()) {
            item { Text("Aún no hay movimientos. Agrega o retira stock en la pestaña Inventario.") }
        } else if (shown.isEmpty()) {
            item { Text("Sin resultados.") }
        }
        items(shown) { m ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${formatTime(m.time)}  ·  ${m.kindLabel}", style = MaterialTheme.typography.bodySmall)
                    Text(m.name, style = MaterialTheme.typography.titleSmall)
                    Text("Código: ${m.code}")
                    if (m.serials.isNotBlank()) Text("Serie(s): ${m.serials}")
                    if (m.warehouse.isNotBlank()) {
                        Text(
                            (if (m.kindLabel == "Traslado") "Bodega destino: " else "Bodega: ") + m.warehouse
                        )
                    }
                    if (m.reason.isNotBlank()) Text("Motivo: ${m.reason}")
                    if (m.person.isNotBlank()) {
                        Text(
                            when (m.kindLabel) {
                                "Ingreso" -> "Recibido por: "
                                "Traslado" -> "Responsable: "
                                else -> "Entregado a: "
                            } + m.person
                        )
                    }
                    if (m.responsible.isNotBlank()) Text("Entrega: ${m.responsible}")
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("Ingresada: ${m.entered}")
                        Text("Rebajada: ${m.withdrawn}")
                    }
                    Text("Stock total: ${m.stockAfter}", fontWeight = FontWeight.Bold)
                    if (m.note.isNotBlank()) Text(m.note, style = MaterialTheme.typography.bodySmall)
                    if (m.receipt.isNotBlank()) {
                        TextButton(onClick = { onReceipt(m) }) { Text("Comprobante ${m.receipt}") }
                    }
                }
            }
        }
    }
}

// ================================================================ Quiebre de stock

@Composable
internal fun BreakTab(
    items: List<MaterialItem>,
    onSetMin: (MaterialItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val broken = items.filter { it.needsAlert }.sortedBy { it.qty - it.minQty }
    val noMin = items.filter { it.minQty == 0 && it.qty > 0 }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (broken.isEmpty()) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Quiebre de stock", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (broken.isEmpty()) "Sin quiebres: todos los productos sobre su mínimo."
                        else "${broken.size} producto(s) en quiebre o bajo su mínimo.",
                        color = if (broken.isEmpty()) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.error
                    )
                }
            }
        }
        items(broken) { m ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(m.name, style = MaterialTheme.typography.titleSmall)
                    Text("Código: ${m.code}  ·  ${m.warehouse}")
                    Text(
                        if (m.qty == 0) "SIN STOCK" else "STOCK BAJO",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        "Stock: ${m.qty}  ·  " +
                                if (m.minQty > 0) "Mínimo: ${m.minQty}  ·  Faltan: ${(m.minQty - m.qty).coerceAtLeast(0)}"
                                else "Sin mínimo definido"
                    )
                    TextButton(onClick = { onSetMin(m) }) {
                        Text(if (m.minQty > 0) "Cambiar mínimo" else "Fijar mínimo")
                    }
                }
            }
        }
        if (noMin.isNotEmpty()) {
            item {
                Text(
                    "Sin mínimo definido (no avisan hasta que fijes uno)",
                    style = MaterialTheme.typography.titleSmall
                )
            }
            items(noMin) { m ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(m.name, style = MaterialTheme.typography.titleSmall)
                            Text("Código: ${m.code}  ·  ${m.warehouse}  ·  Stock: ${m.qty}")
                        }
                        TextButton(onClick = { onSetMin(m) }) { Text("Fijar mínimo") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SetMinDialog(item: MaterialItem, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var min by remember { mutableStateOf(if (item.minQty > 0) item.minQty.toString() else "") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stock mínimo") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("${item.name} (${item.code}) · stock actual: ${item.qty}")
                OutlinedTextField(
                    value = min, onValueChange = { min = it.filter(Char::isDigit) },
                    label = { Text("Mínimo (vacío = sin aviso)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = if (min.isBlank()) 0 else min.toIntOrNull()
                if (v == null) error = "El mínimo no es válido." else onSave(v)
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

// ================================================================ Escáner

@Composable
internal fun ScannerTab(
    scans: List<ScanRecord>,
    onScanned: (String) -> Unit,
    onRename: (ScanRecord, String) -> Unit,
    onDelete: (ScanRecord) -> Unit,
    onExport: (List<ScanRecord>) -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    var range by rememberTimeRange()
    var continuous by rememberSaveable { mutableStateOf(true) }
    var manual by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ScanRecord?>(null) }
    var deleting by remember { mutableStateOf<ScanRecord?>(null) }
    val ordered = scans.sortedByDescending { it.time }.filter { range.contains(it.time) }

    fun startScan() {
        scanQr(ctx, onResult = { raw ->
            error = null
            onScanned(raw)
            // Escaneo continuo: al guardar una lectura se abre el escáner para la siguiente.
            if (continuous) startScan()
        }, onError = { error = it })
    }

    fun submitManual() {
        val c = manual.trim()
        if (c.isNotEmpty()) {
            onScanned(c)
            manual = ""
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Button(onClick = { startScan() }, modifier = Modifier.fillMaxWidth()) {
                Text("Escanear código de barras / QR")
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Escaneo continuo", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Después de cada lectura se abre el escáner de nuevo. Cancela para terminar.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(checked = continuous, onCheckedChange = { continuous = it })
            }
        }
        item {
            OutlinedTextField(
                value = manual, onValueChange = { manual = it },
                label = { Text("Pistola lectora o código manual") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitManual() }),
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedButton(
                enabled = manual.isNotBlank(),
                onClick = { submitManual() },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Guardar código") }
        }
        error?.let { msg -> item { Text(msg, color = MaterialTheme.colorScheme.error) } }
        item { TimeRangeFilter(range = range, onChange = { range = it }) }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (range.isActive) "Lecturas: ${ordered.size} de ${scans.size}"
                    else "Lecturas guardadas: ${scans.size}",
                    style = MaterialTheme.typography.titleMedium
                )
                TextButton(enabled = ordered.isNotEmpty(), onClick = { onExport(ordered) }) { Text("Exportar CSV") }
            }
        }
        if (scans.isEmpty()) {
            item { Text("Aún no hay lecturas. Cada código que escanees quedará guardado aquí con su nombre.") }
        } else if (ordered.isEmpty()) {
            item { Text("Sin lecturas en ese rango de fechas.") }
        }
        items(ordered, key = { it.id }) { s ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp, end = 4.dp)) {
                    Text(formatTime(s.time), style = MaterialTheme.typography.bodySmall)
                    Text(
                        s.name.ifBlank { "(sin nombre)" },
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text("Código: ${s.code}")
                    Row {
                        TextButton(onClick = { editing = s }) { Text("Poner nombre") }
                        TextButton(onClick = { deleting = s }) { Text("Eliminar") }
                    }
                }
            }
        }
    }

    editing?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.name) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Nombre del producto") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Código: ${s.code}")
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text("Nombre") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "La app lo recordará: la próxima vez que se lea este código aparecerá con este nombre.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onRename(s, name.trim())
                    editing = null
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancelar") } }
        )
    }

    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Eliminar lectura") },
            text = { Text("¿Eliminar la lectura ${s.code}?") },
            confirmButton = {
                TextButton(onClick = { onDelete(s); deleting = null }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } }
        )
    }
}

package cl.emetelsur.bodegacontrol

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Un ingreso o una rebaja de stock. Una de las dos cantidades es 0. */
data class Movement(
    val company: String,
    val time: Long,
    val code: String,
    val name: String,
    val serials: String,
    val entered: Int,
    val withdrawn: Int,
    val stockAfter: Int,
    val note: String = "",
    /** Quién recibió (ingreso), a quién se entregó (retiro) o quién hizo el traslado. */
    val person: String = "",
    /** Bodega del movimiento (en un traslado, la bodega de destino). */
    val warehouse: String = "",
    /** Quién entregó o autorizó la salida. */
    val responsible: String = "",
    /** Motivo de la salida (entrega a técnico, instalación, baja…). */
    val reason: String = "",
    /** Número del comprobante de salida (vacío si no tiene). */
    val receipt: String = ""
) {
    /** Tipo de movimiento, deducido de las cantidades y la nota. */
    val kindLabel: String
        get() = when {
            note.startsWith("Ajuste") -> "Ajuste"
            note.startsWith("Traslado") -> "Traslado"
            entered > 0 -> "Ingreso"
            else -> "Retiro"
        }
}

/** Una lectura del escáner: queda guardada con su código y nombre. */
data class ScanRecord(
    val id: Long,
    val company: String,
    val time: Long,
    val code: String,
    val name: String
)

internal fun formatTime(ms: Long): String =
    SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.getDefault()).format(Date(ms))

// ---------------------------------------------------------------- movimientos

internal fun loadMovements(prefs: SharedPreferences): List<Movement> {
    val array = runCatching { JSONArray(prefs.getString("movements", "[]")) }.getOrNull()
        ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        runCatching {
            val o = array.getJSONObject(i)
            Movement(
                company = o.getString("company"),
                time = o.getLong("time"),
                code = o.getString("code"),
                name = o.getString("name"),
                serials = o.optString("serials", ""),
                entered = o.optInt("in", 0),
                withdrawn = o.optInt("out", 0),
                stockAfter = o.optInt("stock", 0),
                note = o.optString("note", ""),
                person = o.optString("person", ""),
                warehouse = o.optString("wh", ""),
                responsible = o.optString("resp", ""),
                reason = o.optString("reason", ""),
                receipt = o.optString("receipt", "")
            )
        }.getOrNull()
    }
}

internal fun saveMovements(prefs: SharedPreferences, list: List<Movement>) {
    val array = JSONArray()
    list.forEach { m ->
        array.put(
            JSONObject()
                .put("company", m.company)
                .put("time", m.time)
                .put("code", m.code)
                .put("name", m.name)
                .put("serials", m.serials)
                .put("in", m.entered)
                .put("out", m.withdrawn)
                .put("stock", m.stockAfter)
                .put("note", m.note)
                .put("person", m.person)
                .put("wh", m.warehouse)
                .put("resp", m.responsible)
                .put("reason", m.reason)
                .put("receipt", m.receipt)
        )
    }
    prefs.edit().putString("movements", array.toString()).apply()
}

internal fun buildMovementsCsv(list: List<Movement>): String = buildString {
    append("Fecha y hora;Tipo;Código o serie;Nombre producto;Cantidad ingresada;Cantidad rebajada;Stock total;Responsable o destinatario;Bodega;Motivo;Quien entrega;Comprobante;Detalle\n")
    list.forEach {
        val codeOrSerial = if (it.serials.isBlank()) it.code else "${it.code} (${it.serials})"
        append(
            listOf(
                formatTime(it.time), it.kindLabel, codeOrSerial, it.name,
                it.entered.toString(), it.withdrawn.toString(), it.stockAfter.toString(), it.person,
                it.warehouse, it.reason, it.responsible, it.receipt, it.note
            ).joinToString(";") { f -> csvEscape(f) }
        )
        append("\n")
    }
}

// ---------------------------------------------------------------- lecturas del escáner

internal fun loadScans(prefs: SharedPreferences): List<ScanRecord> {
    val array = runCatching { JSONArray(prefs.getString("scans", "[]")) }.getOrNull()
        ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        runCatching {
            val o = array.getJSONObject(i)
            ScanRecord(
                id = o.getLong("id"),
                company = o.getString("company"),
                time = o.getLong("time"),
                code = o.getString("code"),
                name = o.optString("name", "")
            )
        }.getOrNull()
    }
}

internal fun saveScans(prefs: SharedPreferences, list: List<ScanRecord>) {
    val array = JSONArray()
    list.forEach { s ->
        array.put(
            JSONObject()
                .put("id", s.id)
                .put("company", s.company)
                .put("time", s.time)
                .put("code", s.code)
                .put("name", s.name)
        )
    }
    prefs.edit().putString("scans", array.toString()).apply()
}

internal fun buildScansCsv(list: List<ScanRecord>): String = buildString {
    append("Fecha y hora;Código;Nombre\n")
    list.forEach {
        append(listOf(formatTime(it.time), it.code, it.name).joinToString(";") { f -> csvEscape(f) })
        append("\n")
    }
}

// ---------------------------------------------------------------- bodegas y comprobantes

/** Bodega que existe desde siempre; los materiales anteriores a las bodegas quedan aquí. */
internal const val DEFAULT_WAREHOUSE = "Bodega Chillán"

internal fun loadWarehouses(prefs: SharedPreferences, items: List<MaterialItem>): List<String> {
    val array = runCatching { JSONArray(prefs.getString("warehouses", "[]")) }.getOrNull()
    val saved = if (array == null) emptyList()
    else (0 until array.length()).mapNotNull { array.optString(it).takeIf { n -> n.isNotBlank() } }
    // Si un material está en una bodega que no figura en la lista, no se pierde.
    return (saved.ifEmpty { listOf(DEFAULT_WAREHOUSE) } + items.map { it.warehouse }.filter { it.isNotBlank() })
        .distinct()
}

internal fun saveWarehouses(prefs: SharedPreferences, list: List<String>) {
    val array = JSONArray()
    list.forEach { array.put(it) }
    prefs.edit().putString("warehouses", array.toString()).apply()
}

/** Siguiente número de comprobante de salida: S-0001, S-0002… */
internal fun nextReceipt(prefs: SharedPreferences): String {
    val n = prefs.getInt("receipt_seq", 0) + 1
    prefs.edit().putInt("receipt_seq", n).apply()
    return "S-%04d".format(n)
}

/** Motivos de salida que se ofrecen al retirar stock. */
internal val WITHDRAW_REASONS = listOf(
    "Entrega a técnico", "Instalación", "Devolución a proveedor", "Baja / merma", "Otro"
)

/** Texto del comprobante de salida (se imprime con el logo de la compañía). */
internal fun receiptLines(m: Movement): List<String> {
    val lines = mutableListOf(
        "Compañía: ${m.company}",
        "Fecha y hora: ${formatTime(m.time)}"
    )
    if (m.warehouse.isNotBlank()) lines += "Bodega: ${m.warehouse}"
    lines += ""
    lines += "Material: ${m.name}"
    lines += "Código: ${m.code}"
    lines += "Cantidad entregada: ${m.withdrawn}"
    if (m.serials.isNotBlank()) lines += "Series: ${m.serials}"
    if (m.reason.isNotBlank()) lines += "Motivo: ${m.reason}"
    if (m.person.isNotBlank()) lines += "Entregado a: ${m.person}"
    if (m.responsible.isNotBlank()) lines += "Entrega: ${m.responsible}"
    if (m.note.isNotBlank()) lines += "Observación: ${m.note}"
    lines += ""
    lines += ""
    lines += "Firma de quien entrega: ______________________________"
    lines += ""
    lines += "Firma de quien recibe:  ______________________________"
    return lines
}

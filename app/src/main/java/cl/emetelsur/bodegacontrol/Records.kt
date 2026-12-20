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
    /** Quién recibió (ingreso) o a quién se entregó (retiro). Vacío si no se indicó. */
    val person: String = ""
) {
    /** Tipo de movimiento, deducido de las cantidades y la nota. */
    val kindLabel: String
        get() = when {
            note.startsWith("Ajuste") -> "Ajuste"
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
                person = o.optString("person", "")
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
        )
    }
    prefs.edit().putString("movements", array.toString()).apply()
}

internal fun buildMovementsCsv(list: List<Movement>): String = buildString {
    append("Fecha y hora;Tipo;Código o serie;Nombre producto;Cantidad ingresada;Cantidad rebajada;Stock total;Responsable o destinatario;Detalle\n")
    list.forEach {
        val codeOrSerial = if (it.serials.isBlank()) it.code else "${it.code} (${it.serials})"
        append(
            listOf(
                formatTime(it.time), it.kindLabel, codeOrSerial, it.name,
                it.entered.toString(), it.withdrawn.toString(), it.stockAfter.toString(), it.person, it.note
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

package cl.emetelsur.bodegacontrol

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

// ================================================================ Foto del producto

/** Copia la foto elegida a filesDir (reducida a 640 px máx., JPEG) y devuelve el nombre del archivo. */
internal fun importPhoto(ctx: Context, uri: Uri): String? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 640) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    if (bmp == null) {
        null
    } else {
        val name = "foto_${System.currentTimeMillis()}.jpg"
        File(ctx.filesDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        name
    }
} catch (e: Exception) {
    null
}

internal fun deletePhotoFile(ctx: Context, file: String?) {
    if (file.isNullOrEmpty()) return
    runCatching { File(ctx.filesDir, file).delete() }
}

// ================================================================ Respaldo / restauración

/**
 * Respaldo completo (inventario, compañías, movimientos, lecturas, logos y fotos) en un solo
 * archivo JSON. No incluye la clave del administrador. Se guarda con el selector de archivos
 * del teléfono, así que puede dejarse en Google Drive u otra nube.
 */
internal fun buildBackup(ctx: Context, prefs: SharedPreferences): String {
    val data = JSONObject()
    prefs.all.forEach { (k, v) ->
        val o = JSONObject()
        when (v) {
            is String -> o.put("t", "s").put("v", v)
            is Int -> o.put("t", "i").put("v", v)
            is Long -> o.put("t", "l").put("v", v)
            is Boolean -> o.put("t", "b").put("v", v)
            is Float -> o.put("t", "f").put("v", v.toDouble())
            is Set<*> -> o.put("t", "set").put("v", JSONArray(v.map { it.toString() }))
            else -> return@forEach
        }
        data.put(k, o)
    }
    val files = JSONObject()
    ctx.filesDir.listFiles()
        ?.filter { it.isFile && (it.name.startsWith("logo_") || it.name.startsWith("foto_")) }
        ?.forEach { files.put(it.name, Base64.encodeToString(it.readBytes(), Base64.NO_WRAP)) }
    return JSONObject()
        .put("app", "BodegaControl")
        .put("version", 1)
        .put("fecha", stamp("dd-MM-yyyy HH:mm"))
        .put("prefs", data)
        .put("files", files)
        .toString()
}

/** Reemplaza los datos actuales por los del respaldo. Devuelve false si el archivo no es válido. */
internal fun restoreBackup(ctx: Context, prefs: SharedPreferences, text: String): Boolean {
    val root = runCatching { JSONObject(text) }.getOrNull() ?: return false
    if (root.optString("app") != "BodegaControl") return false
    val data = root.optJSONObject("prefs") ?: return false
    val edit = prefs.edit().clear()
    val keys = data.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        val o = data.optJSONObject(k) ?: continue
        when (o.optString("t")) {
            "s" -> edit.putString(k, o.optString("v"))
            "i" -> edit.putInt(k, o.optInt("v"))
            "l" -> edit.putLong(k, o.optLong("v"))
            "b" -> edit.putBoolean(k, o.optBoolean("v"))
            "f" -> edit.putFloat(k, o.optDouble("v").toFloat())
            "set" -> {
                val arr = o.optJSONArray("v") ?: JSONArray()
                edit.putStringSet(k, (0 until arr.length()).map { arr.getString(it) }.toSet())
            }
        }
    }
    edit.apply()
    root.optJSONObject("files")?.let { files ->
        val names = files.keys()
        while (names.hasNext()) {
            val n = names.next()
            // Solo nombres simples: nunca rutas, para no escribir fuera de filesDir.
            if (n.contains('/') || n.contains("..")) continue
            runCatching { File(ctx.filesDir, n).writeBytes(Base64.decode(files.getString(n), Base64.NO_WRAP)) }
        }
    }
    return true
}

// ================================================================ Inventario físico

internal fun physicalKey(m: MaterialItem) = "${m.company}|${m.code.lowercase()}"

internal fun loadCounts(prefs: SharedPreferences): Map<String, String> {
    val o = runCatching { JSONObject(prefs.getString("physical", "{}") ?: "{}") }.getOrNull() ?: return emptyMap()
    val out = mutableMapOf<String, String>()
    val keys = o.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        out[k] = o.optString(k)
    }
    return out
}

internal fun saveCounts(prefs: SharedPreferences, counts: Map<String, String>) {
    val o = JSONObject()
    counts.forEach { (k, v) -> if (v.isNotBlank()) o.put(k, v) }
    prefs.edit().putString("physical", o.toString()).apply()
}

internal fun buildPhysicalCsv(items: List<MaterialItem>, counts: Map<String, String>): String = buildString {
    append("Compañía;Código;Material;Ubicación;En sistema;Contado;Diferencia\n")
    items.forEach {
        val c = counts[physicalKey(it)]?.toIntOrNull()
        append(
            listOf(
                it.company, it.code, it.name, it.location, it.qty.toString(),
                c?.toString() ?: "", c?.let { n -> (n - it.qty).toString() } ?: ""
            ).joinToString(";") { f -> csvEscape(f) }
        )
        append("\n")
    }
}

@Composable
internal fun PhysicalTab(
    materials: List<MaterialItem>,
    counts: Map<String, String>,
    onCount: (MaterialItem, String) -> Unit,
    onApply: () -> Unit,
    onClear: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val counted = materials.count { counts[physicalKey(it)]?.toIntOrNull() != null }
    val diffs = materials.count {
        val c = counts[physicalKey(it)]?.toIntOrNull()
        c != null && c != it.qty
    }
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Inventario físico", style = MaterialTheme.typography.titleMedium)
        Text(
            "Anota lo que contaste en bodega. Contados: $counted de ${materials.size} · con diferencia: $diffs",
            style = MaterialTheme.typography.bodySmall
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(enabled = diffs > 0, onClick = onApply, modifier = Modifier.weight(1f)) {
                Text("Aplicar ajustes")
            }
            OutlinedButton(enabled = counted > 0, onClick = onClear, modifier = Modifier.weight(1f)) {
                Text("Limpiar")
            }
        }
        OutlinedButton(enabled = materials.isNotEmpty(), onClick = onExport, modifier = Modifier.fillMaxWidth()) {
            Text("Exportar conteo (CSV)")
        }
        if (materials.isEmpty()) Text("No hay materiales en esta compañía.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(materials) { m ->
                val value = counts[physicalKey(m)] ?: ""
                val c = value.toIntOrNull()
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (c != null && c != m.qty)
                        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                    else CardDefaults.cardColors()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(m.name, style = MaterialTheme.typography.titleSmall)
                        Text("Código: ${m.code} · En sistema: ${m.qty}")
                        if (m.location.isNotBlank()) Text("Ubicación: ${m.location}")
                        OutlinedTextField(
                            value = value,
                            onValueChange = { onCount(m, it.filter(Char::isDigit)) },
                            label = { Text("Cantidad contada") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (c != null) {
                            val d = c - m.qty
                            Text(
                                if (d == 0) "Sin diferencia" else if (d > 0) "Sobran $d" else "Faltan ${-d}",
                                color = if (d == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

// ================================================================ Filtros y fechas

internal val PERIODS = listOf("Todo", "Hoy", "7 días", "30 días")
internal val STATUS_OPTIONS = listOf("Todos", "Con stock", "Stock bajo", "Sin stock")
internal val SORT_OPTIONS = listOf("Orden de ingreso", "Más recientes", "Nombre A–Z")

/** Inicio (ms) del período elegido: 0 = sin límite; "Hoy" parte a las 00:00 de hoy. */
internal fun periodStart(period: Int): Long {
    if (period == 0) return 0L
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, 0)
    c.set(Calendar.MINUTE, 0)
    c.set(Calendar.SECOND, 0)
    c.set(Calendar.MILLISECOND, 0)
    when (period) {
        2 -> c.add(Calendar.DAY_OF_YEAR, -6)
        3 -> c.add(Calendar.DAY_OF_YEAR, -29)
    }
    return c.timeInMillis
}

internal fun formatTimeOrBlank(ms: Long): String = if (ms > 0L) formatTime(ms) else ""

/** Fila de filtros (una opción activa a la vez) con su título. */
@Composable
internal fun ChipRow(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(options) { i, o ->
                FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(o) })
            }
        }
    }
}

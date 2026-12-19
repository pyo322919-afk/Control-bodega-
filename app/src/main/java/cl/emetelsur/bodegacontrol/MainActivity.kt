package cl.emetelsur.bodegacontrol

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MaterialItem(
    val company: String,
    val code: String,
    val name: String,
    val qty: Int,
    val serials: String = ""
)

private val COMPANIES = listOf("VTR", "Claro", "Movistar")

// ---------------------------------------------------------------- persistencia

private fun loadItems(prefs: SharedPreferences): List<MaterialItem> {
    val array = runCatching { JSONArray(prefs.getString("items", "[]")) }.getOrNull()
        ?: return emptyList()
    // Un registro dañado ya no hace perder todo el inventario.
    return (0 until array.length()).mapNotNull { i ->
        runCatching {
            val o = array.getJSONObject(i)
            MaterialItem(
                o.getString("company"),
                o.getString("code"),
                o.getString("name"),
                o.getInt("qty"),
                o.optString("serials", "")
            )
        }.getOrNull()
    }
}

private fun saveItems(prefs: SharedPreferences, list: List<MaterialItem>) {
    val array = JSONArray()
    list.forEach { m ->
        array.put(
            JSONObject()
                .put("company", m.company)
                .put("code", m.code)
                .put("name", m.name)
                .put("qty", m.qty)
                .put("serials", m.serials)
        )
    }
    prefs.edit().putString("items", array.toString()).apply()
}

// ---------------------------------------------------------------- lógica

private fun parseSerials(s: String): List<String> =
    s.split(",").map { it.trim() }.filter { it.isNotEmpty() }

/** Si ya existe la misma compañía + código, suma la cantidad y las series en vez de duplicar la fila. */
private fun addItem(stock: List<MaterialItem>, new: MaterialItem): List<MaterialItem> {
    val idx = stock.indexOfFirst {
        it.company == new.company && it.code.equals(new.code, ignoreCase = true)
    }
    if (idx < 0) return stock + new
    val old = stock[idx]
    val merged = old.copy(
        qty = old.qty + new.qty,
        serials = (parseSerials(old.serials) + parseSerials(new.serials)).joinToString(", ")
    )
    return stock.toMutableList().also { it[idx] = merged }
}

// ---------------------------------------------------------------- exportación

private fun stamp(pattern: String): String = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())

private fun exportDir(ctx: Context): File =
    File(ctx.cacheDir, "exports").apply {
        mkdirs()
        listFiles()?.forEach { it.delete() } // no acumular archivos viejos
    }

private fun csvEscape(s: String): String {
    val v = s.replace("\"", "\"\"")
    return if (v.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) "\"$v\"" else v
}

private fun buildCsv(list: List<MaterialItem>): String = buildString {
    append("Compañía;Código;Material;Cantidad;Números de serie\n")
    list.forEach {
        append(listOf(it.company, it.code, it.name, it.qty.toString(), it.serials)
            .joinToString(";") { f -> csvEscape(f) })
        append("\n")
    }
}

private fun reportLines(company: String, list: List<MaterialItem>): List<String> {
    val lines = mutableListOf(
        "Compañía: $company",
        "Fecha: ${stamp("dd-MM-yyyy HH:mm")}",
        "Total: ${list.sumOf { it.qty }} unidades en ${list.size} materiales",
        ""
    )
    list.forEach {
        lines += "${it.code}  -  ${it.name}  -  x${it.qty}"
        if (it.serials.isNotBlank()) lines += "      Series: ${it.serials}"
    }
    return lines
}

private fun wrapText(text: String, paint: Paint, maxW: Float): List<String> {
    val out = mutableListOf<String>()
    var cur = ""
    fun splitLong(word: String) {
        var rest = word
        while (paint.measureText(rest) > maxW) {
            val n = paint.breakText(rest, true, maxW, null)
            if (n <= 0) break
            out += rest.substring(0, n)
            rest = rest.substring(n)
        }
        cur = rest
    }
    for (word in text.split(" ")) {
        val candidate = if (cur.isEmpty()) word else "$cur $word"
        if (paint.measureText(candidate) <= maxW) {
            cur = candidate
        } else {
            if (cur.isNotEmpty()) out += cur
            splitLong(word)
        }
    }
    out += cur
    return out
}

private fun writePdf(file: File, title: String, lines: List<String>) {
    val pageW = 595
    val pageH = 842
    val margin = 40
    val lineH = 14
    val titlePaint = Paint().apply { textSize = 16f; isFakeBoldText = true }
    val paint = Paint().apply { textSize = 10f }
    val maxW = (pageW - 2 * margin).toFloat()

    val doc = PdfDocument()
    var pageNo = 1
    var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
    var y = margin + 16
    page.canvas.drawText(title, margin.toFloat(), y.toFloat(), titlePaint)
    y += 28
    for (line in lines) {
        for (part in wrapText(line, paint, maxW)) {
            if (y > pageH - margin) {
                doc.finishPage(page)
                pageNo++
                page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
                y = margin + 10
            }
            page.canvas.drawText(part, margin.toFloat(), y.toFloat(), paint)
            y += lineH
        }
    }
    doc.finishPage(page)
    file.outputStream().use { doc.writeTo(it) }
    doc.close()
}

private fun shareFile(ctx: Context, file: File, mime: String, subject: String, chooserTitle: String) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(send, chooserTitle))
}

// ---------------------------------------------------------------- UI

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("stock", MODE_PRIVATE)
        setContent {
            MaterialTheme {
                BodegaScreen(prefs)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BodegaScreen(prefs: SharedPreferences) {
    val ctx = LocalContext.current

    var stock by remember { mutableStateOf(loadItems(prefs)) }
    var company by rememberSaveable { mutableStateOf(COMPANIES.first()) }
    var code by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var qty by rememberSaveable { mutableStateOf("1") }
    var serial by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<MaterialItem?>(null) }

    fun persist(list: List<MaterialItem>) {
        stock = list
        saveItems(prefs, list)
    }

    val current = stock.filter { it.company == company }

    fun tryAdd() {
        val q = qty.toIntOrNull()
        val newSerials = parseSerials(serial)
        val upper = newSerials.map { it.uppercase() }
        val registered = stock.flatMap { parseSerials(it.serials) }.map { it.uppercase() }.toSet()
        val repeated = (upper.groupBy { it }.filter { it.value.size > 1 }.keys +
                upper.filter { it in registered }).toSet()

        val msg = when {
            code.isBlank() || name.isBlank() -> "Ingresa el código y la descripción."
            q == null || q < 1 -> "La cantidad debe ser al menos 1."
            repeated.isNotEmpty() -> "Serie(s) repetida(s) o ya registrada(s): ${repeated.joinToString(", ")}"
            else -> null
        }
        error = msg
        if (msg == null && q != null) {
            persist(
                addItem(
                    stock,
                    MaterialItem(company, code.trim(), name.trim(), q, newSerials.joinToString(", "))
                )
            )
            code = ""; name = ""; qty = "1"; serial = ""
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("BODEGA CONTROL · EMETELSUR") }) }) { pad ->
        // Una sola lista desplazable: el formulario no deja la lista de stock sin espacio
        // en pantallas chicas ni queda tapado por el teclado.
        LazyColumn(
            modifier = Modifier.padding(pad).imePadding().fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { Text("Selecciona compañía", style = MaterialTheme.typography.titleMedium) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    COMPANIES.forEach { c ->
                        FilterChip(selected = company == c, onClick = { company = c }, label = { Text(c) })
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = code, onValueChange = { code = it },
                    label = { Text("Código de material") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Descripción") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                OutlinedTextField(
                    value = qty, onValueChange = { qty = it.filter(Char::isDigit) },
                    label = { Text("Cantidad") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                OutlinedTextField(
                    value = serial, onValueChange = { serial = it },
                    label = { Text("Números de serie (separados por coma)") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            error?.let { msg ->
                item { Text(msg, color = MaterialTheme.colorScheme.error) }
            }
            item {
                Button(onClick = { tryAdd() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Agregar al inventario")
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = current.isNotEmpty(),
                        onClick = {
                            val f = File(exportDir(ctx), "inventario_${company}_${stamp("yyyyMMdd_HHmm")}.csv")
                            // BOM UTF-8 para que Excel muestre bien tildes y ñ.
                            f.writeText("\uFEFF" + buildCsv(current), Charsets.UTF_8)
                            shareFile(ctx, f, "text/csv", "Inventario $company", "Exportar / enviar inventario")
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Exportar CSV") }
                    OutlinedButton(
                        enabled = current.isNotEmpty(),
                        onClick = {
                            val f = File(exportDir(ctx), "inventario_${company}_${stamp("yyyyMMdd_HHmm")}.pdf")
                            writePdf(f, "INVENTARIO $company", reportLines(company, current))
                            shareFile(ctx, f, "application/pdf", "Inventario $company", "Compartir / imprimir PDF")
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Informe PDF") }
                }
            }
            item {
                Text(
                    "Stock de $company · ${current.sumOf { it.qty }} unidades",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            items(current) { m ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp)) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text("${m.name}  ·  ${m.qty} unidades", style = MaterialTheme.typography.titleSmall)
                            Text("Código: ${m.code}")
                            if (m.serials.isNotBlank()) Text("Series: ${m.serials}")
                        }
                        TextButton(onClick = { toDelete = m }) { Text("Eliminar") }
                    }
                }
            }
            item {
                Text(
                    "Escaneo con cámara, alertas de stock mínimo, etiquetas QR y envío automático programado: siguientes módulos de desarrollo.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    toDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Eliminar material") },
            text = { Text("¿Eliminar ${m.name} (${m.code}) del inventario de ${m.company}?") },
            confirmButton = {
                TextButton(onClick = { persist(stock - m); toDelete = null }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancelar") } }
        )
    }
}

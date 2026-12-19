package cl.emetelsur.bodegacontrol

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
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
    val serials: String = "",
    val minQty: Int = 0
) {
    /** Stock mínimo configurado y cantidad igual o menor a ese mínimo. */
    val isLow: Boolean get() = minQty > 0 && qty <= minQty
}

/** [logo] es el nombre del archivo guardado en filesDir (null = sin logo). */
data class Company(val name: String, val logo: String? = null)

private val DEFAULT_COMPANIES = listOf(Company("VTR"), Company("Claro"), Company("Movistar"))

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
                o.optString("serials", ""),
                o.optInt("min", 0)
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
                .put("min", m.minQty)
        )
    }
    prefs.edit().putString("items", array.toString()).apply()
}

private fun loadCompanies(prefs: SharedPreferences, items: List<MaterialItem>): List<Company> {
    val raw = prefs.getString("companies", null)
    val array = raw?.let { runCatching { JSONArray(it) }.getOrNull() }
    val base = array?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                Company(o.getString("name"), o.optString("logo", "").takeIf { it.isNotEmpty() })
            }.getOrNull()
        }
    }?.takeIf { it.isNotEmpty() } ?: DEFAULT_COMPANIES
    // Si hay materiales de una compañía que no está en la lista, no se pierden.
    val extra = items.map { it.company }.distinct()
        .filter { n -> base.none { it.name == n } }
        .map { Company(it) }
    return base + extra
}

private fun saveCompanies(prefs: SharedPreferences, list: List<Company>) {
    val array = JSONArray()
    list.forEach { c -> array.put(JSONObject().put("name", c.name).put("logo", c.logo ?: "")) }
    prefs.edit().putString("companies", array.toString()).apply()
}

// ---------------------------------------------------------------- logos

private fun loadLogo(ctx: Context, file: String?): Bitmap? =
    file?.let { runCatching { BitmapFactory.decodeFile(File(ctx.filesDir, it).path) }.getOrNull() }

private fun deleteLogo(ctx: Context, file: String) {
    runCatching { File(ctx.filesDir, file).delete() }
}

/** Copia la imagen elegida a filesDir (reducida a 512 px máx.) y devuelve el nombre del archivo. */
private fun importLogo(ctx: Context, uri: Uri): String? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 512) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    if (bmp == null) {
        null
    } else {
        val name = "logo_${System.currentTimeMillis()}.png"
        File(ctx.filesDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        name
    }
} catch (e: Exception) {
    null
}

@Composable
private fun CompanyLogo(file: String?, size: Dp) {
    val ctx = LocalContext.current
    val bmp = remember(file) { loadLogo(ctx, file) }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit
        )
    } else {
        Spacer(Modifier.size(size))
    }
}

// ---------------------------------------------------------------- lógica

private fun parseSerials(s: String): List<String> =
    s.split(",").map { it.trim() }.filter { it.isNotEmpty() }

/** Series repetidas dentro de [newSerials] o que ya existen en [others]. */
private fun repeatedSerials(newSerials: List<String>, others: List<MaterialItem>): Set<String> {
    val upper = newSerials.map { it.uppercase() }
    val registered = others.flatMap { parseSerials(it.serials) }.map { it.uppercase() }.toSet()
    return (upper.groupBy { it }.filter { it.value.size > 1 }.keys +
            upper.filter { it in registered }).toSet()
}

/** Si ya existe la misma compañía + código, suma la cantidad y las series en vez de duplicar la fila. */
private fun addItem(stock: List<MaterialItem>, new: MaterialItem): List<MaterialItem> {
    val idx = stock.indexOfFirst {
        it.company == new.company && it.code.equals(new.code, ignoreCase = true)
    }
    if (idx < 0) return stock + new
    val old = stock[idx]
    val merged = old.copy(
        qty = old.qty + new.qty,
        serials = (parseSerials(old.serials) + parseSerials(new.serials)).joinToString(", "),
        minQty = if (new.minQty > 0) new.minQty else old.minQty
    )
    return stock.toMutableList().also { it[idx] = merged }
}

// ---------------------------------------------------------------- escaneo QR

private data class QrData(
    val code: String,
    val name: String?,
    val qty: Int?,
    val serials: String?,
    val minQty: Int?
)

/**
 * Formato del QR:  codigo;descripcion;cantidad;serie1,serie2;minimo   (separador ; o |)
 * Los campos desde la descripción en adelante son opcionales. Un QR con solo texto se toma como código.
 */
private fun parseQr(raw: String): QrData {
    val parts = raw.trim().split(";", "|").map { it.trim() }
    return QrData(
        code = parts[0],
        name = parts.getOrNull(1)?.takeIf { it.isNotEmpty() },
        qty = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it >= 1 },
        serials = parts.getOrNull(3)?.takeIf { it.isNotEmpty() },
        minQty = parts.getOrNull(4)?.toIntOrNull()?.takeIf { it >= 0 }
    )
}

private fun scanQr(ctx: Context, onResult: (String) -> Unit, onError: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39, Barcode.FORMAT_EAN_13)
        .build()
    GmsBarcodeScanning.getClient(ctx, options).startScan()
        .addOnSuccessListener { b -> b.rawValue?.let(onResult) ?: onError("No se pudo leer el código.") }
        .addOnFailureListener { e ->
            // Cancelar el escaneo no es un error que mostrar.
            if (e.message?.contains("cancel", ignoreCase = true) != true) {
                onError("No se pudo abrir el escáner. Verifica que Google Play Services esté actualizado.")
            }
        }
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
    append("Compañía;Código;Material;Cantidad;Mínimo;Números de serie\n")
    list.forEach {
        append(listOf(it.company, it.code, it.name, it.qty.toString(), it.minQty.toString(), it.serials)
            .joinToString(";") { f -> csvEscape(f) })
        append("\n")
    }
}

private fun reportLines(company: String, list: List<MaterialItem>): List<String> {
    val low = list.count { it.isLow }
    val lines = mutableListOf(
        "Compañía: $company",
        "Fecha: ${stamp("dd-MM-yyyy HH:mm")}",
        "Total: ${list.sumOf { it.qty }} unidades en ${list.size} materiales"
    )
    if (low > 0) lines += "Materiales con stock bajo: $low"
    lines += ""
    list.forEach {
        var l = "${it.code}  -  ${it.name}  -  x${it.qty}"
        if (it.minQty > 0) l += "  (mín. ${it.minQty})"
        if (it.isLow) l += "  [STOCK BAJO]"
        lines += l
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

private fun writePdf(file: File, title: String, lines: List<String>, logo: Bitmap?) {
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
    if (logo != null && logo.width > 0 && logo.height > 0) {
        // Logo de la compañía arriba a la derecha (máx. 160 x 40).
        val scale = minOf(160f / logo.width, 40f / logo.height)
        val w = logo.width * scale
        val h = logo.height * scale
        val right = (pageW - margin).toFloat()
        page.canvas.drawBitmap(logo, null, RectF(right - w, margin.toFloat(), right, margin + h), null)
    }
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

/** Borrador de la compañía que se está creando o editando. */
private class CompanyDraft(val original: Company?, name: String, logo: String?) {
    var name by mutableStateOf(name)
    var logo by mutableStateOf(logo)
}

@Composable
private fun WithdrawDialog(item: MaterialItem, onConfirm: (MaterialItem) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var qty by remember { mutableStateOf("1") }
    var serials by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Retirar stock") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("${item.name} (${item.code}) · disponible: ${item.qty}")
                OutlinedTextField(
                    value = qty, onValueChange = { qty = it.filter(Char::isDigit) },
                    label = { Text("Cantidad a retirar") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                if (item.serials.isNotBlank()) {
                    OutlinedTextField(
                        value = serials, onValueChange = { serials = it },
                        label = { Text("Series que salen (separadas por coma)") },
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
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val q = qty.toIntOrNull() ?: 0
                val out = parseSerials(serials)
                val outU = out.map { it.uppercase() }
                val have = parseSerials(item.serials)
                val haveU = have.map { it.uppercase() }.toSet()
                val msg = when {
                    q < 1 -> "La cantidad debe ser al menos 1."
                    q > item.qty -> "Solo hay ${item.qty} unidades."
                    outU.size != outU.toSet().size -> "Hay series repetidas."
                    outU.any { it !in haveU } -> "Alguna serie no pertenece a este material."
                    out.size > q -> "Indicaste más series que unidades a retirar."
                    have.size - out.size > item.qty - q -> "Indica las series de las unidades que retiras."
                    else -> null
                }
                if (msg != null) {
                    error = msg
                } else {
                    val remaining = have.filter { it.uppercase() !in outU }
                    onConfirm(item.copy(qty = item.qty - q, serials = remaining.joinToString(", ")))
                }
            }) { Text("Retirar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun EditItemDialog(
    item: MaterialItem,
    stock: List<MaterialItem>,
    onSave: (MaterialItem) -> Unit,
    onDismiss: () -> Unit
) {
    var code by remember { mutableStateOf(item.code) }
    var name by remember { mutableStateOf(item.name) }
    var qty by remember { mutableStateOf(item.qty.toString()) }
    var min by remember { mutableStateOf(if (item.minQty > 0) item.minQty.toString() else "") }
    var serials by remember { mutableStateOf(item.serials) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar material · ${item.company}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = code, onValueChange = { code = it },
                    label = { Text("Código de material") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Descripción") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = qty, onValueChange = { qty = it.filter(Char::isDigit) },
                    label = { Text("Cantidad") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = min, onValueChange = { min = it.filter(Char::isDigit) },
                    label = { Text("Stock mínimo (vacío = sin alerta)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = serials, onValueChange = { serials = it },
                    label = { Text("Números de serie (separados por coma)") },
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val q = qty.toIntOrNull() ?: -1
                val m = if (min.isBlank()) 0 else (min.toIntOrNull() ?: -1)
                val newSerials = parseSerials(serials)
                val others = stock.filter { it != item }
                val repeated = repeatedSerials(newSerials, others)
                val msg = when {
                    code.isBlank() || name.isBlank() -> "Ingresa el código y la descripción."
                    q < 0 -> "La cantidad no es válida."
                    m < 0 -> "El stock mínimo no es válido."
                    others.any { it.company == item.company && it.code.equals(code.trim(), ignoreCase = true) } ->
                        "Ya existe ese código en ${item.company}."
                    repeated.isNotEmpty() -> "Serie(s) repetida(s) o ya registrada(s): ${repeated.joinToString(", ")}"
                    newSerials.size > q -> "Hay más series que unidades."
                    else -> null
                }
                if (msg != null) {
                    error = msg
                } else {
                    onSave(
                        item.copy(
                            code = code.trim(), name = name.trim(), qty = q,
                            minQty = m, serials = newSerials.joinToString(", ")
                        )
                    )
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BodegaScreen(prefs: SharedPreferences) {
    val ctx = LocalContext.current

    var stock by remember { mutableStateOf(loadItems(prefs)) }
    var companies by remember { mutableStateOf(loadCompanies(prefs, stock)) }
    var company by rememberSaveable { mutableStateOf(companies.first().name) }
    var code by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var qty by rememberSaveable { mutableStateOf("1") }
    var minQ by rememberSaveable { mutableStateOf("") }
    var serial by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    var toDelete by remember { mutableStateOf<MaterialItem?>(null) }
    var toWithdraw by remember { mutableStateOf<MaterialItem?>(null) }
    var toEdit by remember { mutableStateOf<MaterialItem?>(null) }
    var showCompanies by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<CompanyDraft?>(null) }
    var draftError by remember { mutableStateOf<String?>(null) }

    // Si la compañía seleccionada ya no existe (eliminada o renombrada), vuelve a la primera.
    LaunchedEffect(companies) {
        if (companies.none { it.name == company }) company = companies.first().name
    }

    val currentCompany = companies.firstOrNull { it.name == company } ?: companies.first()
    val cName = currentCompany.name
    val current = stock.filter { it.company == cName }
    val q = query.trim()
    val shown = if (q.isEmpty()) current else current.filter {
        it.code.contains(q, ignoreCase = true) ||
                it.name.contains(q, ignoreCase = true) ||
                it.serials.contains(q, ignoreCase = true)
    }
    val lowCount = current.count { it.isLow }

    fun persist(list: List<MaterialItem>) {
        stock = list
        saveItems(prefs, list)
    }

    fun persistCompanies(list: List<Company>) {
        companies = list
        saveCompanies(prefs, list)
    }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val d = draft
        if (uri != null && d != null) {
            val saved = importLogo(ctx, uri)
            if (saved == null) {
                draftError = "No se pudo leer la imagen."
            } else {
                val prev = d.logo
                if (prev != null && prev != d.original?.logo) deleteLogo(ctx, prev)
                d.logo = saved
                draftError = null
            }
        }
    }

    fun closeDraft(d: CompanyDraft) {
        // Si se eligió un logo nuevo y se cancela, no dejar el archivo huérfano.
        val l = d.logo
        if (l != null && l != d.original?.logo) deleteLogo(ctx, l)
        draft = null
        draftError = null
    }

    fun saveCompany(d: CompanyDraft) {
        val n = d.name.trim()
        val orig = d.original
        val others = companies.filter { it != orig }
        val msg = when {
            n.isEmpty() -> "Ingresa un nombre."
            others.any { it.name.equals(n, ignoreCase = true) } -> "Ya existe una compañía con ese nombre."
            else -> null
        }
        if (msg != null) {
            draftError = msg
            return
        }
        val saved = Company(n, d.logo)
        if (orig == null) {
            persistCompanies(companies + saved)
            company = n
        } else {
            persistCompanies(companies.map { if (it == orig) saved else it })
            if (orig.name != n) {
                persist(stock.map { if (it.company == orig.name) it.copy(company = n) else it })
                if (company == orig.name) company = n
            }
            val oldLogo = orig.logo
            if (oldLogo != null && oldLogo != d.logo) deleteLogo(ctx, oldLogo)
        }
        draft = null
        draftError = null
    }

    fun deleteCompany(d: CompanyDraft) {
        val orig = d.original ?: return
        when {
            companies.size <= 1 -> draftError = "Debe quedar al menos una compañía."
            stock.any { it.company == orig.name } -> draftError = "Antes elimina los materiales de ${orig.name}."
            else -> {
                orig.logo?.let { deleteLogo(ctx, it) }
                val rest = companies - orig
                persistCompanies(rest)
                if (company == orig.name) company = rest.first().name
                val l = d.logo
                if (l != null && l != orig.logo) deleteLogo(ctx, l)
                draft = null
                draftError = null
            }
        }
    }

    fun scanForm() = scanQr(ctx, onResult = { raw ->
        val d = parseQr(raw)
        code = d.code
        d.name?.let { name = it }
        d.qty?.let { qty = it.toString() }
        d.serials?.let { serial = it }
        d.minQty?.let { minQ = if (it > 0) it.toString() else "" }
        error = null
    }, onError = { error = it })

    fun scanSerial() = scanQr(ctx, onResult = { raw ->
        val v = raw.trim()
        serial = if (serial.isBlank()) v else "${serial.trim().trimEnd(',')}, $v"
        error = null
    }, onError = { error = it })

    fun tryAdd() {
        val quantity = qty.toIntOrNull()
        val minV = if (minQ.isBlank()) 0 else (minQ.toIntOrNull() ?: -1)
        val newSerials = parseSerials(serial)
        val repeated = repeatedSerials(newSerials, stock)

        val msg = when {
            code.isBlank() || name.isBlank() -> "Ingresa el código y la descripción."
            quantity == null || quantity < 1 -> "La cantidad debe ser al menos 1."
            minV < 0 -> "El stock mínimo no es válido."
            repeated.isNotEmpty() -> "Serie(s) repetida(s) o ya registrada(s): ${repeated.joinToString(", ")}"
            else -> null
        }
        error = msg
        if (msg == null && quantity != null) {
            persist(
                addItem(
                    stock,
                    MaterialItem(cName, code.trim(), name.trim(), quantity, newSerials.joinToString(", "), minV)
                )
            )
            code = ""; name = ""; qty = "1"; minQ = ""; serial = ""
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
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Selecciona compañía", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { showCompanies = true }) { Text("Gestionar") }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(companies) { c ->
                        FilterChip(
                            selected = c.name == cName,
                            onClick = { company = c.name },
                            label = { Text(c.name) },
                            leadingIcon = if (c.logo != null) {
                                { CompanyLogo(c.logo, 20.dp) }
                            } else null
                        )
                    }
                }
            }
            if (currentCompany.logo != null) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CompanyLogo(currentCompany.logo, 48.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(cName, style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
            item {
                Button(onClick = { scanForm() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Ingresar con QR")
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
                    value = minQ, onValueChange = { minQ = it.filter(Char::isDigit) },
                    label = { Text("Stock mínimo (opcional, genera alerta)") },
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
            item {
                OutlinedButton(onClick = { scanSerial() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Escanear serie")
                }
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
                            val f = File(exportDir(ctx), "inventario_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
                            // BOM UTF-8 para que Excel muestre bien tildes y ñ.
                            f.writeText("\uFEFF" + buildCsv(current), Charsets.UTF_8)
                            shareFile(ctx, f, "text/csv", "Inventario $cName", "Exportar / enviar inventario")
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Exportar CSV") }
                    OutlinedButton(
                        enabled = current.isNotEmpty(),
                        onClick = {
                            val f = File(exportDir(ctx), "inventario_${cName}_${stamp("yyyyMMdd_HHmm")}.pdf")
                            writePdf(
                                f, "INVENTARIO $cName", reportLines(cName, current),
                                loadLogo(ctx, currentCompany.logo)
                            )
                            shareFile(ctx, f, "application/pdf", "Inventario $cName", "Compartir / imprimir PDF")
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Informe PDF") }
                }
            }
            item {
                Text(
                    "Stock de $cName · ${current.sumOf { it.qty }} unidades",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            if (lowCount > 0) {
                item {
                    Text(
                        "Alerta: $lowCount material(es) con stock bajo o sin stock.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }
            item {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    label = { Text("Buscar por código, descripción o serie") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
            if (q.isNotEmpty()) {
                item {
                    Text(
                        if (shown.isEmpty()) "Sin resultados." else "Mostrando ${shown.size} de ${current.size} materiales",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            items(shown) { m ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (m.isLow) {
                        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    } else {
                        CardDefaults.cardColors()
                    }
                ) {
                    Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp, end = 4.dp)) {
                        Text("${m.name}  ·  ${m.qty} unidades", style = MaterialTheme.typography.titleSmall)
                        Text("Código: ${m.code}")
                        if (m.minQty > 0) Text("Stock mínimo: ${m.minQty}")
                        if (m.isLow) {
                            Text(
                                if (m.qty == 0) "SIN STOCK" else "STOCK BAJO",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        if (m.serials.isNotBlank()) Text("Series: ${m.serials}")
                        Row {
                            TextButton(enabled = m.qty > 0, onClick = { toWithdraw = m }) { Text("Retirar") }
                            TextButton(onClick = { toEdit = m }) { Text("Editar") }
                            TextButton(onClick = { toDelete = m }) { Text("Eliminar") }
                        }
                    }
                }
            }
            item {
                Text(
                    "Etiquetas QR y envío automático programado: siguientes módulos de desarrollo.",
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

    toWithdraw?.let { m ->
        WithdrawDialog(
            item = m,
            onConfirm = { updated ->
                persist(stock.map { if (it == m) updated else it })
                toWithdraw = null
            },
            onDismiss = { toWithdraw = null }
        )
    }

    toEdit?.let { m ->
        EditItemDialog(
            item = m,
            stock = stock,
            onSave = { updated ->
                persist(stock.map { if (it == m) updated else it })
                toEdit = null
            },
            onDismiss = { toEdit = null }
        )
    }

    if (showCompanies) {
        AlertDialog(
            onDismissRequest = { showCompanies = false },
            title = { Text("Compañías") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    companies.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CompanyLogo(c.logo, 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(c.name, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                draftError = null
                                draft = CompanyDraft(c, c.name, c.logo)
                            }) { Text("Editar") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    draftError = null
                    draft = CompanyDraft(null, "", null)
                }) { Text("Nueva compañía") }
            },
            dismissButton = { TextButton(onClick = { showCompanies = false }) { Text("Cerrar") } }
        )
    }

    draft?.let { d ->
        AlertDialog(
            onDismissRequest = { closeDraft(d) },
            title = { Text(if (d.original == null) "Nueva compañía" else "Editar compañía") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = d.name, onValueChange = { d.name = it },
                        label = { Text("Nombre") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    CompanyLogo(d.logo, 72.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { logoPicker.launch("image/*") }) {
                            Text(if (d.logo == null) "Elegir logo" else "Cambiar logo")
                        }
                        if (d.logo != null) {
                            TextButton(onClick = {
                                val prev = d.logo
                                if (prev != null && prev != d.original?.logo) deleteLogo(ctx, prev)
                                d.logo = null
                            }) { Text("Quitar") }
                        }
                    }
                    draftError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (d.original != null) {
                        TextButton(onClick = { deleteCompany(d) }) {
                            Text("Eliminar compañía", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { saveCompany(d) }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { closeDraft(d) }) { Text("Cancelar") } }
        )
    }
}

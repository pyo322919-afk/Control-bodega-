package cl.emetelsur.bodegacontrol

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MaterialItem(
    val company: String,
    val code: String,
    val name: String,
    val qty: Int,
    val serials: String = "",
    val minQty: Int = 0,
    /** Fecha y hora de la última modificación (0 = sin registro, de versiones anteriores). */
    val updated: Long = 0L,
    /** Bodega donde está el material y su ubicación dentro de ella (pasillo, estantería). */
    val warehouse: String = DEFAULT_WAREHOUSE,
    val location: String = ""
) {
    /** Stock mínimo configurado y cantidad igual o menor a ese mínimo. */
    val isLow: Boolean get() = minQty > 0 && qty <= minQty

    /** Quiebre: sin stock, o igual/bajo el mínimo fijado. */
    val needsAlert: Boolean get() = qty == 0 || isLow
}

/** [logo] es el nombre del archivo guardado en filesDir (null = sin logo). */
data class Company(val name: String, val logo: String? = null, val color: Int = 0)

/** Colores disponibles para distinguir cada compañía. */
/** Valor especial: la compañía se ve con degradado de varios colores (VTR). */
private val MULTICOLOR: Int = 0xFF7B1FA2.toInt()
private val MULTI_BRUSH = Brush.horizontalGradient(
    listOf(Color(0xFF00ACC1), Color(0xFF7B1FA2), Color(0xFFE5171E))
)

private val COMPANY_PALETTE: List<Int> = listOf(
    0xFFF9A825, 0xFFE5171E, 0xFF0A6CFF, 0xFF2E7D32,
    0xFF6A1B9A, 0xFFEF6C00, 0xFF00838F, 0xFFC2185B
).map { it.toInt() } + MULTICOLOR

private fun nextFreeColor(used: List<Company>): Int {
    val simple = COMPANY_PALETTE.filter { it != MULTICOLOR }
    return simple.firstOrNull { p -> used.none { it.color == p } } ?: simple[used.size % simple.size]
}

/** Esquema de color de la pantalla según la compañía seleccionada. */
private fun companyScheme(base: ColorScheme, argb: Int): ColorScheme {
    val c = Color(argb)
    val on = if (c.luminance() > 0.45f) Color.Black else Color.White
    return base.copy(
        primary = c,
        onPrimary = on,
        primaryContainer = lerp(c, Color.White, 0.78f),
        onPrimaryContainer = Color.Black,
        secondaryContainer = lerp(c, Color.White, 0.70f),
        onSecondaryContainer = Color.Black,
        surfaceTint = c
    )
}

/** Logos incluidos en la app (res/drawable-nodpi). El prefijo "res:" los distingue de los elegidos por el usuario. */
private val BUNDLED_LOGOS = mapOf(
    "vtr" to "res:logo_vtr",
    "claro" to "res:logo_claro",
    "movistar" to "res:logo_movistar"
)

private val DEFAULT_COMPANIES = listOf(
    Company("VTR", BUNDLED_LOGOS["vtr"], MULTICOLOR),
    Company("Claro", BUNDLED_LOGOS["claro"], COMPANY_PALETTE[1]),
    Company("Movistar", BUNDLED_LOGOS["movistar"], COMPANY_PALETTE[2])
)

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
                o.optInt("min", 0),
                o.optLong("upd", 0L),
                o.optString("wh", "").ifBlank { DEFAULT_WAREHOUSE },
                o.optString("loc", "")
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
                .put("upd", m.updated)
                .put("wh", m.warehouse)
                .put("loc", m.location)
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
                Company(
                    o.getString("name"),
                    o.optString("logo", "").takeIf { it.isNotEmpty() },
                    o.optInt("color", 0)
                )
            }.getOrNull()
        }
    }?.takeIf { it.isNotEmpty() } ?: DEFAULT_COMPANIES
    // Si hay materiales de una compañía que no está en la lista, no se pierden.
    val extra = items.map { it.company }.distinct()
        .filter { n -> base.none { it.name == n } }
        .map { Company(it) }
    // Las que no tienen color guardado (versiones anteriores) reciben uno distinto.
    val colored = (base + extra).fold(emptyList<Company>()) { acc, c ->
        val withLogo = c.copy(logo = c.logo ?: BUNDLED_LOGOS[c.name.trim().lowercase()])
        acc + if (withLogo.color == 0) withLogo.copy(color = nextFreeColor(acc)) else withLogo
    }
    return colored
}

private fun saveCompanies(prefs: SharedPreferences, list: List<Company>) {
    val array = JSONArray()
    list.forEach { c -> array.put(JSONObject().put("name", c.name).put("logo", c.logo ?: "").put("color", c.color)) }
    prefs.edit().putString("companies", array.toString()).apply()
}

// ---------------------------------------------------------------- logos

private fun loadLogo(ctx: Context, file: String?): Bitmap? = file?.let {
    runCatching {
        if (it.startsWith("res:")) {
            val id = ctx.resources.getIdentifier(it.removePrefix("res:"), "drawable", ctx.packageName)
            if (id != 0) BitmapFactory.decodeResource(ctx.resources, id) else null
        } else {
            BitmapFactory.decodeFile(File(ctx.filesDir, it).path)
        }
    }.getOrNull()
}

private fun deleteLogo(ctx: Context, file: String) {
    if (file.startsWith("res:")) return // los logos incluidos en la app no se borran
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

/** Logo de la compañía; si no tiene, una insignia con su inicial y su color. */
@Composable
private fun CompanyLogo(file: String?, size: Dp, name: String = "", color: Int = 0) {
    val ctx = LocalContext.current
    val bmp = remember(file) { loadLogo(ctx, file) }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit
        )
    } else if (name.isNotEmpty()) {
        val c = Color(color)
        Box(
            modifier = Modifier.size(size).clip(CircleShape).background(c),
            contentAlignment = Alignment.Center
        ) {
            Text(
                name.first().uppercase(),
                color = if (c.luminance() > 0.45f) Color.Black else Color.White,
                fontWeight = FontWeight.Bold
            )
        }
    } else {
        Spacer(Modifier.size(size))
    }
}

// ---------------------------------------------------------------- lógica

internal fun parseSerials(s: String): List<String> =
    s.split(",").map { it.trim() }.filter { it.isNotEmpty() }

/** Series repetidas dentro de [newSerials] o que ya existen en [others]. */
private fun repeatedSerials(newSerials: List<String>, others: List<MaterialItem>): Set<String> {
    val upper = newSerials.map { it.uppercase() }
    val registered = others.flatMap { parseSerials(it.serials) }.map { it.uppercase() }.toSet()
    return (upper.groupBy { it }.filter { it.value.size > 1 }.keys +
            upper.filter { it in registered }).toSet()
}

/** Si ya existe la misma compañía + código + bodega, suma la cantidad y las series en vez de duplicar la fila. */
private fun addItem(stock: List<MaterialItem>, new: MaterialItem): List<MaterialItem> {
    val idx = stock.indexOfFirst {
        it.company == new.company && it.warehouse == new.warehouse &&
                it.code.equals(new.code, ignoreCase = true)
    }
    if (idx < 0) return stock + new
    val old = stock[idx]
    val merged = old.copy(
        qty = old.qty + new.qty,
        serials = (parseSerials(old.serials) + parseSerials(new.serials)).joinToString(", "),
        minQty = if (new.minQty > 0) new.minQty else old.minQty,
        updated = maxOf(old.updated, new.updated),
        location = if (new.location.isNotBlank()) new.location else old.location
    )
    return stock.toMutableList().also { it[idx] = merged }
}

// ---------------------------------------------------------------- escaneo QR

internal data class QrData(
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
internal fun parseQr(raw: String): QrData {
    val parts = raw.trim().split(";", "|").map { it.trim() }
    return QrData(
        code = parts[0],
        name = parts.getOrNull(1)?.takeIf { it.isNotEmpty() },
        qty = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it >= 1 },
        serials = parts.getOrNull(3)?.takeIf { it.isNotEmpty() },
        minQty = parts.getOrNull(4)?.toIntOrNull()?.takeIf { it >= 0 }
    )
}

internal fun scanQr(ctx: Context, onResult: (String) -> Unit, onError: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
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

// ---------------------------------------------------------------- catálogo de nombres

/** Códigos ya vistos -> nombre, para completar la descripción al escanear. */
private fun catalogName(prefs: SharedPreferences, code: String): String? =
    runCatching { JSONObject(prefs.getString("catalog", "{}")).optString(code.trim().uppercase(), "") }
        .getOrNull()?.takeIf { it.isNotEmpty() }

internal fun rememberName(prefs: SharedPreferences, code: String, name: String) {
    if (code.isBlank() || name.isBlank()) return
    val o = runCatching { JSONObject(prefs.getString("catalog", "{}")) }.getOrNull() ?: JSONObject()
    prefs.edit().putString("catalog", o.put(code.trim().uppercase(), name.trim()).toString()).apply()
}

internal fun knownName(prefs: SharedPreferences, stock: List<MaterialItem>, code: String): String? =
    stock.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) }?.name
        ?: catalogName(prefs, code)

internal fun looksLikeBarcode(code: String) = Regex("^\\d{8,14}$").matches(code.trim())

/**
 * Busca el nombre del producto en una base pública (UPCitemdb, versión gratuita) para códigos de barras.
 * Si no hay internet o no lo conocen, devuelve null. [onResult] se llama en el hilo principal.
 */
internal fun lookupBarcodeOnline(code: String, onResult: (String?) -> Unit) {
    val main = Handler(Looper.getMainLooper())
    Thread {
        val name = runCatching {
            val conn = URL("https://api.upcitemdb.com/prod/trial/lookup?upc=${code.trim()}")
                .openConnection() as HttpURLConnection
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            try {
                if (conn.responseCode != 200) null
                else {
                    val items = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("items")
                    items?.optJSONObject(0)?.optString("title", "")?.trim()?.takeIf { it.isNotEmpty() }
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        main.post { onResult(name) }
    }.start()
}

// ---------------------------------------------------------------- impresión

private class PdfPrintAdapter(private val file: File, private val jobName: String) : PrintDocumentAdapter() {
    override fun onLayout(
        old: PrintAttributes?, new: PrintAttributes?, cancel: CancellationSignal?,
        callback: LayoutResultCallback, extras: Bundle?
    ) {
        if (cancel?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        callback.onLayoutFinished(
            PrintDocumentInfo.Builder(jobName)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                .build(),
            true
        )
    }

    override fun onWrite(
        pages: Array<out PageRange>?, dest: ParcelFileDescriptor, cancel: CancellationSignal?,
        callback: WriteResultCallback
    ) {
        try {
            FileInputStream(file).use { input ->
                FileOutputStream(dest.fileDescriptor).use { out -> input.copyTo(out) }
            }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
            callback.onWriteFailed(e.message)
        }
    }
}

/** Abre el diálogo de impresión de Android (impresoras, "Guardar como PDF", etc.). */
private fun printFile(ctx: Context, file: File, jobName: String) {
    val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
    pm.print(jobName, PdfPrintAdapter(file, jobName), PrintAttributes.Builder().build())
}

// ---------------------------------------------------------------- exportación

internal fun stamp(pattern: String): String = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())

internal fun exportDir(ctx: Context): File =
    File(ctx.cacheDir, "exports").apply {
        mkdirs()
        listFiles()?.forEach { it.delete() } // no acumular archivos viejos
    }

internal fun csvEscape(s: String): String {
    val v = s.replace("\"", "\"\"")
    return if (v.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) "\"$v\"" else v
}

private fun buildCsv(list: List<MaterialItem>): String = buildString {
    append("Compañía;Bodega;Ubicación;Código;Material;Cantidad;Mínimo;Números de serie;Última modificación\n")
    list.forEach {
        append(listOf(
            it.company, it.warehouse, it.location, it.code, it.name, it.qty.toString(), it.minQty.toString(), it.serials,
            if (it.updated > 0) formatTime(it.updated) else ""
        )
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
        var l = "${it.code}  -  ${it.name}  -  x${it.qty}  -  ${it.warehouse}" +
                if (it.location.isNotBlank()) " (${it.location})" else ""
        if (it.minQty > 0) l += "  (mín. ${it.minQty})"
        if (it.isLow) l += "  [STOCK BAJO]"
        if (it.updated > 0) l += "  (${formatTime(it.updated)})"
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

internal fun shareFile(ctx: Context, file: File, mime: String, subject: String, chooserTitle: String) {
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
        val auth = getSharedPreferences("auth", MODE_PRIVATE)
        setContent {
            MaterialTheme {
                // La sesión dura mientras la app esté abierta; al cerrar sesión vuelve al login.
                var loggedIn by rememberSaveable { mutableStateOf(false) }
                if (loggedIn) {
                    BodegaScreen(prefs, auth, onLogout = { loggedIn = false })
                } else {
                    LoginScreen(auth, onSuccess = { loggedIn = true })
                }
            }
        }
    }
}

/** Borrador de la compañía que se está creando o editando. */
private class CompanyDraft(val original: Company?, name: String, logo: String?, color: Int) {
    var name by mutableStateOf(name)
    var logo by mutableStateOf(logo)
    var color by mutableStateOf(color)
}

/** Datos de una salida ya validados. [updated] es el material con su stock final. */
private data class WithdrawInfo(
    val updated: MaterialItem,
    val person: String,
    val responsible: String,
    val reason: String,
    val note: String
)

@Composable
private fun WithdrawDialog(
    item: MaterialItem,
    defaultResponsible: String,
    onConfirm: (WithdrawInfo) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var qty by remember { mutableStateOf("1") }
    var serials by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf(WITHDRAW_REASONS.first()) }
    var person by remember { mutableStateOf("") }
    var responsible by remember { mutableStateOf(defaultResponsible) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Registrar salida") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("${item.name} (${item.code}) · ${item.warehouse} · disponible: ${item.qty}")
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
                Text("Motivo", style = MaterialTheme.typography.labelLarge)
                OptionChips(
                    options = WITHDRAW_REASONS.map { it to it },
                    selected = reason,
                    onSelect = { reason = it }
                )
                OutlinedTextField(
                    value = person, onValueChange = { person = it },
                    label = { Text("Entregado a (destinatario)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = responsible, onValueChange = { responsible = it },
                    label = { Text("Responsable que entrega") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note, onValueChange = { note = it },
                    label = { Text("Observación (opcional)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Al confirmar se genera un comprobante de salida para compartir o imprimir.",
                    style = MaterialTheme.typography.bodySmall
                )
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
                    onConfirm(
                        WithdrawInfo(
                            updated = item.copy(
                                qty = item.qty - q, serials = remaining.joinToString(", "),
                                updated = System.currentTimeMillis()
                            ),
                            person = person.trim(),
                            responsible = responsible.trim(),
                            reason = reason,
                            note = note.trim()
                        )
                    )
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
    var location by remember { mutableStateOf(item.location) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar material · ${item.company} · ${item.warehouse}") },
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
                OutlinedTextField(
                    value = location, onValueChange = { location = it },
                    label = { Text("Ubicación (pasillo / estantería)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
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
                    others.any {
                        it.company == item.company && it.warehouse == item.warehouse &&
                                it.code.equals(code.trim(), ignoreCase = true)
                    } -> "Ya existe ese código en ${item.company} (${item.warehouse})."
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
                            minQty = m, serials = newSerials.joinToString(", "),
                            location = location.trim()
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
private fun BodegaScreen(prefs: SharedPreferences, auth: SharedPreferences, onLogout: () -> Unit) {
    val ctx = LocalContext.current

    var stock by remember { mutableStateOf(loadItems(prefs)) }
    var companies by remember { mutableStateOf(loadCompanies(prefs, stock)) }
    var warehouses by remember { mutableStateOf(loadWarehouses(prefs, stock)) }
    var company by rememberSaveable { mutableStateOf(companies.first().name) }
    var code by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var qty by rememberSaveable { mutableStateOf("1") }
    var minQ by rememberSaveable { mutableStateOf("") }
    var serial by rememberSaveable { mutableStateOf("") }
    var person by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var stateFilter by rememberSaveable { mutableStateOf("Todos") }
    var invRange by rememberTimeRange()
    var whName by rememberSaveable { mutableStateOf(DEFAULT_WAREHOUSE) }
    var loc by rememberSaveable { mutableStateOf("") }
    var whFilter by rememberSaveable { mutableStateOf("Todas") }
    val addWh = if (whName in warehouses) whName else warehouses.first()
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    var toDelete by remember { mutableStateOf<MaterialItem?>(null) }
    var toWithdraw by remember { mutableStateOf<MaterialItem?>(null) }
    var toEdit by remember { mutableStateOf<MaterialItem?>(null) }
    var showCompanies by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<CompanyDraft?>(null) }
    var draftError by remember { mutableStateOf<String?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var showChangePass by remember { mutableStateOf(false) }

    // Pestañas: 0 Inventario, 1 Ingresos y rebajas, 2 Quiebre de stock, 3 Escáner, 4 Panel e informes.
    var tab by rememberSaveable { mutableStateOf(0) }
    var movements by remember { mutableStateOf(loadMovements(prefs)) }
    var scans by remember { mutableStateOf(loadScans(prefs)) }
    var minTarget by remember { mutableStateOf<MaterialItem?>(null) }
    var breakAlert by remember { mutableStateOf<MaterialItem?>(null) }
    var toTransfer by remember { mutableStateOf<MaterialItem?>(null) }
    var showWarehouses by remember { mutableStateOf(false) }
    var receiptFor by remember { mutableStateOf<Movement?>(null) }

    // Si la compañía seleccionada ya no existe (eliminada o renombrada), vuelve a la primera.
    LaunchedEffect(companies) {
        if (companies.none { it.name == company }) company = companies.first().name
    }

    val currentCompany = companies.firstOrNull { it.name == company } ?: companies.first()
    val cName = currentCompany.name
    val current = stock.filter { it.company == cName }
    val q = query.trim()
    val shown = current.filter { m ->
        (whFilter == "Todas" || m.warehouse == whFilter) &&
                (q.isEmpty() ||
                m.code.contains(q, ignoreCase = true) ||
                m.name.contains(q, ignoreCase = true) ||
                m.serials.contains(q, ignoreCase = true)) &&
                when (stateFilter) {
                    "Con stock" -> m.qty > 0
                    "Quiebre" -> m.needsAlert
                    "Sin stock" -> m.qty == 0
                    else -> true
                } &&
                (!invRange.isActive || (m.updated > 0 && invRange.contains(m.updated)))
    }
    val invFiltered = q.isNotEmpty() || stateFilter != "Todos" || invRange.isActive || whFilter != "Todas"
    val lowCount = current.count { it.needsAlert }
    val companyMovements = movements.filter { it.company == cName }
    val companyScans = scans.filter { it.company == cName }

    fun persist(list: List<MaterialItem>) {
        stock = list
        saveItems(prefs, list)
    }

    fun persistMovements(list: List<Movement>) {
        movements = list
        saveMovements(prefs, list)
    }

    fun persistScans(list: List<ScanRecord>) {
        scans = list
        saveScans(prefs, list)
    }

    /** Registra un ingreso o rebaja. [item] es el material ya con su stock final. */
    fun logMove(
        item: MaterialItem, entered: Int, withdrawn: Int,
        serials: String = "", note: String = "", person: String = ""
    ) {
        if (entered == 0 && withdrawn == 0) return
        persistMovements(
            movements + Movement(
                item.company, System.currentTimeMillis(), item.code, item.name,
                serials, entered, withdrawn, item.qty, note, person, item.warehouse
            )
        )
    }

    fun persistWarehouses(list: List<String>) {
        warehouses = list
        saveWarehouses(prefs, list)
    }

    fun addWarehouse(n: String): String? = when {
        n.isEmpty() -> "Ingresa un nombre."
        warehouses.any { it.equals(n, ignoreCase = true) } -> "Ya existe una bodega con ese nombre."
        else -> {
            persistWarehouses(warehouses + n)
            null
        }
    }

    fun renameWarehouse(old: String, n: String): String? = when {
        n.isEmpty() -> "Ingresa un nombre."
        warehouses.any { it != old && it.equals(n, ignoreCase = true) } -> "Ya existe una bodega con ese nombre."
        else -> {
            persistWarehouses(warehouses.map { if (it == old) n else it })
            persist(stock.map { if (it.warehouse == old) it.copy(warehouse = n) else it })
            persistMovements(movements.map { if (it.warehouse == old) it.copy(warehouse = n) else it })
            if (whName == old) whName = n
            if (whFilter == old) whFilter = n
            null
        }
    }

    fun deleteWarehouse(n: String): String? = when {
        warehouses.size <= 1 -> "Debe quedar al menos una bodega."
        stock.any { it.warehouse == n } -> "Antes traslada o elimina los materiales de $n."
        else -> {
            persistWarehouses(warehouses - n)
            if (whFilter == n) whFilter = "Todas"
            null
        }
    }

    /** Mueve [t].qty unidades de [src] a otra bodega: no cambia el stock total, solo dónde está. */
    fun applyTransfer(src: MaterialItem, t: TransferInfo) {
        val now = System.currentTimeMillis()
        val movedU = t.serials.map { it.uppercase() }.toSet()
        val leftSerials = parseSerials(src.serials).filter { it.uppercase() !in movedU }
        val remaining = src.qty - t.qty
        val base = if (remaining > 0) {
            stock.map {
                if (it == src) src.copy(qty = remaining, serials = leftSerials.joinToString(", "), updated = now) else it
            }
        } else {
            stock.filter { it != src }
        }
        val result = addItem(
            base,
            MaterialItem(
                src.company, src.code, src.name, t.qty, t.serials.joinToString(", "), src.minQty, now,
                t.warehouse, t.location
            )
        )
        persist(result)
        val atDest = result.firstOrNull {
            it.company == src.company && it.warehouse == t.warehouse && it.code.equals(src.code, ignoreCase = true)
        }
        val from = src.warehouse + if (src.location.isNotBlank()) " (${src.location})" else ""
        val to = t.warehouse + if (t.location.isNotBlank()) " (${t.location})" else ""
        persistMovements(
            movements + Movement(
                src.company, now, src.code, src.name, t.serials.joinToString(", "), 0, 0,
                atDest?.qty ?: t.qty, "Traslado de ${t.qty} u.: $from → $to", t.person, t.warehouse
            )
        )
    }

    fun shareReceipt(m: Movement) {
        val f = File(exportDir(ctx), "comprobante_${m.receipt}.pdf")
        writePdf(f, "COMPROBANTE DE SALIDA ${m.receipt}", receiptLines(m), loadLogo(ctx, currentCompany.logo))
        shareFile(ctx, f, "application/pdf", "Comprobante ${m.receipt}", "Compartir comprobante")
    }

    /** Genera un informe (PDF o Excel) de la compañía actual o de todas, y lo ofrece para compartir. */
    fun generateReport(allCompanies: Boolean, period: ReportPeriod, excel: Boolean) {
        val (from, to) = periodRange(period)
        val names = if (allCompanies) companies.map { it.name } else listOf(cName)
        val scope = if (allCompanies) "Todas las compañías" else cName
        val data = ReportData(
            title = when (period) {
                ReportPeriod.TODAY -> "Informe diario"
                ReportPeriod.MONTH -> "Informe mensual"
                ReportPeriod.LAST_MONTH -> "Informe mensual (mes anterior)"
            },
            scope = scope,
            from = from,
            to = to,
            companies = names,
            items = stock.filter { it.company in names },
            moves = movements.filter { it.company in names && it.time in from..to }
        )
        val file = File(exportDir(ctx), "informe_${scope}_${stamp("yyyyMMdd_HHmm")}" + if (excel) ".xlsx" else ".pdf")
        if (excel) {
            file.writeBytes(buildXlsx(reportSheets(data)))
            shareFile(ctx, file, XLSX_MIME, "${data.title} · $scope", "Compartir informe Excel")
        } else {
            writePdf(
                file, data.title.uppercase(), reportPdfLines(data),
                if (allCompanies) null else loadLogo(ctx, currentCompany.logo)
            )
            shareFile(ctx, file, "application/pdf", "${data.title} · $scope", "Compartir informe PDF")
        }
    }

    /** Avisa si el material acaba de entrar en quiebre. */
    fun checkBreak(old: MaterialItem, new: MaterialItem) {
        if (!old.needsAlert && new.needsAlert) breakAlert = new
    }

    fun addScan(raw: String) {
        val parsed = parseQr(raw)
        val c = parsed.code
        if (c.isEmpty()) return
        val known = parsed.name ?: knownName(prefs, stock, c) ?: ""
        val now = System.currentTimeMillis()
        val id = maxOf(now, (scans.maxOfOrNull { it.id } ?: 0L) + 1)
        persistScans(scans + ScanRecord(id, cName, now, c, known))
        if (parsed.name != null) rememberName(prefs, c, parsed.name)
        if (known.isEmpty() && looksLikeBarcode(c)) {
            lookupBarcodeOnline(c) { found ->
                if (found != null) {
                    rememberName(prefs, c, found)
                    persistScans(scans.map { if (it.id == id && it.name.isBlank()) it.copy(name = found) else it })
                }
            }
        }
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
        val saved = Company(n, d.logo, d.color)
        if (orig == null) {
            persistCompanies(companies + saved)
            company = n
        } else {
            persistCompanies(companies.map { if (it == orig) saved else it })
            if (orig.name != n) {
                persist(stock.map { if (it.company == orig.name) it.copy(company = n) else it })
                persistMovements(movements.map { if (it.company == orig.name) it.copy(company = n) else it })
                persistScans(scans.map { if (it.company == orig.name) it.copy(company = n) else it })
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
                persistMovements(movements.filter { it.company != orig.name })
                persistScans(scans.filter { it.company != orig.name })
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
        if (d.code != code) name = ""
        code = d.code
        d.name?.let { name = it }
        d.qty?.let { qty = it.toString() }
        d.serials?.let { serial = it }
        d.minQty?.let { minQ = if (it > 0) it.toString() else "" }
        error = null
        info = null
        if (d.name == null) {
            val known = knownName(prefs, stock, d.code)
            if (known != null) {
                name = known
                info = "Nombre encontrado: $known"
            } else if (looksLikeBarcode(d.code)) {
                val scanned = d.code
                info = "Buscando el nombre del producto…"
                lookupBarcodeOnline(scanned) { found ->
                    if (code == scanned) {
                        if (found != null) {
                            if (name.isBlank()) name = found
                            info = "Nombre encontrado: $found"
                        } else {
                            info = "No se encontró el nombre. Escríbelo una vez y la app lo recordará."
                        }
                    }
                }
            }
        }
    }, onError = { error = it })

    fun scanSerial() = scanQr(ctx, onResult = { raw ->
        val v = raw.trim()
        serial = if (serial.isBlank()) v else "${serial.trim().trimEnd(',')}, $v"
        error = null
    }, onError = { error = it })

    fun tryAdd() {
        if (name.isBlank()) knownName(prefs, stock, code)?.let { name = it }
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
            rememberName(prefs, code, name)
            val updatedStock = addItem(
                stock,
                MaterialItem(
                    cName, code.trim(), name.trim(), quantity, newSerials.joinToString(", "), minV,
                    System.currentTimeMillis(), addWh, loc.trim()
                )
            )
            persist(updatedStock)
            updatedStock.firstOrNull {
                it.company == cName && it.warehouse == addWh && it.code.equals(code.trim(), ignoreCase = true)
            }
                ?.let { logMove(it, quantity, 0, newSerials.joinToString(", "), person = person.trim()) }
            code = ""; name = ""; qty = "1"; minQ = ""; serial = ""; person = ""; loc = ""
        }
    }

    fun exportCsv() {
        val f = File(exportDir(ctx), "inventario_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
        // BOM UTF-8 para que Excel muestre bien tildes y ñ.
        f.writeText("\uFEFF" + buildCsv(shown), Charsets.UTF_8)
        shareFile(ctx, f, "text/csv", "Inventario $cName", "Exportar / enviar inventario")
    }

    fun makePdf(dir: File): File {
        val f = File(dir, "inventario_${cName}_${stamp("yyyyMMdd_HHmm")}.pdf")
        val title = if (invFiltered) "INVENTARIO $cName (filtrado)" else "INVENTARIO $cName"
        writePdf(f, title, reportLines(cName, shown), loadLogo(ctx, currentCompany.logo))
        return f
    }

    fun sharePdf() = shareFile(ctx, makePdf(exportDir(ctx)), "application/pdf", "Inventario $cName", "Compartir PDF")

    fun exportMovements(list: List<Movement>) {
        val f = File(exportDir(ctx), "movimientos_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
        f.writeText("\uFEFF" + buildMovementsCsv(list.sortedBy { it.time }), Charsets.UTF_8)
        shareFile(ctx, f, "text/csv", "Ingresos y rebajas $cName", "Exportar movimientos")
    }

    fun exportScans(list: List<ScanRecord>) {
        val f = File(exportDir(ctx), "lecturas_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
        f.writeText("\uFEFF" + buildScansCsv(list.sortedBy { it.time }), Charsets.UTF_8)
        shareFile(ctx, f, "text/csv", "Lecturas $cName", "Exportar lecturas")
    }

    fun printInventory() {
        // Carpeta aparte: exportDir borra su contenido y el trabajo de impresión lee el archivo después.
        val dir = File(ctx.cacheDir, "print").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        printFile(ctx, makePdf(dir), "Inventario $cName")
    }

    // Cada compañía se ve con su propio color y su propio menú.
    MaterialTheme(colorScheme = companyScheme(MaterialTheme.colorScheme, currentCompany.color)) {

    if (showChangePass) ChangePasswordDialog(auth) { showChangePass = false }

    Scaffold(topBar = {
        TopAppBar(
            title = {
                Text("Bodega Chillán · $cName", maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            modifier = if (currentCompany.color == MULTICOLOR) Modifier.background(MULTI_BRUSH) else Modifier,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = if (currentCompany.color == MULTICOLOR) Color.Transparent
                else MaterialTheme.colorScheme.primary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                actionIconContentColor = MaterialTheme.colorScheme.onPrimary
            ),
            actions = {
                TextButton(
                    onClick = { showMenu = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onPrimary)
                ) { Text("⋮") }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        enabled = false,
                        text = { Text("Menú $cName", fontWeight = FontWeight.Bold) },
                        onClick = {}
                    )
                    DropdownMenuItem(
                        enabled = shown.isNotEmpty(),
                        text = { Text("Imprimir inventario") },
                        onClick = { showMenu = false; printInventory() }
                    )
                    DropdownMenuItem(
                        enabled = shown.isNotEmpty(),
                        text = { Text("Compartir informe PDF") },
                        onClick = { showMenu = false; sharePdf() }
                    )
                    DropdownMenuItem(
                        enabled = shown.isNotEmpty(),
                        text = { Text("Exportar CSV") },
                        onClick = { showMenu = false; exportCsv() }
                    )
                    DropdownMenuItem(
                        text = { Text("Editar $cName (logo y color)") },
                        onClick = {
                            showMenu = false
                            draftError = null
                            draft = CompanyDraft(currentCompany, currentCompany.name, currentCompany.logo, currentCompany.color)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Gestionar compañías") },
                        onClick = { showMenu = false; showCompanies = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Gestionar bodegas") },
                        onClick = { showMenu = false; showWarehouses = true }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Cambiar clave") },
                        onClick = { showMenu = false; showChangePass = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Cerrar sesión") },
                        onClick = { showMenu = false; onLogout() }
                    )
                }
            }
        )
    }, bottomBar = {
        NavigationBar {
            NavigationBarItem(
                selected = tab == 0, onClick = { tab = 0 },
                icon = { Text("📦") }, label = { Text("Inventario", maxLines = 1) }
            )
            NavigationBarItem(
                selected = tab == 1, onClick = { tab = 1 },
                icon = { Text("🔁") }, label = { Text("Ingresos", maxLines = 1) }
            )
            NavigationBarItem(
                selected = tab == 2, onClick = { tab = 2 },
                icon = {
                    BadgedBox(badge = { if (lowCount > 0) Badge { Text(lowCount.toString()) } }) { Text("⚠️") }
                },
                label = { Text("Quiebre", maxLines = 1) }
            )
            NavigationBarItem(
                selected = tab == 3, onClick = { tab = 3 },
                icon = { Text("📷") }, label = { Text("Escáner", maxLines = 1) }
            )
            NavigationBarItem(
                selected = tab == 4, onClick = { tab = 4 },
                icon = { Text("📊") }, label = { Text("Panel", maxLines = 1) }
            )
        }
    }) { pad ->
        if (tab != 0) {
            Column(Modifier.padding(pad).imePadding().fillMaxSize()) {
                LazyRow(
                    modifier = Modifier.padding(top = 8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(companies) { c ->
                        FilterChip(
                            selected = c.name == cName,
                            onClick = { company = c.name },
                            label = { Text(c.name) },
                            leadingIcon = { CompanyLogo(c.logo, 22.dp, c.name, c.color) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(c.color),
                                selectedLabelColor =
                                    if (Color(c.color).luminance() > 0.45f) Color.Black else Color.White
                            )
                        )
                    }
                }
                when (tab) {
                    1 -> MovementsTab(
                        movements = companyMovements,
                        stock = current,
                        allStock = stock,
                        onExport = { exportMovements(it) },
                        onReceipt = { receiptFor = it },
                        modifier = Modifier.weight(1f)
                    )
                    2 -> BreakTab(
                        items = current,
                        onSetMin = { minTarget = it },
                        modifier = Modifier.weight(1f)
                    )
                    4 -> DashboardTab(
                        companies = companies,
                        stock = stock,
                        movements = movements,
                        currentCompany = cName,
                        onReport = { all, period, excel -> generateReport(all, period, excel) },
                        modifier = Modifier.weight(1f)
                    )
                    else -> ScannerTab(
                        scans = companyScans,
                        onScanned = { addScan(it) },
                        onRename = { s, newName ->
                            persistScans(scans.map { if (it.id == s.id) it.copy(name = newName) else it })
                            rememberName(prefs, s.code, newName)
                        },
                        onDelete = { s -> persistScans(scans.filter { it.id != s.id }) },
                        onExport = { exportScans(it) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        } else
        // Una sola lista desplazable: el formulario no deja la lista de stock sin espacio
        // en pantallas chicas ni queda tapado por el teclado.
        LazyColumn(
            modifier = Modifier.padding(pad).imePadding().fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Bienvenido(a) Bodega Chillán", style = MaterialTheme.typography.titleMedium)
                        Text("Sesión: ${AdminAuth.userName(auth)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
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
                            leadingIcon = { CompanyLogo(c.logo, 22.dp, c.name, c.color) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(c.color),
                                selectedLabelColor =
                                    if (Color(c.color).luminance() > 0.45f) Color.Black else Color.White
                            )
                        )
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CompanyLogo(currentCompany.logo, 48.dp, cName, currentCompany.color)
                    Spacer(Modifier.width(12.dp))
                    Text(cName, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            item {
                Button(onClick = { scanForm() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Escanear código de barras / QR")
                }
            }
            info?.let { msg -> item { Text(msg, style = MaterialTheme.typography.bodySmall) } }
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
            item {
                OutlinedTextField(
                    value = person, onValueChange = { person = it },
                    label = { Text("Recibido por (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
            if (warehouses.size > 1) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Bodega", style = MaterialTheme.typography.labelLarge)
                        OptionChips(
                            options = warehouses.map { it to it },
                            selected = addWh,
                            onSelect = { whName = it }
                        )
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = loc, onValueChange = { loc = it },
                    label = { Text("Ubicación: pasillo / estantería (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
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
                Button(
                    enabled = shown.isNotEmpty(),
                    onClick = { printInventory() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Imprimir inventario de $cName") }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = shown.isNotEmpty(),
                        onClick = { exportCsv() },
                        modifier = Modifier.weight(1f)
                    ) { Text("Exportar CSV") }
                    OutlinedButton(
                        enabled = shown.isNotEmpty(),
                        onClick = { sharePdf() },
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
            if (warehouses.size > 1) {
                item {
                    OptionChips(
                        options = listOf("Todas" to "Todas las bodegas") + warehouses.map { it to it },
                        selected = whFilter,
                        onSelect = { whFilter = it }
                    )
                }
            }
            item {
                OptionChips(
                    options = listOf(
                        "Todos" to "Todos", "Con stock" to "Con stock",
                        "Quiebre" to "Quiebre", "Sin stock" to "Sin stock"
                    ),
                    selected = stateFilter,
                    onSelect = { stateFilter = it }
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Última modificación", style = MaterialTheme.typography.labelLarge)
                    TimeRangeFilter(range = invRange, onChange = { invRange = it })
                }
            }
            if (invFiltered) {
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
                        Text(
                            "Bodega: ${m.warehouse}" + if (m.location.isNotBlank()) " · ${m.location}" else "",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (m.minQty > 0) Text("Stock mínimo: ${m.minQty}")
                        if (m.isLow) {
                            Text(
                                if (m.qty == 0) "SIN STOCK" else "STOCK BAJO",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        if (m.serials.isNotBlank()) Text("Series: ${m.serials}")
                        if (m.updated > 0) {
                            Text("Última modificación: ${formatTime(m.updated)}", style = MaterialTheme.typography.bodySmall)
                        }
                        Row {
                            TextButton(enabled = m.qty > 0, onClick = { toWithdraw = m }) { Text("Retirar") }
                            TextButton(onClick = { toEdit = m }) { Text("Editar") }
                            TextButton(onClick = { toDelete = m }) { Text("Eliminar") }
                        }
                        if (warehouses.size > 1) {
                            TextButton(onClick = { toTransfer = m }) { Text("Trasladar a otra bodega") }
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
            defaultResponsible = AdminAuth.userName(auth),
            onConfirm = { info ->
                val updated = info.updated
                persist(stock.map { if (it == m) updated else it })
                val left = parseSerials(updated.serials).map { it.uppercase() }.toSet()
                val removed = parseSerials(m.serials).filter { it.uppercase() !in left }
                val move = Movement(
                    updated.company, System.currentTimeMillis(), updated.code, updated.name,
                    removed.joinToString(", "), 0, m.qty - updated.qty, updated.qty, info.note,
                    info.person, updated.warehouse, info.responsible, info.reason, nextReceipt(prefs)
                )
                persistMovements(movements + move)
                checkBreak(m, updated)
                receiptFor = move
                toWithdraw = null
            },
            onDismiss = { toWithdraw = null }
        )
    }

    toTransfer?.let { m ->
        TransferDialog(
            item = m,
            warehouses = warehouses,
            onConfirm = { t ->
                applyTransfer(m, t)
                toTransfer = null
            },
            onDismiss = { toTransfer = null }
        )
    }

    receiptFor?.let { m ->
        AlertDialog(
            onDismissRequest = { receiptFor = null },
            title = { Text("Comprobante ${m.receipt}") },
            text = {
                Text(
                    "${m.name} · ${m.withdrawn} u.\n" +
                            (if (m.person.isNotBlank()) "Entregado a ${m.person}\n" else "") +
                            "Puedes compartirlo en PDF o imprimirlo para la firma."
                )
            },
            confirmButton = {
                TextButton(onClick = { shareReceipt(m); receiptFor = null }) { Text("Compartir PDF") }
            },
            dismissButton = { TextButton(onClick = { receiptFor = null }) { Text("Cerrar") } }
        )
    }

    if (showWarehouses) {
        WarehousesDialog(
            warehouses = warehouses,
            stock = stock,
            onAdd = { addWarehouse(it) },
            onRename = { old, n -> renameWarehouse(old, n) },
            onDelete = { deleteWarehouse(it) },
            onDismiss = { showWarehouses = false }
        )
    }

    toEdit?.let { m ->
        EditItemDialog(
            item = m,
            stock = stock,
            onSave = { edited ->
                val updated = edited.copy(updated = System.currentTimeMillis())
                persist(stock.map { if (it == m) updated else it })
                val diff = updated.qty - m.qty
                if (diff > 0) logMove(updated, diff, 0, note = "Ajuste manual")
                if (diff < 0) logMove(updated, 0, -diff, note = "Ajuste manual")
                checkBreak(m, updated)
                toEdit = null
            },
            onDismiss = { toEdit = null }
        )
    }

    minTarget?.let { m ->
        SetMinDialog(
            item = m,
            onSave = { v ->
                val updated = m.copy(minQty = v, updated = System.currentTimeMillis())
                persist(stock.map { if (it == m) updated else it })
                checkBreak(m, updated)
                minTarget = null
            },
            onDismiss = { minTarget = null }
        )
    }

    breakAlert?.let { m ->
        AlertDialog(
            onDismissRequest = { breakAlert = null },
            title = { Text("¡Quiebre de stock!") },
            text = {
                Text(
                    if (m.qty == 0) "${m.name} (${m.code}) se quedó sin stock."
                    else "${m.name} (${m.code}) quedó en ${m.qty}, bajo su mínimo de ${m.minQty}."
                )
            },
            confirmButton = {
                TextButton(onClick = { breakAlert = null; tab = 2 }) { Text("Ver quiebres") }
            },
            dismissButton = { TextButton(onClick = { breakAlert = null }) { Text("Cerrar") } }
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
                            CompanyLogo(c.logo, 36.dp, c.name, c.color)
                            Spacer(Modifier.width(10.dp))
                            Text(c.name, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                draftError = null
                                draft = CompanyDraft(c, c.name, c.logo, c.color)
                            }) { Text("Editar") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    draftError = null
                    draft = CompanyDraft(null, "", null, nextFreeColor(companies))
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
                    CompanyLogo(d.logo, 72.dp, d.name.ifBlank { "?" }, d.color)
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
                    Text("Color de la compañía", style = MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(COMPANY_PALETTE) { col ->
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (col == MULTICOLOR) Modifier.background(MULTI_BRUSH)
                                        else Modifier.background(Color(col))
                                    )
                                    .border(
                                        if (d.color == col) 3.dp else 0.dp,
                                        MaterialTheme.colorScheme.onSurface,
                                        CircleShape
                                    )
                                    .clickable { d.color = col }
                            )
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

    } // MaterialTheme de la compañía
}

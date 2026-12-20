package cl.emetelsur.bodegacontrol

import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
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
import android.widget.Toast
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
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
    val location: String = "",
    val photo: String? = null,
    /** Fecha y hora (ms) en que el material entró al inventario; 0 = no se registró. */
    val addedAt: Long = 0L,
    /** Fecha y hora (ms) de la última modificación; 0 = no se registró. */
    val updatedAt: Long = 0L,
    /** Bodega donde está el material (cambia solo con un traslado). */
    val warehouse: String = DEFAULT_WAREHOUSE
) {
    /** Último movimiento del material (modificación o, si no hay, ingreso). */
    val activity: Long get() = maxOf(updatedAt, addedAt)

    /** Stock mínimo configurado y cantidad igual o menor a ese mínimo. */
    val isLow: Boolean get() = minQty > 0 && qty <= minQty

    /** Quiebre: sin stock, o igual/bajo el mínimo fijado. */
    val needsAlert: Boolean get() = qty == 0 || isLow
}

/** Pestañas que se abren desde "Más" (mantienen resaltado ese botón). */
internal val MORE_TABS = setOf(2, 4, 5, 8, 9, 10, 11, 12)

/** Pestañas que no dependen de la compañía elegida (no muestran la fila de compañías). */
internal val NO_COMPANY_TABS = setOf(6, 7, 11, 12)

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

internal fun loadItems(prefs: SharedPreferences): List<MaterialItem> {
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
                o.optString("loc", ""),
                o.optString("photo", "").takeIf { it.isNotEmpty() },
                o.optLong("added", 0L),
                o.optLong("updated", 0L),
                o.optString("wh", "").ifBlank { DEFAULT_WAREHOUSE }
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
                .put("loc", m.location)
                .put("photo", m.photo ?: "")
                .put("added", m.addedAt)
                .put("updated", m.updatedAt)
                .put("wh", m.warehouse)
        )
    }
    prefs.edit().putString("items", array.toString()).apply()
}

internal fun loadCompanies(prefs: SharedPreferences, items: List<MaterialItem>): List<Company> {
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
        minQty = if (new.minQty > 0) new.minQty else old.minQty,
        location = if (new.location.isNotBlank()) new.location else old.location,
        photo = new.photo ?: old.photo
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
    val activity = generateSequence(ctx) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<MainActivity>().firstOrNull()
    if (activity == null) {
        onError("No se pudo abrir el escáner.")
        return
    }
    activity.launchScan { raw ->
        // raw == null: el usuario cerró el escáner; no es un error que mostrar.
        if (raw != null) {
            if (raw.isBlank()) onError("No se pudo leer el código.") else onResult(raw)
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
    append("Compañía;Código;Material;Cantidad;Mínimo;Ubicación;Números de serie;Fecha de ingreso;Última modificación;Bodega\n")
    list.forEach {
        append(listOf(it.company, it.code, it.name, it.qty.toString(), it.minQty.toString(), it.location, it.serials,
            formatTimeOrBlank(it.addedAt), formatTimeOrBlank(it.updatedAt), it.warehouse)
            .joinToString(";") { f -> csvEscape(f) })
        append("\n")
    }
}

internal fun reportLines(company: String, list: List<MaterialItem>, filterNote: String = ""): List<String> {
    val low = list.count { it.isLow }
    val lines = mutableListOf(
        "Compañía: $company",
        "Fecha: ${stamp("dd-MM-yyyy HH:mm")}",
        "Total: ${list.sumOf { it.qty }} unidades en ${list.size} materiales"
    )
    if (low > 0) lines += "Materiales con stock bajo: $low"
    if (filterNote.isNotBlank()) lines += "Filtro aplicado: $filterNote"
    lines += ""
    list.forEach {
        var l = "${it.code}  -  ${it.name}  -  x${it.qty}"
        if (it.minQty > 0) l += "  (mín. ${it.minQty})"
        if (it.isLow) l += "  [STOCK BAJO]"
        lines += l
        if (it.location.isNotBlank()) lines += "      Ubicación: ${it.location}"
        lines += "      Bodega: ${it.warehouse}"
        if (it.addedAt > 0L || it.updatedAt > 0L) {
            lines += "      Ingreso: ${formatTimeOrBlank(it.addedAt).ifBlank { "-" }}  ·  " +
                    "Modificado: ${formatTimeOrBlank(it.updatedAt).ifBlank { "-" }}"
        }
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

internal fun writePdf(file: File, title: String, lines: List<String>, logo: Bitmap?) {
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
    private var scanCallback: ((String?) -> Unit)? = null

    // Lector propio con la cámara del teléfono (ZXing): funciona sin internet ni Google Play Services.
    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val cb = scanCallback
        scanCallback = null
        cb?.invoke(result?.contents)
    }

    internal fun launchScan(callback: (String?) -> Unit) {
        scanCallback = callback
        scanLauncher.launch(
            ScanOptions()
                .setCaptureActivity(PortraitCaptureActivity::class.java)
                .setPrompt("Apunta al código de barras o QR")
                .setBeepEnabled(true)
                .setOrientationLocked(false)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("stock", MODE_PRIVATE)
        val auth = getSharedPreferences("auth", MODE_PRIVATE)
        // Deja vigente el envío programado (también tras actualizar la app).
        ReportSchedule.schedule(applicationContext)
        setContent {
            MaterialTheme {
                // La sesión dura mientras la app esté abierta; al cerrar sesión vuelve al login.
                var session by rememberSaveable { mutableStateOf<String?>(null) }
                val rec = session?.let { AdminAuth.find(auth, it) }?.takeIf { it.active }
                if (rec != null) {
                    BodegaScreen(
                        prefs, auth, rec.name, rec.role,
                        onLogout = {
                            ActivityLog.add(prefs, rec.name, "Cerró sesión")
                            session = null
                        }
                    )
                } else {
                    LoginScreen(
                        auth,
                        onSuccess = {
                            ActivityLog.add(prefs, it.name, "Inició sesión (${it.role.label})")
                            session = it.name
                        },
                        onFailed = { ActivityLog.add(prefs, "—", "Intento de acceso fallido con el usuario \"$it\"") }
                    )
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

@Composable
private fun WithdrawDialog(
    item: MaterialItem,
    onConfirm: (updated: MaterialItem, person: String, deliveredTo: String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var qty by remember { mutableStateOf("1") }
    var serials by remember { mutableStateOf("") }
    var person by remember { mutableStateOf("") }
    var deliveredTo by remember { mutableStateOf("") }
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
                OutlinedTextField(
                    value = person, onValueChange = { person = it },
                    label = { Text("Retirado por (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = deliveredTo, onValueChange = { deliveredTo = it },
                    label = { Text("Entregado a (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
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
                        item.copy(qty = item.qty - q, serials = remaining.joinToString(", ")),
                        person.trim(), deliveredTo.trim()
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
    var photo by remember { mutableStateOf(item.photo) }
    var error by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val photoBmp = remember(photo) { loadLogo(ctx, photo) }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val f = importPhoto(ctx, uri)
            if (f != null) {
                // Si ya había una foto nueva sin guardar, se descarta; la original se borra al guardar.
                if (photo != null && photo != item.photo) deletePhotoFile(ctx, photo)
                photo = f
            } else error = "No se pudo leer la imagen."
        }
    }
    val close = {
        if (photo != null && photo != item.photo) deletePhotoFile(ctx, photo)
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = close,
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
                    value = location, onValueChange = { location = it },
                    label = { Text("Ubicación (ej. Estante A-3)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = serials, onValueChange = { serials = it },
                    label = { Text("Números de serie (separados por coma)") },
                    modifier = Modifier.fillMaxWidth()
                )
                photoBmp?.let {
                    Image(
                        bitmap = it.asImageBitmap(), contentDescription = name,
                        modifier = Modifier.size(120.dp).clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickPhoto.launch("image/*") }) {
                        Text(if (photo == null) "Agregar foto" else "Cambiar foto")
                    }
                    if (photo != null) {
                        TextButton(onClick = {
                            if (photo != item.photo) deletePhotoFile(ctx, photo)
                            photo = null
                        }) { Text("Quitar foto") }
                    }
                }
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
                    if (item.photo != null && item.photo != photo) deletePhotoFile(ctx, item.photo)
                    onSave(
                        item.copy(
                            code = code.trim(), name = name.trim(), qty = q,
                            minQty = m, serials = newSerials.joinToString(", "),
                            location = location.trim(), photo = photo
                        )
                    )
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BodegaScreen(
    prefs: SharedPreferences, auth: SharedPreferences, user: String, role: Role, onLogout: () -> Unit
) {
    val ctx = LocalContext.current

    var stock by remember { mutableStateOf(loadItems(prefs)) }
    var companies by remember { mutableStateOf(loadCompanies(prefs, stock)) }
    var company by rememberSaveable { mutableStateOf(companies.first().name) }
    var code by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var qty by rememberSaveable { mutableStateOf("1") }
    var minQ by rememberSaveable { mutableStateOf("") }
    var serial by rememberSaveable { mutableStateOf("") }
    var loc by rememberSaveable { mutableStateOf("") }
    var receivedBy by rememberSaveable { mutableStateOf("") }
    var whIn by rememberSaveable { mutableStateOf(DEFAULT_WAREHOUSE) }
    var whF by rememberSaveable { mutableStateOf("") }
    var statusF by rememberSaveable { mutableStateOf(0) }
    var periodF by rememberSaveable { mutableStateOf(0) }
    var sortF by rememberSaveable { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    var toDelete by remember { mutableStateOf<MaterialItem?>(null) }
    var toWithdraw by remember { mutableStateOf<MaterialItem?>(null) }
    var toEdit by remember { mutableStateOf<MaterialItem?>(null) }
    var toTransfer by remember { mutableStateOf<MaterialItem?>(null) }
    var historyOf by remember { mutableStateOf<MaterialItem?>(null) }
    var showCompanies by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<CompanyDraft?>(null) }
    var draftError by remember { mutableStateOf<String?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var showChangePass by remember { mutableStateOf(false) }
    var showSchedule by remember { mutableStateOf(false) }

    // Pestañas: 0 Inventario, 1 Movimientos, 2 Quiebre, 3 Escáner, 4 Conteo, 5 Contactos, 6 Panel, 7 Más.
    var tab by rememberSaveable { mutableStateOf(6) }
    var movements by remember { mutableStateOf(loadMovements(prefs)) }
    var scans by remember { mutableStateOf(loadScans(prefs)) }
    var minTarget by remember { mutableStateOf<MaterialItem?>(null) }
    var breakAlert by remember { mutableStateOf<MaterialItem?>(null) }
    var counts by remember { mutableStateOf(loadCounts(prefs)) }
    var contacts by remember { mutableStateOf(loadContacts(prefs)) }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }

    // Si la compañía seleccionada ya no existe (eliminada o renombrada), vuelve a la primera.
    LaunchedEffect(companies) {
        if (companies.none { it.name == company }) company = companies.first().name
    }

    val currentCompany = companies.firstOrNull { it.name == company } ?: companies.first()
    val cName = currentCompany.name
    val current = stock.filter { it.company == cName }
    val warehouses = current.map { it.warehouse }.distinct().sorted()
    val allWarehouses = (stock.map { it.warehouse } + DEFAULT_WAREHOUSE).distinct().sorted()
    val whActive = whF.takeIf { it in warehouses } ?: ""
    val q = query.trim()
    val since = periodStart(periodF)
    val filtered = current.filter {
        (q.isEmpty() ||
                it.code.contains(q, ignoreCase = true) ||
                it.name.contains(q, ignoreCase = true) ||
                it.serials.contains(q, ignoreCase = true) ||
                it.location.contains(q, ignoreCase = true)) &&
                when (statusF) {
                    1 -> it.qty > 0 && !it.isLow
                    2 -> it.qty > 0 && it.isLow
                    3 -> it.qty == 0
                    else -> true
                } &&
                (since == 0L || it.activity >= since) &&
                (whActive.isEmpty() || it.warehouse == whActive)
    }
    val shown = when (sortF) {
        1 -> filtered.sortedByDescending { it.activity }
        2 -> filtered.sortedBy { it.name.lowercase() }
        else -> filtered
    }
    val filtersOn = q.isNotEmpty() || statusF != 0 || periodF != 0 || whActive.isNotEmpty()
    val filterNote = listOfNotNull(
        if (q.isNotEmpty()) "búsqueda \"$q\"" else null,
        if (statusF != 0) STATUS_OPTIONS[statusF].lowercase() else null,
        if (periodF != 0) "actividad ${PERIODS[periodF].lowercase()}" else null,
        if (whActive.isNotEmpty()) "bodega $whActive" else null
    ).joinToString(", ")
    val lowCount = current.count { it.needsAlert }
    fun act(text: String) = ActivityLog.add(prefs, user, text)
    var activityTick by remember { mutableStateOf(0) }
    val moreEntries = listOfNotNull(
        MoreEntry(2, "⚠️", "Quiebre de stock", "Materiales bajo el mínimo o sin stock", lowCount),
        if (role.canCount) MoreEntry(4, "📋", "Conteo físico", "Compara lo contado con el sistema y ajusta") else null,
        MoreEntry(5, "👤", "Contactos", "Teléfonos, correos y direcciones"),
        if (role.canActivity) MoreEntry(12, "🧾", "Registro de actividades", "Quién hizo qué y cuándo") else null,
        if (role.canUsers) MoreEntry(11, "🔐", "Usuarios y permisos", "Administrador, supervisor y bodeguero") else null
    )
    val companyMovements = movements.filter { it.company == cName }
    val companyScans = scans.filter { it.company == cName }

    fun persist(list: List<MaterialItem>) {
        // Cada material nuevo recibe su fecha y hora de ingreso; cada cambio, su última modificación.
        val now = System.currentTimeMillis()
        val before = stock.toSet()
        val beforeKeys = stock.map { it.company to it.code.lowercase() }.toSet()
        val stamped = list.map { m ->
            if (m in before) m
            else m.copy(
                addedAt = if (m.addedAt == 0L && (m.company to m.code.lowercase()) !in beforeKeys) now else m.addedAt,
                updatedAt = now
            )
        }
        stock = stamped
        saveItems(prefs, stamped)
    }

    fun persistMovements(list: List<Movement>) {
        movements = list
        saveMovements(prefs, list)
    }

    fun persistContacts(list: List<Contact>) {
        contacts = list
        saveContacts(prefs, list)
    }

    fun persistScans(list: List<ScanRecord>) {
        scans = list
        saveScans(prefs, list)
    }

    /** Deja constancia de un evento (con o sin cambio de cantidad). [item] ya viene con su estado final. */
    fun logEvent(
        item: MaterialItem, kind: String, entered: Int = 0, withdrawn: Int = 0, serials: String = "",
        note: String = "", person: String = "", deliveredTo: String = ""
    ) {
        persistMovements(
            movements + Movement(
                item.company, System.currentTimeMillis(), item.code, item.name,
                serials, entered, withdrawn, item.qty, note,
                kind, person, deliveredTo, item.warehouse, user
            )
        )
    }

    /** Registra un ingreso o rebaja. [item] es el material ya con su stock final. */
    fun logMove(
        item: MaterialItem, entered: Int, withdrawn: Int, serials: String = "", note: String = "",
        kind: String = "", person: String = "", deliveredTo: String = ""
    ) {
        if (entered == 0 && withdrawn == 0) return
        logEvent(
            item, kind.ifBlank { if (entered > 0) K_IN else K_OUT },
            entered, withdrawn, serials, note, person, deliveredTo
        )
    }

    /** Avisa si el material acaba de entrar en quiebre. */
    fun checkBreak(old: MaterialItem, new: MaterialItem) {
        if (!old.needsAlert && new.needsAlert) {
            breakAlert = new
            Notifier.notifyBreak(ctx, new)
        }
    }

    // Android 13+: pide permiso para las notificaciones de quiebre una sola vez al entrar.
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!Notifier.canNotify(ctx)) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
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
            act("Creó la compañía $n")
            company = n
        } else {
            persistCompanies(companies.map { if (it == orig) saved else it })
            if (orig.name != n) {
                persist(stock.map { if (it.company == orig.name) it.copy(company = n) else it })
                persistMovements(movements.map { if (it.company == orig.name) it.copy(company = n) else it })
                persistScans(scans.map { if (it.company == orig.name) it.copy(company = n) else it })
                persistContacts(contacts.map { if (it.company == orig.name) it.copy(company = n) else it })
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
                act("Eliminó la compañía ${orig.name}")
                persistMovements(movements.filter { it.company != orig.name })
                persistScans(scans.filter { it.company != orig.name })
                persistContacts(contacts.filter { it.company != orig.name })
                if (company == orig.name) company = rest.first().name
                val l = d.logo
                if (l != null && l != orig.logo) deleteLogo(ctx, l)
                draft = null
                draftError = null
            }
        }
    }

    fun makeLabels(dir: File, list: List<MaterialItem>, base: String): File {
        val f = File(dir, "${base}_${stamp("yyyyMMdd_HHmm")}.pdf")
        writeLabelsPdf(f, list)
        return f
    }

    /** Etiquetas de lo que se ve en pantalla (respeta los filtros) o de un solo material. */
    fun shareLabels(list: List<MaterialItem>, base: String) =
        shareFile(ctx, makeLabels(exportDir(ctx), list, base), "application/pdf", "Etiquetas QR $cName", "Compartir etiquetas QR")

    fun printLabels() {
        val dir = File(ctx.cacheDir, "print").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        printFile(ctx, makeLabels(dir, shown, "etiquetas_$cName"), "Etiquetas QR $cName")
    }

    fun persistCounts(map: Map<String, String>) {
        counts = map
        saveCounts(prefs, map)
    }

    fun exportPhysical() {
        val f = File(exportDir(ctx), "conteo_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
        f.writeText("\uFEFF" + buildPhysicalCsv(current, counts), Charsets.UTF_8)
        shareFile(ctx, f, "text/csv", "Inventario físico $cName", "Exportar conteo")
    }

    /** Deja el stock igual a lo contado y registra cada diferencia como movimiento. */
    fun applyPhysical() {
        var list = stock
        var n = 0
        current.forEach { m ->
            val c = counts[physicalKey(m)]?.toIntOrNull() ?: return@forEach
            if (c == m.qty) return@forEach
            val upd = m.copy(qty = c)
            list = list.map { if (it == m) upd else it }
            logMove(upd, maxOf(c - m.qty, 0), maxOf(m.qty - c, 0), note = "Inventario físico", kind = K_COUNT)
            checkBreak(m, upd)
            n++
        }
        persist(list)
        persistCounts(counts.filterKeys { !it.startsWith("$cName|") })
        Toast.makeText(ctx, "Se ajustaron $n material(es).", Toast.LENGTH_LONG).show()
    }

    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val ok = runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(buildBackup(ctx, prefs).toByteArray(Charsets.UTF_8)) }
            }.isSuccess
            if (ok) act("Guardó un respaldo")
            Toast.makeText(ctx, if (ok) "Respaldo guardado." else "No se pudo guardar el respaldo.", Toast.LENGTH_LONG).show()
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingRestore = uri
    }

    fun doRestore(uri: Uri) {
        val text = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()
        if (text != null && restoreBackup(ctx, prefs, text)) {
            stock = loadItems(prefs)
            companies = loadCompanies(prefs, stock)
            movements = loadMovements(prefs)
            scans = loadScans(prefs)
            counts = loadCounts(prefs)
            contacts = loadContacts(prefs)
            company = companies.first().name
            act("Restauró un respaldo")
            Toast.makeText(ctx, "Respaldo restaurado.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(ctx, "El archivo no es un respaldo de Bodega Control.", Toast.LENGTH_LONG).show()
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
                    location = loc.trim(),
                    warehouse = whIn.trim().ifBlank { DEFAULT_WAREHOUSE }
                )
            )
            persist(updatedStock)
            updatedStock.firstOrNull { it.company == cName && it.code.equals(code.trim(), ignoreCase = true) }
                ?.let { logMove(it, quantity, 0, newSerials.joinToString(", "), kind = K_IN, person = receivedBy.trim()) }
            code = ""; name = ""; qty = "1"; minQ = ""; serial = ""; loc = ""; receivedBy = ""
        }
    }

    fun exportCsv() {
        val f = File(exportDir(ctx), "inventario_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
        // BOM UTF-8 para que Excel muestre bien tildes y ñ.
        f.writeText("\uFEFF" + buildCsv(shown), Charsets.UTF_8)
        act("Exportó el inventario de $cName (CSV)")
        shareFile(ctx, f, "text/csv", "Inventario $cName", "Exportar / enviar inventario")
    }

    fun makePdf(dir: File): File {
        val f = File(dir, "inventario_${cName}_${stamp("yyyyMMdd_HHmm")}.pdf")
        writePdf(f, "INVENTARIO $cName", reportLines(cName, shown, filterNote), loadLogo(ctx, currentCompany.logo))
        return f
    }

    fun sharePdf() = shareFile(ctx, makePdf(exportDir(ctx)), "application/pdf", "Inventario $cName", "Compartir PDF")

    fun exportMovements() {
        val f = File(exportDir(ctx), "movimientos_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
        f.writeText("\uFEFF" + buildMovementsCsv(companyMovements.sortedBy { it.time }), Charsets.UTF_8)
        shareFile(ctx, f, "text/csv", "Ingresos y rebajas $cName", "Exportar movimientos")
    }

    fun exportContacts() {
        val f = File(exportDir(ctx), "contactos_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
        f.writeText("\uFEFF" + buildContactsCsv(contacts.filter { it.company == cName }), Charsets.UTF_8)
        shareFile(ctx, f, "text/csv", "Contactos $cName", "Exportar contactos")
    }

    fun exportScans() {
        val f = File(exportDir(ctx), "lecturas_${cName}_${stamp("yyyyMMdd_HHmm")}.csv")
        f.writeText("\uFEFF" + buildScansCsv(companyScans.sortedBy { it.time }), Charsets.UTF_8)
        shareFile(ctx, f, "text/csv", "Lecturas $cName", "Exportar lecturas")
    }

    fun printInventory() {
        // Carpeta aparte: exportDir borra su contenido y el trabajo de impresión lee el archivo después.
        val dir = File(ctx.cacheDir, "print").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        printFile(ctx, makePdf(dir), "Inventario $cName")
    }

    // Cada compañía se ve con su propio color y su propio menú.
    MaterialTheme(colorScheme = companyScheme(MaterialTheme.colorScheme, currentCompany.color)) {

    if (showChangePass) ChangePasswordDialog(auth, user) { showChangePass = false; ActivityLog.add(prefs, user, "Cambió su clave") }
    if (showSchedule) ScheduleDialog(onSaved = { act(it) }) { showSchedule = false }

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
                    if (role.canReports) DropdownMenuItem(
                        enabled = shown.isNotEmpty(),
                        text = { Text("Imprimir inventario") },
                        onClick = { showMenu = false; printInventory() }
                    )
                    if (role.canReports) DropdownMenuItem(
                        enabled = shown.isNotEmpty(),
                        text = { Text("Compartir informe PDF") },
                        onClick = { showMenu = false; sharePdf() }
                    )
                    if (role.canReports) DropdownMenuItem(
                        enabled = shown.isNotEmpty(),
                        text = { Text("Exportar CSV") },
                        onClick = { showMenu = false; exportCsv() }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        enabled = shown.isNotEmpty(),
                        text = { Text("Imprimir etiquetas QR") },
                        onClick = { showMenu = false; printLabels() }
                    )
                    DropdownMenuItem(
                        enabled = shown.isNotEmpty(),
                        text = { Text("Compartir etiquetas QR (PDF)") },
                        onClick = { showMenu = false; shareLabels(shown, "etiquetas_$cName") }
                    )
                    if (role.canSchedule) DropdownMenuItem(
                        text = { Text("Envío programado del informe") },
                        onClick = { showMenu = false; showSchedule = true }
                    )
                    HorizontalDivider()
                    if (role.canCompanies) DropdownMenuItem(
                        text = { Text("Editar $cName (logo y color)") },
                        onClick = {
                            showMenu = false
                            draftError = null
                            draft = CompanyDraft(currentCompany, currentCompany.name, currentCompany.logo, currentCompany.color)
                        }
                    )
                    if (role.canCompanies) DropdownMenuItem(
                        text = { Text("Gestionar compañías") },
                        onClick = { showMenu = false; showCompanies = true }
                    )
                    HorizontalDivider()
                    if (role.canBackup) DropdownMenuItem(
                        text = { Text("Guardar respaldo (archivo o nube)") },
                        onClick = { showMenu = false; saveBackup.launch("respaldo_bodega_${stamp("yyyyMMdd_HHmm")}.json") }
                    )
                    if (role.canRestore) DropdownMenuItem(
                        text = { Text("Restaurar respaldo") },
                        onClick = { showMenu = false; openBackup.launch(arrayOf("*/*")) }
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
                selected = tab == 6, onClick = { tab = 6 },
                icon = { Text("📊") }, label = { Text("Panel", maxLines = 1) }
            )
            NavigationBarItem(
                selected = tab == 0, onClick = { tab = 0 },
                icon = { Text("📦") }, label = { Text("Inventario", maxLines = 1) }
            )
            NavigationBarItem(
                selected = tab == 1, onClick = { tab = 1 },
                icon = { Text("🔁") }, label = { Text("Movimientos", maxLines = 1) }
            )
            NavigationBarItem(
                selected = tab == 3, onClick = { tab = 3 },
                icon = { Text("📷") }, label = { Text("Escáner", maxLines = 1) }
            )
            NavigationBarItem(
                selected = tab in MORE_TABS || tab == 7, onClick = { tab = 7 },
                icon = {
                    BadgedBox(badge = { if (lowCount > 0) Badge { Text(lowCount.toString()) } }) { Text("☰") }
                },
                label = { Text("Más", maxLines = 1) }
            )
        }
    }) { pad ->
        if (tab != 0) {
            Column(Modifier.padding(pad).imePadding().fillMaxSize()) {
                if (tab !in NO_COMPANY_TABS) LazyRow(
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
                    6 -> DashboardTab(
                        companies = companies,
                        stock = stock,
                        movements = movements,
                        onOpenCompany = { company = it; tab = 0 },
                        onOpenBreaks = { tab = 2 },
                        modifier = Modifier.weight(1f)
                    )
                    11 -> { if (role.canUsers) UsersTab(
                        auth = auth, currentUser = user, onLog = { act(it) }, modifier = Modifier.weight(1f)
                    ) }
                    12 -> { if (role.canActivity) {
                        val rows = remember(movements, activityTick, tab) {
                            (ActivityLog.load(prefs) + movements.filter { it.user.isNotBlank() }
                                .map { ActivityEntry(it.time, it.user, movementActivity(it)) })
                        }
                        ActivityTab(
                            rows = rows,
                            onExport = { list ->
                                val f = File(exportDir(ctx), "actividad_${stamp("yyyyMMdd_HHmm")}.csv")
                                f.writeText("\uFEFF" + buildActivityCsv(list), Charsets.UTF_8)
                                shareFile(ctx, f, "text/csv", "Registro de actividades", "Exportar actividades")
                            },
                            modifier = Modifier.weight(1f)
                        )
                    } }
                    7 -> MoreTab(
                        entries = moreEntries,
                        onOpen = { tab = it },
                        modifier = Modifier.weight(1f)
                    )
                    1 -> MovementsTab(
                        movements = companyMovements,
                        onExport = { exportMovements() },
                        modifier = Modifier.weight(1f)
                    )
                    2 -> BreakTab(
                        items = current,
                        onSetMin = { minTarget = it },
                        canEdit = role.canEdit,
                        modifier = Modifier.weight(1f)
                    )
                    4 -> { if (role.canCount) PhysicalTab(
                        materials = current,
                        counts = counts,
                        onCount = { m, v -> persistCounts(counts + (physicalKey(m) to v)) },
                        onApply = { applyPhysical() },
                        onClear = { persistCounts(counts.filterKeys { !it.startsWith("$cName|") }) },
                        onExport = { exportPhysical() },
                        modifier = Modifier.weight(1f)
                    ) }
                    5 -> ContactsTab(
                        company = cName,
                        canEdit = role.canContacts,
                        contacts = contacts.filter { it.company == cName },
                        onSave = { c ->
                            persistContacts(
                                if (contacts.any { it.id == c.id }) contacts.map { if (it.id == c.id) c else it }
                                else contacts + c
                            )
                        },
                        onDelete = { c -> persistContacts(contacts.filter { it.id != c.id }) },
                        onExport = { exportContacts() },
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
                        onExport = { exportScans() },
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
                        Text("Sesión: $user · ${role.label}", style = MaterialTheme.typography.bodySmall)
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
                    if (role.canCompanies) TextButton(onClick = { showCompanies = true }) { Text("Gestionar") }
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
                    value = loc, onValueChange = { loc = it },
                    label = { Text("Ubicación en bodega (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                OutlinedTextField(
                    value = whIn, onValueChange = { whIn = it },
                    label = { Text("Bodega") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                OutlinedTextField(
                    value = receivedBy, onValueChange = { receivedBy = it },
                    label = { Text("Recibido por (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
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
            if (role.canReports) item {
                Button(
                    enabled = shown.isNotEmpty(),
                    onClick = { printInventory() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Imprimir inventario de $cName") }
            }
            if (role.canReports) item {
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
                    label = { Text("Buscar por código, descripción, serie o ubicación") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
            item { ChipRow("Estado", STATUS_OPTIONS, statusF) { statusF = it } }
            item { ChipRow("Actividad (ingreso o modificación)", PERIODS, periodF) { periodF = it } }
            item { ChipRow("Ordenar por", SORT_OPTIONS, sortF) { sortF = it } }
            if (warehouses.size > 1) {
                item {
                    ChipRow(
                        "Bodega", listOf("Todas") + warehouses,
                        if (whActive.isEmpty()) 0 else warehouses.indexOf(whActive) + 1
                    ) { i -> whF = if (i == 0) "" else warehouses[i - 1] }
                }
            }
            if (filtersOn) {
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
                        if (m.location.isNotBlank()) Text("Ubicación: ${m.location}")
                        Text("Bodega: ${m.warehouse}")
                        if (m.addedAt > 0L) Text("Ingreso: ${formatTime(m.addedAt)}", style = MaterialTheme.typography.bodySmall)
                        if (m.updatedAt > m.addedAt) {
                            Text("Última modificación: ${formatTime(m.updatedAt)}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (m.minQty > 0) Text("Stock mínimo: ${m.minQty}")
                        val photoBmp = remember(m.photo) { loadLogo(ctx, m.photo) }
                        photoBmp?.let {
                            Image(
                                bitmap = it.asImageBitmap(), contentDescription = m.name,
                                modifier = Modifier.padding(vertical = 4.dp).size(96.dp).clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )
                        }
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
                            if (role.canTransfer) TextButton(onClick = { toTransfer = m }) { Text("Trasladar") }
                            TextButton(onClick = { historyOf = m }) { Text("Historial") }
                        }
                        Row {
                            if (role.canEdit) TextButton(onClick = { toEdit = m }) { Text("Editar") }
                            if (role.canDelete) TextButton(onClick = { toDelete = m }) { Text("Eliminar") }
                            TextButton(onClick = {
                                shareLabels(listOf(m), "etiqueta_" + m.code.replace(Regex("[^A-Za-z0-9_-]"), "_"))
                            }) { Text("QR") }
                        }
                    }
                }
            }
        }
    }

    toDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Eliminar material") },
            text = { Text("¿Eliminar ${m.name} (${m.code}) del inventario de ${m.company}?") },
            confirmButton = {
                TextButton(onClick = {
                    persist(stock - m)
                    logEvent(m.copy(qty = 0), K_DEL, note = "Material eliminado (quedaban ${m.qty} unidades)")
                    deletePhotoFile(ctx, m.photo)
                    toDelete = null
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancelar") } }
        )
    }

    toWithdraw?.let { m ->
        WithdrawDialog(
            item = m,
            onConfirm = { updated, who, to ->
                persist(stock.map { if (it == m) updated else it })
                val left = parseSerials(updated.serials).map { it.uppercase() }.toSet()
                val removed = parseSerials(m.serials).filter { it.uppercase() !in left }
                logMove(
                    updated, 0, m.qty - updated.qty, removed.joinToString(", "),
                    kind = K_OUT, person = who, deliveredTo = to
                )
                checkBreak(m, updated)
                toWithdraw = null
            },
            onDismiss = { toWithdraw = null }
        )
    }

    toTransfer?.let { m ->
        TransferDialog(
            item = m,
            warehouses = allWarehouses,
            onConfirm = { dest, who ->
                val updated = m.copy(warehouse = dest)
                persist(stock.map { if (it == m) updated else it })
                logEvent(updated, K_MOVE, note = "Trasladado de ${m.warehouse} a $dest", person = who)
                toTransfer = null
            },
            onDismiss = { toTransfer = null }
        )
    }

    historyOf?.let { m ->
        HistoryDialog(
            item = m,
            history = movements.filter { it.company == m.company && it.code.equals(m.code, ignoreCase = true) },
            onDismiss = { historyOf = null }
        )
    }

    toEdit?.let { m ->
        EditItemDialog(
            item = m,
            stock = stock,
            onSave = { updated ->
                persist(stock.map { if (it == m) updated else it })
                // Si cambia el código, el historial anterior pasa al código nuevo para no cortarse.
                if (updated.code != m.code) {
                    persistMovements(
                        movements.map {
                            if (it.company == m.company && it.code.equals(m.code, ignoreCase = true)) it.copy(code = updated.code)
                            else it
                        }
                    )
                }
                val diff = updated.qty - m.qty
                val changes = describeChanges(m, updated)
                when {
                    diff != 0 -> logEvent(
                        updated, K_ADJ, maxOf(diff, 0), maxOf(-diff, 0),
                        note = "Ajuste manual" + if (changes.isNotBlank()) " · $changes" else ""
                    )
                    changes.isNotBlank() -> logEvent(updated, K_EDIT, note = changes)
                }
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
                val updated = m.copy(minQty = v)
                persist(stock.map { if (it == m) updated else it })
                checkBreak(m, updated)
                minTarget = null
            },
            onDismiss = { minTarget = null }
        )
    }

    pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("Restaurar respaldo") },
            text = { Text("Se reemplazarán todos los datos actuales (inventario, compañías, movimientos y lecturas) por los del archivo. ¿Continuar?") },
            confirmButton = { TextButton(onClick = { pendingRestore = null; doRestore(uri) }) { Text("Restaurar") } },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("Cancelar") } }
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

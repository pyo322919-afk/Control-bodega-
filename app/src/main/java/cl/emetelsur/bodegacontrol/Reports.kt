package cl.emetelsur.bodegacontrol

import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Período de un informe. */
internal enum class ReportPeriod(val label: String) {
    TODAY("Diario (hoy)"),
    MONTH("Mensual (este mes)"),
    LAST_MONTH("Mes anterior")
}

private fun startOfDay(c: Calendar): Calendar = c.apply {
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}

/** Desde y hasta (en milisegundos) del período. */
internal fun periodRange(p: ReportPeriod): Pair<Long, Long> {
    val now = System.currentTimeMillis()
    return when (p) {
        ReportPeriod.TODAY -> startOfDay(Calendar.getInstance()).timeInMillis to now
        ReportPeriod.MONTH ->
            startOfDay(Calendar.getInstance()).apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis to now
        ReportPeriod.LAST_MONTH -> {
            val start = startOfDay(Calendar.getInstance()).apply {
                set(Calendar.DAY_OF_MONTH, 1)
                add(Calendar.MONTH, -1)
            }
            val end = startOfDay(Calendar.getInstance()).apply { set(Calendar.DAY_OF_MONTH, 1) }
            start.timeInMillis to end.timeInMillis - 1
        }
    }
}

/** Datos de un informe: [items] y [moves] ya vienen filtrados por compañía (y los movimientos, por período). */
internal data class ReportData(
    val title: String,
    val scope: String,
    val from: Long,
    val to: Long,
    val companies: List<String>,
    val items: List<MaterialItem>,
    val moves: List<Movement>
)

private data class CompanyStats(
    val name: String,
    val materials: Int,
    val units: Int,
    val breaks: Int,
    val entered: Int,
    val withdrawn: Int,
    val transfers: Int
)

private fun statsOf(d: ReportData): List<CompanyStats> = d.companies.map { c ->
    val its = d.items.filter { it.company == c }
    val mv = d.moves.filter { it.company == c }
    CompanyStats(
        c, its.size, its.sumOf { it.qty }, its.count { it.needsAlert },
        mv.sumOf { it.entered }, mv.sumOf { it.withdrawn }, mv.count { it.kindLabel == "Traslado" }
    )
}

/** Líneas del informe en PDF. */
internal fun reportPdfLines(d: ReportData): List<String> {
    val lines = mutableListOf(
        "Alcance: ${d.scope}",
        "Período: ${formatTime(d.from)} a ${formatTime(d.to)}",
        "Generado: ${formatTime(System.currentTimeMillis())}",
        "",
        "RESUMEN POR COMPAÑÍA"
    )
    val stats = statsOf(d)
    stats.forEach {
        lines += "${it.name}: ${it.materials} materiales · ${it.units} unidades · " +
                "ingresos ${it.entered} · salidas ${it.withdrawn} · traslados ${it.transfers} · quiebres ${it.breaks}"
    }
    if (stats.size > 1) {
        lines += "TOTAL: ${stats.sumOf { it.materials }} materiales · ${stats.sumOf { it.units }} unidades · " +
                "ingresos ${stats.sumOf { it.entered }} · salidas ${stats.sumOf { it.withdrawn }} · " +
                "traslados ${stats.sumOf { it.transfers }} · quiebres ${stats.sumOf { it.breaks }}"
    }
    val broken = d.items.filter { it.needsAlert }.sortedWith(compareBy({ it.company }, { it.qty }))
    lines += ""
    lines += "QUIEBRES DE STOCK (${broken.size})"
    if (broken.isEmpty()) lines += "Sin quiebres."
    broken.forEach {
        lines += "${it.company} · ${it.name} (${it.code}) · ${it.warehouse} · stock ${it.qty}" +
                if (it.minQty > 0) " (mínimo ${it.minQty})" else ""
    }
    val moves = d.moves.sortedBy { it.time }
    lines += ""
    lines += "MOVIMIENTOS DEL PERÍODO (${moves.size})"
    if (moves.isEmpty()) lines += "Sin movimientos en el período."
    moves.forEach {
        val qty = when (it.kindLabel) {
            "Ingreso" -> "+${it.entered}"
            "Traslado" -> "→"
            else -> "-${it.withdrawn}"
        }
        var l = "${formatTime(it.time)} · ${it.kindLabel} $qty · ${it.company} · ${it.name} (${it.code})"
        if (it.warehouse.isNotBlank()) l += " · ${it.warehouse}"
        if (it.person.isNotBlank()) l += " · ${it.person}"
        if (it.receipt.isNotBlank()) l += " · ${it.receipt}"
        lines += l
        if (it.serials.isNotBlank()) lines += "      Series: ${it.serials}"
    }
    return lines
}

/** Hojas del informe en Excel: Resumen, Inventario y Movimientos. La primera fila de cada una es el encabezado. */
internal fun reportSheets(d: ReportData): List<Pair<String, List<List<Any>>>> {
    val stats = statsOf(d)
    val summary = mutableListOf<List<Any>>(
        listOf("Compañía", "Materiales", "Unidades", "Ingresos", "Rebajas", "Traslados", "Quiebres")
    )
    stats.forEach {
        summary += listOf<Any>(it.name, it.materials, it.units, it.entered, it.withdrawn, it.transfers, it.breaks)
    }
    if (stats.size > 1) {
        summary += listOf<Any>(
            "TOTAL", stats.sumOf { it.materials }, stats.sumOf { it.units }, stats.sumOf { it.entered },
            stats.sumOf { it.withdrawn }, stats.sumOf { it.transfers }, stats.sumOf { it.breaks }
        )
    }
    summary += listOf<Any>("")
    summary += listOf<Any>("Alcance", d.scope)
    summary += listOf<Any>("Desde", formatTime(d.from))
    summary += listOf<Any>("Hasta", formatTime(d.to))

    val inventory = mutableListOf<List<Any>>(
        listOf(
            "Compañía", "Bodega", "Ubicación", "Código", "Material", "Cantidad", "Mínimo",
            "Números de serie", "Última modificación"
        )
    )
    d.items.sortedWith(compareBy({ it.company }, { it.warehouse }, { it.name })).forEach {
        inventory += listOf<Any>(
            it.company, it.warehouse, it.location, it.code, it.name, it.qty, it.minQty, it.serials,
            if (it.updated > 0) formatTime(it.updated) else ""
        )
    }

    val moves = mutableListOf<List<Any>>(
        listOf(
            "Fecha y hora", "Compañía", "Tipo", "Código", "Material", "Series", "Ingresada", "Rebajada",
            "Stock total", "Bodega", "Responsable o destinatario", "Motivo", "Quien entrega", "Comprobante",
            "Detalle"
        )
    )
    d.moves.sortedBy { it.time }.forEach {
        moves += listOf<Any>(
            formatTime(it.time), it.company, it.kindLabel, it.code, it.name, it.serials, it.entered,
            it.withdrawn, it.stockAfter, it.warehouse, it.person, it.reason, it.responsible, it.receipt, it.note
        )
    }
    return listOf("Resumen" to summary, "Inventario" to inventory, "Movimientos" to moves)
}

// ---------------------------------------------------------------- archivo .xlsx (sin librerías)

internal const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

private fun xml(s: String): String = buildString {
    for (ch in s) {
        when {
            ch == '&' -> append("&amp;")
            ch == '<' -> append("&lt;")
            ch == '>' -> append("&gt;")
            ch == '"' -> append("&quot;")
            ch.code < 32 && ch != '\n' && ch != '\t' -> Unit // caracteres no válidos en XML
            else -> append(ch)
        }
    }
}

private fun colName(index: Int): String {
    var n = index
    val sb = StringBuilder()
    do {
        sb.insert(0, 'A' + n % 26)
        n = n / 26 - 1
    } while (n >= 0)
    return sb.toString()
}

private fun sheetName(raw: String, used: Set<String>): String {
    var base = raw.filter { it !in "[]:*?/\\" }.ifBlank { "Hoja" }.take(31)
    var n = 2
    while (base in used) {
        val suffix = " $n"
        base = base.take(31 - suffix.length) + suffix
        n++
    }
    return base
}

private fun sheetXml(rows: List<List<Any>>): String = buildString {
    append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
    append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
    val width = rows.maxOfOrNull { it.size } ?: 1
    append("""<cols><col min="1" max="$width" width="24" customWidth="1"/></cols>""")
    append("<sheetData>")
    rows.forEachIndexed { r, row ->
        append("""<row r="${r + 1}">""")
        row.forEachIndexed { c, value ->
            val ref = colName(c) + (r + 1)
            val style = if (r == 0) """ s="1"""" else ""
            when (value) {
                is Int, is Long, is Double -> append("""<c r="$ref"$style><v>$value</v></c>""")
                else -> append("""<c r="$ref"$style t="inlineStr"><is><t xml:space="preserve">${xml(value.toString())}</t></is></c>""")
            }
        }
        append("</row>")
    }
    append("</sheetData></worksheet>")
}

/** Construye un libro de Excel (.xlsx) con una hoja por cada par (nombre, filas). La primera fila va en negrita. */
internal fun buildXlsx(sheets: List<Pair<String, List<List<Any>>>>): ByteArray {
    val names = mutableListOf<String>()
    sheets.forEach { names += sheetName(it.first, names.toSet()) }
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        fun put(path: String, content: String) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        val head = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>"""
        put(
            "[Content_Types].xml",
            head + """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
                    """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
                    """<Default Extension="xml" ContentType="application/xml"/>""" +
                    """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
                    """<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
                    sheets.indices.joinToString("") {
                        """<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
                    } + "</Types>"
        )
        put(
            "_rels/.rels",
            head + """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                    """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
                    "</Relationships>"
        )
        put(
            "xl/workbook.xml",
            head + """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""" +
                    names.mapIndexed { i, n -> """<sheet name="${xml(n)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" }
                        .joinToString("") + "</sheets></workbook>"
        )
        put(
            "xl/_rels/workbook.xml.rels",
            head + """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                    sheets.indices.joinToString("") {
                        """<Relationship Id="rId${it + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${it + 1}.xml"/>"""
                    } +
                    """<Relationship Id="rId${sheets.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""" +
                    "</Relationships>"
        )
        put(
            "xl/styles.xml",
            head + """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
                    """<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>""" +
                    """<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>""" +
                    """<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>""" +
                    """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""" +
                    """<cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>""" +
                    """<xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs></styleSheet>"""
        )
        sheets.forEachIndexed { i, sheet -> put("xl/worksheets/sheet${i + 1}.xml", sheetXml(sheet.second)) }
    }
    return out.toByteArray()
}

package cl.emetelsur.bodegacontrol

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File

/**
 * Contenido del QR: "codigo;descripcion". Es el mismo formato que lee la app al escanear,
 * así que una etiqueta pegada en la bodega rellena código y nombre al leerla.
 */
internal fun labelPayload(m: MaterialItem): String {
    fun clean(s: String) = s.replace(Regex("[;|\\r\\n]+"), " ").trim()
    return "${clean(m.code)};${clean(m.name)}"
}

private fun ellipsize(text: String, paint: Paint, maxW: Float): String {
    if (paint.measureText(text) <= maxW) return text
    var t = text
    while (t.isNotEmpty() && paint.measureText("$t…") > maxW) t = t.dropLast(1)
    return "$t…"
}

/** Parte el texto en líneas del ancho dado; si sobra texto, la última línea termina en "…". */
private fun wrapLines(text: String, paint: Paint, maxW: Float, maxLines: Int): List<String> {
    val lines = mutableListOf<String>()
    var cur = ""
    for (w in text.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
        val trial = if (cur.isEmpty()) w else "$cur $w"
        if (paint.measureText(trial) <= maxW) {
            cur = trial
        } else {
            if (cur.isNotEmpty()) lines += cur
            cur = w
        }
    }
    if (cur.isNotEmpty()) lines += cur
    if (lines.size <= maxLines) return lines.map { ellipsize(it, paint, maxW) }
    val kept = lines.take(maxLines).toMutableList()
    kept[maxLines - 1] = ellipsize(kept[maxLines - 1] + "…", paint, maxW)
    return kept.mapIndexed { i, l -> if (i < maxLines - 1) ellipsize(l, paint, maxW) else l }
}

/** Dibuja el QR como cuadrados vectoriales (nítido al imprimir a cualquier tamaño). */
private fun drawQr(canvas: Canvas, text: String, left: Float, top: Float, size: Float) {
    val hints = mapOf(
        EncodeHintType.MARGIN to 0,
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.CHARACTER_SET to "UTF-8"
    )
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 1, 1, hints)
    val n = matrix.width
    val cell = size / n
    val paint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
    for (y in 0 until n) for (x in 0 until n) {
        if (matrix.get(x, y)) {
            canvas.drawRect(
                left + x * cell, top + y * cell,
                left + (x + 1) * cell + 0.25f, top + (y + 1) * cell + 0.25f, paint
            )
        }
    }
}

private fun drawLabel(canvas: Canvas, m: MaterialItem, x: Float, y: Float, w: Float, h: Float) {
    val pad = 8f
    val border = Paint().apply {
        color = Color.LTGRAY; style = Paint.Style.STROKE; strokeWidth = 0.6f
    }
    canvas.drawRect(x + 3, y + 3, x + w - 3, y + h - 3, border)

    val qr = h - 2 * pad
    drawQr(canvas, labelPayload(m), x + pad, y + pad, qr)

    val tx = x + pad + qr + 8f
    val maxW = w - (tx - x) - pad
    val small = Paint().apply { textSize = 7.5f; color = Color.GRAY }
    val bold = Paint().apply { textSize = 11f; typeface = Typeface.DEFAULT_BOLD; color = Color.BLACK }
    val normal = Paint().apply { textSize = 9f; color = Color.BLACK }

    var ty = y + pad + 8f
    canvas.drawText(ellipsize(m.company.uppercase(), small, maxW), tx, ty, small)
    ty += 15f
    for (line in wrapLines(m.name, bold, maxW, 3)) {
        canvas.drawText(line, tx, ty, bold)
        ty += 13f
    }
    ty += 3f
    canvas.drawText(ellipsize("Cód: ${m.code}", normal, maxW), tx, ty, normal)
    if (m.location.isNotBlank()) {
        ty += 12f
        canvas.drawText(ellipsize("Ubic: ${m.location}", normal, maxW), tx, ty, normal)
    }
}

/** Hoja A4 con 14 etiquetas por página (2 columnas x 7 filas). Una sola etiqueta también sirve. */
internal fun writeLabelsPdf(file: File, items: List<MaterialItem>) {
    require(items.isNotEmpty()) { "No hay materiales para etiquetar." }
    val pageW = 595
    val pageH = 842
    val margin = 28
    val cols = 2
    val rows = 7
    val cellW = (pageW - 2 * margin) / cols.toFloat()
    val cellH = (pageH - 2 * margin) / rows.toFloat()

    val doc = PdfDocument()
    items.chunked(cols * rows).forEachIndexed { p, chunk ->
        val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, p + 1).create())
        chunk.forEachIndexed { i, m ->
            drawLabel(
                page.canvas, m,
                margin + (i % cols) * cellW, margin + (i / cols) * cellH, cellW, cellH
            )
        }
        doc.finishPage(page)
    }
    file.outputStream().use { doc.writeTo(it) }
    doc.close()
}

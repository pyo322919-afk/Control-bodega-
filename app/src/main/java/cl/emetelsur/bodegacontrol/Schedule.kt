package cl.emetelsur.bodegacontrol

import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Horario del informe automático. Los días usan Calendar.DAY_OF_WEEK (domingo = 1 … sábado = 7). */
internal data class ReportConfig(
    val enabled: Boolean,
    val hour: Int,
    val minute: Int,
    val days: Set<Int>
)

internal object ReportSchedule {
    private const val WORK = "informe_programado"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("schedule", Context.MODE_PRIVATE)

    fun load(ctx: Context): ReportConfig {
        val p = prefs(ctx)
        val days = p.getString("days", null)
            ?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it in 1..7 }?.toSet()
            ?: setOf(2, 3, 4, 5, 6) // lunes a viernes
        return ReportConfig(
            p.getBoolean("enabled", false),
            p.getInt("hour", 18).coerceIn(0, 23),
            p.getInt("minute", 0).coerceIn(0, 59),
            days
        )
    }

    fun save(ctx: Context, c: ReportConfig) {
        prefs(ctx).edit()
            .putBoolean("enabled", c.enabled)
            .putInt("hour", c.hour)
            .putInt("minute", c.minute)
            .putString("days", c.days.sorted().joinToString(","))
            .apply()
    }

    /** Próxima fecha y hora (ms) estrictamente posterior a [from] en un día elegido; null si no hay días. */
    fun nextRun(c: ReportConfig, from: Long = System.currentTimeMillis()): Long? {
        if (c.days.isEmpty()) return null
        for (d in 0..7) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = from
                add(Calendar.DAY_OF_YEAR, d)
                set(Calendar.HOUR_OF_DAY, c.hour)
                set(Calendar.MINUTE, c.minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (cal.get(Calendar.DAY_OF_WEEK) in c.days && cal.timeInMillis > from) return cal.timeInMillis
        }
        return null
    }

    /** Deja programada (o cancela) la próxima ejecución según la configuración guardada. */
    fun schedule(ctx: Context, fromWorker: Boolean = false) {
        val wm = WorkManager.getInstance(ctx)
        val c = load(ctx)
        val next = if (c.enabled) nextRun(c) else null
        if (next == null) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val request = OneTimeWorkRequest.Builder(ReportWorker::class.java)
            .setInitialDelay(maxOf(next - System.currentTimeMillis(), 0L), TimeUnit.MILLISECONDS)
            .build()
        // Desde el propio trabajo se encadena el siguiente sin cancelarse a sí mismo.
        val policy = if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        wm.enqueueUniqueWork(WORK, policy, request)
    }
}

/** Se ejecuta a la hora programada: arma el informe, avisa y deja programado el siguiente. */
class ReportWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        runCatching {
            val r = ReportMaker.generate(applicationContext)
            Notifier.notifyReport(
                applicationContext, r.summary,
                PendingIntent.getActivity(
                    applicationContext, 1, ReportMaker.sendIntent(applicationContext, r.files),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        }
        ReportSchedule.schedule(applicationContext, fromWorker = true)
        return Result.success()
    }
}

internal class GeneratedReport(val files: List<File>, val summary: String)

internal object ReportMaker {
    /** PDF con el inventario de todas las compañías y CSV con los movimientos de las últimas 24 horas. */
    fun generate(ctx: Context): GeneratedReport {
        val prefs = ctx.getSharedPreferences("stock", Context.MODE_PRIVATE)
        val items = loadItems(prefs)
        val companies = loadCompanies(prefs, items)
        val since = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        val moves = loadMovements(prefs).filter { it.time >= since }.sortedBy { it.time }

        // filesDir (no caché): el aviso puede tocarse horas después de generado el informe.
        val dir = File(ctx.filesDir, "informes").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val tag = stamp("yyyyMMdd_HHmm")

        val lines = mutableListOf(
            "Informe programado",
            "Fecha: ${stamp("dd-MM-yyyy HH:mm")}",
            "Total general: ${items.sumOf { it.qty }} unidades en ${items.size} materiales",
            "Materiales en quiebre de stock: ${items.count { it.needsAlert }}",
            "Movimientos de las últimas 24 horas: ${moves.size}",
            ""
        )
        companies.forEach { c ->
            val list = items.filter { it.company == c.name }
            if (list.isNotEmpty()) {
                lines += "==================== ${c.name.uppercase()} ===================="
                lines += reportLines(c.name, list)
                lines += ""
            }
        }
        val pdf = File(dir, "inventario_$tag.pdf")
        writePdf(pdf, "INVENTARIO GENERAL", lines, null)

        val csv = File(dir, "movimientos_24h_$tag.csv")
        csv.writeText("\uFEFF" + buildMovementsCsv(moves), Charsets.UTF_8)

        val summary = "${items.size} materiales, ${items.count { it.needsAlert }} en quiebre, " +
                "${moves.size} movimientos en 24 h. Toca para enviarlo."
        return GeneratedReport(listOf(pdf, csv), summary)
    }

    fun sendIntent(ctx: Context, files: List<File>): Intent {
        val uris = ArrayList(files.map { FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", it) })
        val clip = ClipData.newRawUri(files[0].name, uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "Informe Bodega ${stamp("dd-MM-yyyy HH:mm")}")
            // Contactos marcados "Recibe informe": las apps de correo los ponen como destinatarios.
            reportRecipients(ctx).takeIf { it.isNotEmpty() }
                ?.let { putExtra(Intent.EXTRA_EMAIL, it.toTypedArray()) }
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Enviar informe").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

private val DAY_CHIPS = listOf(
    2 to "Lun", 3 to "Mar", 4 to "Mié", 5 to "Jue", 6 to "Vie", 7 to "Sáb", 1 to "Dom"
)

@Composable
internal fun ScheduleDialog(onSaved: (String) -> Unit = {}, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val saved = remember { ReportSchedule.load(ctx) }
    var enabled by remember { mutableStateOf(saved.enabled) }
    var hour by remember { mutableStateOf(saved.hour.toString()) }
    var minute by remember { mutableStateOf(saved.minute.toString().padStart(2, '0')) }
    var days by remember { mutableStateOf(saved.days) }
    var error by remember { mutableStateOf<String?>(null) }

    val h = hour.toIntOrNull()
    val m = minute.toIntOrNull()
    val valid = h != null && h in 0..23 && m != null && m in 0..59
    val next = if (enabled && valid) ReportSchedule.nextRun(ReportConfig(true, h!!, m!!, days)) else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Envío programado del informe") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "A la hora elegida la app arma un PDF con el inventario de todas las compañías y un CSV " +
                            "con los ingresos y rebajas de las últimas 24 horas, y te avisa. " +
                            "Tocas el aviso y eliges por dónde enviarlo (WhatsApp, correo, etc.).",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Enviar automáticamente", modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hour, onValueChange = { hour = it.filter(Char::isDigit).take(2) },
                        label = { Text("Hora (0-23)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = minute, onValueChange = { minute = it.filter(Char::isDigit).take(2) },
                        label = { Text("Minutos") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Text("Días", style = MaterialTheme.typography.bodySmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DAY_CHIPS) { (d, label) ->
                        FilterChip(
                            selected = d in days,
                            onClick = { days = if (d in days) days - d else days + d },
                            label = { Text(label) }
                        )
                    }
                }
                val recipients = remember { reportRecipients(ctx).size }
                Text(
                    if (recipients > 0) "Destinatarios por correo: $recipients (contactos marcados \"Recibe informe\")."
                    else "Sin destinatarios: marca contactos con \"Recibe informe\" en la pestaña Contactos para que el correo salga con ellos.",
                    style = MaterialTheme.typography.bodySmall
                )
                if (enabled) {
                    Text(
                        if (next != null) "Próximo informe: ${formatTime(next)}"
                        else "Elige una hora válida y al menos un día.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (!Notifier.canNotify(ctx)) {
                        Text(
                            "Las notificaciones están desactivadas para la app: sin ellas no recibirás el aviso. " +
                                    "Actívalas en los ajustes del teléfono.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        "La hora puede variar unos minutos según el ahorro de batería del teléfono.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OutlinedButton(
                    onClick = {
                        error = null
                        runCatching {
                            val r = ReportMaker.generate(ctx)
                            ctx.startActivity(ReportMaker.sendIntent(ctx, r.files))
                        }.onFailure { error = "No se pudo generar el informe." }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Generar y enviar ahora (prueba)") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    !valid -> error = "Revisa la hora (0-23) y los minutos (0-59)."
                    enabled && days.isEmpty() -> error = "Elige al menos un día."
                    else -> {
                        ReportSchedule.save(ctx, ReportConfig(enabled, h!!, m!!, days))
                        ReportSchedule.schedule(ctx)
                        onSaved(
                            if (enabled) "Programó el informe a las ${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}"
                            else "Desactivó el informe programado"
                        )
                        onDismiss()
                    }
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

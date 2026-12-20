package cl.emetelsur.bodegacontrol

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.util.Patterns
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** Un contacto de la bodega de una compañía (proveedor, jefatura, transporte, etc.). */
data class Contact(
    val id: Long,
    val company: String,
    val name: String,
    val role: String = "",
    val phone: String = "",
    val email: String = "",
    val address: String = "",
    val notes: String = "",
    /** Si está marcado, su correo se agrega como destinatario al enviar el informe. */
    val receivesReport: Boolean = false
)

// ---------------------------------------------------------------- persistencia

internal fun loadContacts(prefs: SharedPreferences): List<Contact> {
    val array = runCatching { JSONArray(prefs.getString("contacts", "[]")) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        runCatching {
            val o = array.getJSONObject(i)
            Contact(
                o.getLong("id"), o.getString("company"), o.getString("name"),
                o.optString("role", ""), o.optString("phone", ""), o.optString("email", ""),
                o.optString("address", ""), o.optString("notes", ""), o.optBoolean("report", false)
            )
        }.getOrNull()
    }
}

internal fun saveContacts(prefs: SharedPreferences, list: List<Contact>) {
    val array = JSONArray()
    list.forEach { c ->
        array.put(
            JSONObject()
                .put("id", c.id).put("company", c.company).put("name", c.name)
                .put("role", c.role).put("phone", c.phone).put("email", c.email)
                .put("address", c.address).put("notes", c.notes).put("report", c.receivesReport)
        )
    }
    prefs.edit().putString("contacts", array.toString()).apply()
}

internal fun buildContactsCsv(list: List<Contact>): String = buildString {
    append("Compañía;Nombre;Cargo;Teléfono;Correo;Dirección;Notas;Recibe informe\n")
    list.forEach {
        append(
            listOf(
                it.company, it.name, it.role, it.phone, it.email, it.address, it.notes,
                if (it.receivesReport) "Sí" else "No"
            ).joinToString(";") { f -> csvEscape(f) }
        )
        append("\n")
    }
}

/** Correos de los contactos marcados para recibir el informe (sin repetidos). */
internal fun reportRecipients(ctx: Context): List<String> {
    val prefs = ctx.getSharedPreferences("stock", Context.MODE_PRIVATE)
    return loadContacts(prefs)
        .filter { it.receivesReport && it.email.isNotBlank() }
        .map { it.email.trim() }
        .distinctBy { it.lowercase() }
}

// ---------------------------------------------------------------- acciones

private fun launch(ctx: Context, intent: Intent, failMsg: String) {
    val ok = runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    if (!ok) Toast.makeText(ctx, failMsg, Toast.LENGTH_SHORT).show()
}

private fun dial(ctx: Context, phone: String) {
    val clean = phone.filter { it.isDigit() || it == '+' }
    launch(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")), "No se pudo abrir el teléfono.")
}

private fun mail(ctx: Context, email: String) =
    launch(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${email.trim()}")), "No hay una app de correo.")

private fun openMap(ctx: Context, address: String) =
    launch(
        ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(address.trim())}")),
        "No hay una app de mapas."
    )

// ---------------------------------------------------------------- pestaña

@Composable
internal fun ContactsTab(
    company: String,
    contacts: List<Contact>,
    onSave: (Contact) -> Unit,
    onDelete: (Contact) -> Unit,
    onExport: () -> Unit,
    canEdit: Boolean = true,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Contact?>(null) }
    var deleting by remember { mutableStateOf<Contact?>(null) }
    val q = query.trim()
    val shown = contacts.sortedBy { it.name.lowercase() }.filter {
        q.isEmpty() || listOf(it.name, it.role, it.phone, it.email, it.address, it.notes)
            .any { f -> f.contains(q, ignoreCase = true) }
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Contactos de $company", style = MaterialTheme.typography.titleMedium)
            Text(
                "Guarda teléfonos, correos y direcciones. Los marcados con \"Recibe informe\" se agregan " +
                        "como destinatarios al enviar el informe por correo.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (canEdit) Button(
                    onClick = { editing = Contact(System.currentTimeMillis(), company, "") },
                    modifier = Modifier.weight(1f)
                ) { Text("Agregar contacto") }
                OutlinedButton(
                    enabled = contacts.isNotEmpty(), onClick = onExport, modifier = Modifier.weight(1f)
                ) { Text("Exportar CSV") }
            }
        }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                label = { Text("Buscar contacto") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        if (contacts.isEmpty()) {
            item { Text("Aún no hay contactos en $company.") }
        } else if (shown.isEmpty()) {
            item { Text("Sin resultados.") }
        }
        items(shown, key = { it.id }) { c ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp, end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(c.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (c.role.isNotBlank()) Text(c.role, style = MaterialTheme.typography.bodySmall)
                    if (c.phone.isNotBlank()) Text("Teléfono: ${c.phone}")
                    if (c.email.isNotBlank()) Text("Correo: ${c.email}")
                    if (c.address.isNotBlank()) Text("Dirección: ${c.address}")
                    if (c.notes.isNotBlank()) Text(c.notes, style = MaterialTheme.typography.bodySmall)
                    if (c.receivesReport && c.email.isNotBlank()) {
                        Text(
                            "Recibe el informe",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row {
                        if (c.phone.isNotBlank()) TextButton(onClick = { dial(ctx, c.phone) }) { Text("Llamar") }
                        if (c.email.isNotBlank()) TextButton(onClick = { mail(ctx, c.email) }) { Text("Correo") }
                        if (c.address.isNotBlank()) TextButton(onClick = { openMap(ctx, c.address) }) { Text("Mapa") }
                    }
                    if (canEdit) Row {
                        TextButton(onClick = { editing = c }) { Text("Editar") }
                        TextButton(onClick = { deleting = c }) { Text("Eliminar") }
                    }
                }
            }
        }
    }

    editing?.let { c ->
        ContactDialog(
            initial = c,
            isNew = contacts.none { it.id == c.id },
            onSave = { onSave(it); editing = null },
            onDismiss = { editing = null }
        )
    }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Eliminar contacto") },
            text = { Text("¿Eliminar a ${c.name}?") },
            confirmButton = { TextButton(onClick = { onDelete(c); deleting = null }) { Text("Eliminar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun ContactDialog(
    initial: Contact,
    isNew: Boolean,
    onSave: (Contact) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var role by remember { mutableStateOf(initial.role) }
    var phone by remember { mutableStateOf(initial.phone) }
    var email by remember { mutableStateOf(initial.email) }
    var address by remember { mutableStateOf(initial.address) }
    var notes by remember { mutableStateOf(initial.notes) }
    var report by remember { mutableStateOf(initial.receivesReport) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Nuevo contacto · ${initial.company}" else "Editar contacto") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, label = { Text("Nombre") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = role, onValueChange = { role = it }, label = { Text("Cargo o empresa (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone, onValueChange = { phone = it }, label = { Text("Teléfono") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email, onValueChange = { email = it }, label = { Text("Correo e-mail") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = address, onValueChange = { address = it }, label = { Text("Dirección") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes, onValueChange = { notes = it }, label = { Text("Notas (opcional)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = report, onCheckedChange = { report = it })
                    Text("Recibe informe (usa su correo)")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val mailOk = email.isBlank() || Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
                when {
                    name.isBlank() -> error = "Ingresa el nombre."
                    !mailOk -> error = "El correo no parece válido."
                    report && email.isBlank() -> error = "Para recibir el informe necesita un correo."
                    else -> onSave(
                        initial.copy(
                            name = name.trim(), role = role.trim(), phone = phone.trim(),
                            email = email.trim(), address = address.trim(), notes = notes.trim(),
                            receivesReport = report
                        )
                    )
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

package cl.emetelsur.bodegacontrol

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

// ================================================================ Bitácora de actividad

data class ActivityEntry(val time: Long, val user: String, val text: String)

/** Registro de acciones (inicios de sesión, respaldos, usuarios…). Los movimientos de stock ya se guardan aparte. */
internal object ActivityLog {
    private const val MAX = 1500

    fun load(prefs: SharedPreferences): List<ActivityEntry> {
        val arr = runCatching { JSONArray(prefs.getString("activity", "[]")) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                ActivityEntry(o.getLong("t"), o.getString("u"), o.getString("a"))
            }.getOrNull()
        }
    }

    fun add(prefs: SharedPreferences, user: String, text: String) {
        val list = (load(prefs) + ActivityEntry(System.currentTimeMillis(), user, text)).takeLast(MAX)
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it.time).put("u", it.user).put("a", it.text)) }
        prefs.edit().putString("activity", arr.toString()).apply()
    }
}

internal fun buildActivityCsv(rows: List<ActivityEntry>): String = buildString {
    append("Fecha;Usuario;Actividad\n")
    rows.forEach {
        append(listOf(formatTime(it.time), it.user, it.text).joinToString(";") { f -> csvEscape(f) })
        append("\n")
    }
}

/** Texto de un movimiento para la bitácora. */
internal fun movementActivity(m: Movement): String {
    val k = kindLabel(kindOf(m))
    val qty = when {
        m.entered > 0 -> " +${m.entered}"
        m.withdrawn > 0 -> " -${m.withdrawn}"
        else -> ""
    }
    return "$k: ${m.name} (${m.code}) · ${m.company}$qty"
}

@Composable
internal fun ActivityTab(
    rows: List<ActivityEntry>,
    onExport: (List<ActivityEntry>) -> Unit,
    modifier: Modifier = Modifier
) {
    var userF by rememberSaveable { mutableStateOf("") }
    var period by rememberSaveable { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val users = rows.map { it.user }.filter { it.isNotBlank() }.distinct().sorted()
    val activeUser = userF.takeIf { it in users } ?: ""
    val since = periodStart(period)
    val q = query.trim()
    val shown = rows.sortedByDescending { it.time }.filter {
        (activeUser.isEmpty() || it.user == activeUser) &&
                (since == 0L || it.time >= since) &&
                (q.isEmpty() || it.text.contains(q, ignoreCase = true) || it.user.contains(q, ignoreCase = true))
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Text("Registro de actividades", style = MaterialTheme.typography.titleMedium)
            Text(
                "Quién hizo qué y cuándo: inicios de sesión, movimientos de stock, respaldos, usuarios y más.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        item {
            OutlinedButton(
                enabled = shown.isNotEmpty(), onClick = { onExport(shown) }, modifier = Modifier.fillMaxWidth()
            ) { Text("Exportar lo mostrado (CSV)") }
        }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                label = { Text("Buscar") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        item { ChipRow("Período", PERIODS, period) { period = it } }
        if (users.size > 1) {
            item {
                ChipRow(
                    "Usuario", listOf("Todos") + users,
                    if (activeUser.isEmpty()) 0 else users.indexOf(activeUser) + 1
                ) { i -> userF = if (i == 0) "" else users[i - 1] }
            }
        }
        item { Text("${shown.size} registro(s)", style = MaterialTheme.typography.bodySmall) }
        items(shown.take(300)) { e ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "${formatTime(e.time)} · ${e.user.ifBlank { "—" }}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary
                    )
                    Text(e.text)
                }
            }
        }
        if (shown.size > 300) {
            item { Text("Se muestran los 300 más recientes; el CSV incluye todos.", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

// ================================================================ Gestión de usuarios

@Composable
internal fun UsersTab(
    auth: SharedPreferences,
    currentUser: String,
    onLog: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var users by remember { mutableStateOf(AdminAuth.users(auth)) }
    var adding by remember { mutableStateOf(false) }
    var roleOf by remember { mutableStateOf<UserRec?>(null) }
    var passOf by remember { mutableStateOf<UserRec?>(null) }
    var deleting by remember { mutableStateOf<UserRec?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun refresh() { users = AdminAuth.users(auth) }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Usuarios y permisos", style = MaterialTheme.typography.titleMedium)
            Role.values().forEach {
                Text("• ${it.label}: ${it.desc}", style = MaterialTheme.typography.bodySmall)
            }
        }
        item { Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("Agregar usuario") } }
        message?.let { m -> item { Text(m, color = MaterialTheme.colorScheme.error) } }
        items(users, key = { it.name.lowercase() }) { u ->
            val me = u.name.equals(currentUser, ignoreCase = true)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = if (!u.active) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                else CardDefaults.cardColors()
            ) {
                Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp, end = 4.dp)) {
                    Text(
                        u.name + if (me) "  (tú)" else "",
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
                    )
                    Text("${u.role.label} · ${if (u.active) "Activo" else "Desactivado"}")
                    Row {
                        TextButton(onClick = { roleOf = u }) { Text("Rol") }
                        TextButton(onClick = { passOf = u }) { Text("Clave") }
                        if (!me) {
                            TextButton(onClick = {
                                message = AdminAuth.setActive(auth, u.name, !u.active)
                                if (message == null) onLog((if (u.active) "Desactivó" else "Activó") + " al usuario ${u.name}")
                                refresh()
                            }) { Text(if (u.active) "Desactivar" else "Activar") }
                            TextButton(onClick = { deleting = u }) { Text("Eliminar") }
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        var name by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        var role by remember { mutableStateOf(Role.BODEGUERO) }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Nuevo usuario") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, label = { Text("Usuario") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pass, onValueChange = { pass = it }, label = { Text("Clave") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    RoleChips(role) { role = it }
                    Text(role.desc, style = MaterialTheme.typography.bodySmall)
                    err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val e = AdminAuth.addUser(auth, name, pass, role)
                    if (e == null) {
                        onLog("Creó al usuario ${name.trim()} (${role.label})")
                        refresh(); adding = false
                    } else err = e
                }) { Text("Crear") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancelar") } }
        )
    }

    roleOf?.let { u ->
        var role by remember(u.name) { mutableStateOf(u.role) }
        AlertDialog(
            onDismissRequest = { roleOf = null },
            title = { Text("Rol de ${u.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoleChips(role) { role = it }
                    Text(role.desc, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    message = AdminAuth.setRole(auth, u.name, role)
                    if (message == null && role != u.role) onLog("Cambió el rol de ${u.name} a ${role.label}")
                    refresh(); roleOf = null
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { roleOf = null }) { Text("Cancelar") } }
        )
    }

    passOf?.let { u ->
        var pass by remember(u.name) { mutableStateOf("") }
        var err by remember(u.name) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { passOf = null },
            title = { Text("Nueva clave para ${u.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pass, onValueChange = { pass = it }, label = { Text("Clave nueva") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val e = AdminAuth.resetPassword(auth, u.name, pass)
                    if (e == null) { onLog("Restableció la clave de ${u.name}"); passOf = null } else err = e
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { passOf = null }) { Text("Cancelar") } }
        )
    }

    deleting?.let { u ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Eliminar usuario") },
            text = { Text("¿Eliminar a ${u.name}? Sus movimientos anteriores seguirán en el historial.") },
            confirmButton = {
                TextButton(onClick = {
                    message = AdminAuth.deleteUser(auth, u.name)
                    if (message == null) onLog("Eliminó al usuario ${u.name}")
                    refresh(); deleting = null
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun RoleChips(selected: Role, onSelect: (Role) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(Role.values().toList()) { _, r ->
            FilterChip(selected = r == selected, onClick = { onSelect(r) }, label = { Text(r.label) })
        }
    }
}

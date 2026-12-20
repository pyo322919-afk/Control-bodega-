package cl.emetelsur.bodegacontrol

import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Rol de un usuario: decide qué puede hacer en la app. */
enum class Role(val label: String, val desc: String) {
    ADMIN("Administrador", "Todo: usuarios, compañías, respaldos y configuración."),
    SUPERVISOR("Supervisor", "Opera y corrige inventario, traslada, hace conteos e informes. No gestiona usuarios ni restaura respaldos."),
    BODEGUERO("Bodeguero", "Registra entradas y salidas, escanea, consulta y ve historial. No edita ni elimina.");

    val canEdit: Boolean get() = this != BODEGUERO
    val canDelete: Boolean get() = this != BODEGUERO
    val canTransfer: Boolean get() = this != BODEGUERO
    val canCount: Boolean get() = this != BODEGUERO
    val canReports: Boolean get() = this != BODEGUERO
    val canContacts: Boolean get() = this != BODEGUERO
    val canSchedule: Boolean get() = this != BODEGUERO
    val canBackup: Boolean get() = this != BODEGUERO
    val canActivity: Boolean get() = this != BODEGUERO
    val canRestore: Boolean get() = this == ADMIN
    val canCompanies: Boolean get() = this == ADMIN
    val canUsers: Boolean get() = this == ADMIN
}

/** Usuario guardado. La clave nunca se guarda en texto plano: hash PBKDF2 con sal aleatoria. */
data class UserRec(
    val name: String,
    val salt: String,
    val hash: String,
    val algo: String,
    val iter: Int,
    val role: Role,
    val active: Boolean = true
)

/**
 * Usuarios de la app (administrador, supervisor, bodeguero) en las preferencias "auth".
 * El administrador único de versiones anteriores se migra solo como administrador.
 */
object AdminAuth {
    const val MIN_PASSWORD = 6
    private const val ITERATIONS = 100_000
    private const val DEFAULT_USER = "emetelchillan"
    private const val DEFAULT_PASS = "emetelsur"

    fun users(p: SharedPreferences): List<UserRec> {
        p.getString("users", null)?.let { raw ->
            val arr = runCatching { JSONArray(raw) }.getOrNull()
            if (arr != null) {
                val list = (0 until arr.length()).mapNotNull { i ->
                    runCatching {
                        val o = arr.getJSONObject(i)
                        UserRec(
                            o.getString("name"), o.getString("salt"), o.getString("hash"),
                            o.getString("algo"), o.optInt("iter", ITERATIONS),
                            runCatching { Role.valueOf(o.optString("role", "BODEGUERO")) }.getOrDefault(Role.BODEGUERO),
                            o.optBoolean("active", true)
                        )
                    }.getOrNull()
                }
                if (list.isNotEmpty()) return list
            }
        }
        // Primera vez, o versión anterior con un solo administrador.
        val migrated = if (p.contains("hash") && p.contains("user")) {
            UserRec(
                p.getString("user", DEFAULT_USER) ?: DEFAULT_USER,
                p.getString("salt", "") ?: "", p.getString("hash", "") ?: "",
                p.getString("algo", "PBKDF2WithHmacSHA1") ?: "PBKDF2WithHmacSHA1",
                p.getInt("iter", ITERATIONS), Role.ADMIN
            )
        } else {
            makeRec(DEFAULT_USER, DEFAULT_PASS, Role.ADMIN)
        }
        saveUsers(p, listOf(migrated))
        p.edit().remove("user").remove("salt").remove("hash").remove("algo").remove("iter").apply()
        return listOf(migrated)
    }

    fun find(p: SharedPreferences, name: String): UserRec? =
        users(p).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** Devuelve el usuario si existe, está activo y la clave es correcta. */
    fun verify(p: SharedPreferences, user: String, pass: String): UserRec? {
        val rec = users(p).firstOrNull { it.active && it.name.equals(user.trim(), ignoreCase = true) } ?: return null
        return if (matches(rec, pass)) rec else null
    }

    fun changePassword(p: SharedPreferences, user: String, old: String, new: String): Boolean {
        val rec = find(p, user) ?: return false
        if (!matches(rec, old)) return false
        replace(p, rec.name) { makeRec(it.name, new, it.role).copy(active = it.active) }
        return true
    }

    fun addUser(p: SharedPreferences, name: String, pass: String, role: Role): String? {
        val n = name.trim()
        return when {
            n.length < 3 -> "El usuario debe tener al menos 3 caracteres."
            users(p).any { it.name.equals(n, ignoreCase = true) } -> "Ese usuario ya existe."
            pass.length < MIN_PASSWORD -> "La clave debe tener al menos $MIN_PASSWORD caracteres."
            else -> { saveUsers(p, users(p) + makeRec(n, pass, role)); null }
        }
    }

    fun resetPassword(p: SharedPreferences, name: String, pass: String): String? {
        if (pass.length < MIN_PASSWORD) return "La clave debe tener al menos $MIN_PASSWORD caracteres."
        replace(p, name) { makeRec(it.name, pass, it.role).copy(active = it.active) }
        return null
    }

    fun setRole(p: SharedPreferences, name: String, role: Role): String? =
        guarded(p, name) { it.copy(role = role) }

    fun setActive(p: SharedPreferences, name: String, active: Boolean): String? =
        guarded(p, name) { it.copy(active = active) }

    fun deleteUser(p: SharedPreferences, name: String): String? {
        val rest = users(p).filter { !it.name.equals(name, ignoreCase = true) }
        if (rest.none { it.role == Role.ADMIN && it.active }) return "Debe quedar al menos un administrador activo."
        saveUsers(p, rest)
        return null
    }

    /** "Recordar usuario": guarda (o borra) el nombre para precargarlo en el login. */
    fun rememberedUser(p: SharedPreferences): String? =
        if (p.getBoolean("remember", false)) p.getString("remembered_user", null) else null

    fun setRemember(p: SharedPreferences, remember: Boolean, user: String) {
        val e = p.edit().putBoolean("remember", remember)
        if (remember) e.putString("remembered_user", user.trim()) else e.remove("remembered_user")
        e.apply()
    }

    // ---------------------------------------------------------------- internos

    private fun guarded(p: SharedPreferences, name: String, change: (UserRec) -> UserRec): String? {
        val updated = users(p).map { if (it.name.equals(name, ignoreCase = true)) change(it) else it }
        if (updated.none { it.role == Role.ADMIN && it.active }) return "Debe quedar al menos un administrador activo."
        saveUsers(p, updated)
        return null
    }

    private fun replace(p: SharedPreferences, name: String, change: (UserRec) -> UserRec) {
        saveUsers(p, users(p).map { if (it.name.equals(name, ignoreCase = true)) change(it) else it })
    }

    private fun saveUsers(p: SharedPreferences, list: List<UserRec>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("name", it.name).put("salt", it.salt).put("hash", it.hash)
                    .put("algo", it.algo).put("iter", it.iter).put("role", it.role.name).put("active", it.active)
            )
        }
        p.edit().putString("users", arr.toString()).apply()
    }

    private fun matches(rec: UserRec, pass: String): Boolean {
        val salt = runCatching { Base64.decode(rec.salt, Base64.NO_WRAP) }.getOrNull() ?: return false
        val saved = runCatching { Base64.decode(rec.hash, Base64.NO_WRAP) }.getOrNull() ?: return false
        val calc = runCatching { hash(pass, salt, rec.iter, rec.algo) }.getOrNull() ?: return false
        return MessageDigest.isEqual(saved, calc)
    }

    private fun makeRec(user: String, pass: String, role: Role): UserRec {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val algo = pickAlgo()
        val h = hash(pass, salt, ITERATIONS, algo)
        return UserRec(
            user.trim(), Base64.encodeToString(salt, Base64.NO_WRAP),
            Base64.encodeToString(h, Base64.NO_WRAP), algo, ITERATIONS, role
        )
    }

    // PBKDF2-SHA256 existe desde Android 8 (API 26); en versiones anteriores se usa SHA1.
    private fun pickAlgo(): String = runCatching {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        "PBKDF2WithHmacSHA256"
    }.getOrDefault("PBKDF2WithHmacSHA1")

    private fun hash(pass: String, salt: ByteArray, iter: Int, algo: String): ByteArray {
        val spec = PBEKeySpec(pass.toCharArray(), salt, iter, 256)
        return SecretKeyFactory.getInstance(algo).generateSecret(spec).encoded
    }
}

private const val MAX_ATTEMPTS = 5
private const val LOCK_MS = 30_000L

/** Pide usuario y clave. La primera vez crea el administrador por defecto. */
@Composable
fun LoginScreen(auth: SharedPreferences, onSuccess: (UserRec) -> Unit, onFailed: (String) -> Unit) {
    remember {
        AdminAuth.users(auth) // crea o migra los usuarios si hace falta
        true
    }
    val savedUser = remember { AdminAuth.rememberedUser(auth) }
    var user by rememberSaveable { mutableStateOf(savedUser ?: "") }
    var rememberUser by rememberSaveable { mutableStateOf(savedUser != null) }
    var pass by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var attempts by rememberSaveable { mutableStateOf(0) }
    var lockedUntil by rememberSaveable { mutableStateOf(0L) }

    fun submit() {
        error = null
        val now = SystemClock.elapsedRealtime()
        if (now < lockedUntil) {
            error = "Demasiados intentos. Espera ${(lockedUntil - now) / 1000 + 1} s."
            return
        }
        val rec = AdminAuth.verify(auth, user, pass)
        if (rec != null) {
            AdminAuth.setRemember(auth, rememberUser, rec.name)
            onSuccess(rec)
        } else {
            onFailed(user.trim())
            attempts++
            pass = ""
            if (attempts >= MAX_ATTEMPTS) {
                attempts = 0
                lockedUntil = SystemClock.elapsedRealtime() + LOCK_MS
                error = "Demasiados intentos. Espera 30 s."
            } else {
                error = "Usuario o clave incorrectos."
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Bienvenido(a)", style = MaterialTheme.typography.titleLarge)
        Text(
            "Bodega Chillán",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(4.dp))
        Text("EMETELSUR", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = user,
            onValueChange = { user = it },
            label = { Text("Usuario") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pass,
            onValueChange = { pass = it },
            label = { Text("Clave") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = rememberUser, onCheckedChange = { rememberUser = it })
            Text("Recordar usuario")
        }
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = { submit() }, modifier = Modifier.fillMaxWidth()) { Text("Entrar") }
    }
}

@Composable
fun ChangePasswordDialog(auth: SharedPreferences, userName: String, onDismiss: () -> Unit) {
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var new2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cambiar clave") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (done) {
                    Text("Clave actualizada.")
                } else {
                    for ((label, value, set) in listOf(
                        Triple("Clave actual", old, { s: String -> old = s }),
                        Triple("Clave nueva", new, { s: String -> new = s }),
                        Triple("Repetir clave nueva", new2, { s: String -> new2 = s })
                    )) {
                        OutlinedTextField(
                            value = value,
                            onValueChange = set,
                            label = { Text(label) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            if (done) {
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            } else {
                TextButton(onClick = {
                    when {
                        new.length < AdminAuth.MIN_PASSWORD ->
                            error = "La clave nueva debe tener al menos ${AdminAuth.MIN_PASSWORD} caracteres."
                        new != new2 -> error = "Las claves nuevas no coinciden."
                        !AdminAuth.changePassword(auth, userName, old, new) -> error = "La clave actual es incorrecta."
                        else -> done = true
                    }
                }) { Text("Guardar") }
            }
        },
        dismissButton = {
            if (!done) TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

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
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Un único administrador. La clave nunca se guarda en texto plano:
 * se almacena un hash PBKDF2 con sal aleatoria en las preferencias "auth".
 */
object AdminAuth {
    const val MIN_PASSWORD = 6
    private const val ITERATIONS = 100_000

    fun isConfigured(p: SharedPreferences) = p.contains("hash") && p.contains("user")

    fun setup(p: SharedPreferences, user: String, pass: String) = store(p, user.trim(), pass)

    fun verify(p: SharedPreferences, user: String, pass: String): Boolean {
        val savedUser = p.getString("user", null) ?: return false
        val userOk = MessageDigest.isEqual(
            savedUser.lowercase().toByteArray(),
            user.trim().lowercase().toByteArray()
        )
        return passwordMatches(p, pass) && userOk
    }

    /** Cambia la clave si [old] es correcta. Devuelve false si no coincide. */
    fun changePassword(p: SharedPreferences, old: String, new: String): Boolean {
        if (!passwordMatches(p, old)) return false
        store(p, p.getString("user", "") ?: "", new)
        return true
    }

    fun userName(p: SharedPreferences): String = p.getString("user", "") ?: ""

    /** "Recordar usuario": guarda (o borra) el nombre para precargarlo en el login. */
    fun rememberedUser(p: SharedPreferences): String? =
        if (p.getBoolean("remember", false)) p.getString("remembered_user", null) else null

    fun setRemember(p: SharedPreferences, remember: Boolean, user: String) {
        val e = p.edit().putBoolean("remember", remember)
        if (remember) e.putString("remembered_user", user.trim()) else e.remove("remembered_user")
        e.apply()
    }

    private fun passwordMatches(p: SharedPreferences, pass: String): Boolean {
        val salt = p.getString("salt", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return false
        val saved = p.getString("hash", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return false
        val algo = p.getString("algo", null) ?: return false
        val iter = p.getInt("iter", ITERATIONS)
        val calc = runCatching { hash(pass, salt, iter, algo) }.getOrNull() ?: return false
        return MessageDigest.isEqual(saved, calc)
    }

    private fun store(p: SharedPreferences, user: String, pass: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val algo = pickAlgo()
        val h = hash(pass, salt, ITERATIONS, algo)
        p.edit()
            .putString("user", user)
            .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("hash", Base64.encodeToString(h, Base64.NO_WRAP))
            .putString("algo", algo)
            .putInt("iter", ITERATIONS)
            .apply()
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

/** Administrador inicial. Se crea solo en el primer arranque; la clave se puede cambiar desde el menú. */
private const val DEFAULT_USER = "emetelchillan"
private const val DEFAULT_PASS = "emetelsur"

/** Pide usuario y clave. La primera vez crea el administrador por defecto. */
@Composable
fun LoginScreen(auth: SharedPreferences, onSuccess: () -> Unit) {
    remember {
        if (!AdminAuth.isConfigured(auth)) AdminAuth.setup(auth, DEFAULT_USER, DEFAULT_PASS)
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
        if (AdminAuth.verify(auth, user, pass)) {
            AdminAuth.setRemember(auth, rememberUser, user)
            onSuccess()
        } else {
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
fun ChangePasswordDialog(auth: SharedPreferences, onDismiss: () -> Unit) {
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
                        !AdminAuth.changePassword(auth, old, new) -> error = "La clave actual es incorrecta."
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

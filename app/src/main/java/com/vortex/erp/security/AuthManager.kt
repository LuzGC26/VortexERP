package com.vortex.erp.security

import com.vortex.erp.data.entity.Role
import com.vortex.erp.data.entity.User
import com.vortex.erp.data.repository.VortexRepository
import com.vortex.erp.util.Prefs
import java.util.UUID

/** Error de acceso que se muestra tal cual al usuario. */
class AuthException(message: String) : Exception(message)

/**
 * Cuentas, inicio de sesión y permisos.
 *
 * - Primer arranque: no hay cuentas; se crea el negocio y su administrador ([setup]).
 * - Contraseñas/PIN con PBKDF2 ([PasswordHasher]); nunca en texto plano.
 * - Bloqueo progresivo tras 5 intentos fallidos.
 * - Sesión que expira tras [SESSION_TIMEOUT_MS] sin actividad.
 * - El rol se lee siempre de la base de datos, nunca de lo que envía la interfaz.
 */
class AuthManager(private val repo: VortexRepository, private val prefs: Prefs) {

    companion object {
        const val SESSION_TIMEOUT_MS = 30 * 60_000L
        const val MAX_ATTEMPTS = 5
        private const val BASE_LOCK_MS = 5 * 60_000L
        private const val MAX_LOCK_MS = 60 * 60_000L
        private val USERNAME = Regex("^[a-zA-Z0-9._-]{3,30}$")
    }

    /** Hash de relleno para que un usuario inexistente tarde lo mismo que uno real. */
    private val dummyHash by lazy { PasswordHasher.hash("vortex-dummy") }

    suspend fun needsSetup(): Boolean = repo.userCount() == 0

    private fun lockFor(attempts: Int): Long =
        (BASE_LOCK_MS shl (attempts - MAX_ATTEMPTS).coerceIn(0, 4)).coerceAtMost(MAX_LOCK_MS)

    private fun minutes(ms: Long) = ((ms + 59_999) / 60_000).coerceAtLeast(1)

    fun validateUsername(u: String) {
        if (!USERNAME.matches(u)) throw AuthException("El usuario debe tener de 3 a 30 caracteres: letras, números, punto, guion o guion bajo")
    }

    /** Crea el negocio y su cuenta de administrador. Devuelve el código de recuperación (se muestra una sola vez). */
    suspend fun setup(business: String, name: String, username: String, password: String, openingCash: Double): Pair<User, String> {
        if (!needsSetup()) throw AuthException("El negocio ya está configurado")
        val biz = business.trim()
        val display = name.trim()
        val user = username.trim()
        if (biz.isEmpty()) throw AuthException("Escribe el nombre del negocio")
        if (display.isEmpty()) throw AuthException("Escribe tu nombre")
        validateUsername(user)
        SecretPolicy.adminError(password)?.let { throw AuthException(it) }
        if (openingCash < 0) throw AuthException("El fondo de caja no puede ser negativo")

        val admin = User(username = user, displayName = display, secretHash = PasswordHasher.hash(password), role = Role.ADMIN)
        val id = repo.insertUser(admin)
        prefs.businessName = biz
        prefs.businessId = UUID.randomUUID().toString()
        val code = PasswordHasher.recoveryCode()
        prefs.recoveryHash = PasswordHasher.hashRecovery(code)
        repo.openingCash(openingCash)
        val created = admin.copy(id = id, lastLogin = System.currentTimeMillis())
        repo.updateUser(created)
        startSession(created)
        return created to code
    }

    /** Valida usuario y contraseña/PIN con bloqueo por intentos. */
    suspend fun login(username: String, secret: String): User {
        val generic = "Usuario o contraseña incorrectos"
        if (username.isBlank() || secret.isEmpty()) throw AuthException("Escribe tu usuario y tu contraseña o PIN")
        val now = System.currentTimeMillis()
        val u = repo.findUser(username) ?: run {
            PasswordHasher.verify(secret, dummyHash) // mismo tiempo de respuesta aunque no exista
            throw AuthException(generic)
        }
        if (u.lockedUntil > now) {
            throw AuthException("Cuenta bloqueada por intentos fallidos. Intenta de nuevo en ${minutes(u.lockedUntil - now)} min.")
        }
        if (!PasswordHasher.verify(secret, u.secretHash)) {
            val attempts = u.failedAttempts + 1
            val locked = if (attempts >= MAX_ATTEMPTS) now + lockFor(attempts) else 0L
            repo.updateUser(u.copy(failedAttempts = attempts, lockedUntil = locked))
            if (locked > 0) throw AuthException("Demasiados intentos fallidos. La cuenta se bloqueó ${minutes(locked - now)} min.")
            val left = MAX_ATTEMPTS - attempts
            throw AuthException(if (left <= 2) "$generic. Te quedan $left intentos." else generic)
        }
        if (!u.active) throw AuthException("Esta cuenta está desactivada. Habla con el administrador del negocio.")
        val ok = u.copy(failedAttempts = 0, lockedUntil = 0, lastLogin = now)
        repo.updateUser(ok)
        startSession(ok)
        return ok
    }

    private fun startSession(u: User) {
        prefs.currentUser = u.username
        prefs.lastUser = u.username
        prefs.lastActivity = System.currentTimeMillis()
    }

    fun logout() {
        prefs.currentUser = null
        prefs.lastActivity = 0
    }

    /** Usuario de la sesión actual, o null si no hay sesión, expiró o la cuenta ya no es válida. */
    suspend fun current(touch: Boolean = true): User? {
        val name = prefs.currentUser ?: return null
        val now = System.currentTimeMillis()
        if (now - prefs.lastActivity > SESSION_TIMEOUT_MS) { logout(); return null }
        val u = repo.findUser(name)
        if (u == null || !u.active) { logout(); return null }
        if (touch) prefs.lastActivity = now
        return u
    }

    /** Restablece la contraseña del administrador con el código de recuperación. Devuelve un código nuevo. */
    suspend fun recover(code: String, newPassword: String): Pair<User, String> {
        val now = System.currentTimeMillis()
        if (prefs.recoveryLockedUntil > now)
            throw AuthException("Demasiados intentos. Intenta de nuevo en ${minutes(prefs.recoveryLockedUntil - now)} min.")
        SecretPolicy.adminError(newPassword)?.let { throw AuthException(it) }
        val normalized = code.trim().uppercase().replace(" ", "")
        if (prefs.recoveryHash.isEmpty() || !PasswordHasher.verifyRecovery(normalized, prefs.recoveryHash)) {
            val f = prefs.recoveryFailures + 1
            prefs.recoveryFailures = f
            if (f >= MAX_ATTEMPTS) prefs.recoveryLockedUntil = now + lockFor(f)
            throw AuthException("Código de recuperación incorrecto")
        }
        val admin = repo.userList().firstOrNull { it.isAdmin } ?: throw AuthException("No hay administrador registrado")
        val updated = admin.copy(secretHash = PasswordHasher.hash(newPassword), failedAttempts = 0, lockedUntil = 0, active = true)
        repo.updateUser(updated)
        prefs.recoveryFailures = 0
        prefs.recoveryLockedUntil = 0
        val newCode = PasswordHasher.recoveryCode()
        prefs.recoveryHash = PasswordHasher.hashRecovery(newCode)
        return updated to newCode
    }

    /** Cambio de contraseña/PIN propio: pide la actual. */
    suspend fun changeOwnSecret(user: User, current: String, new: String) {
        if (!PasswordHasher.verify(current, user.secretHash)) throw AuthException("La contraseña actual no es correcta")
        SecretPolicy.errorFor(user.role, new)?.let { throw AuthException(it) }
        repo.updateUser(user.copy(secretHash = PasswordHasher.hash(new)))
    }

    fun verifySecret(user: User, secret: String) = PasswordHasher.verify(secret, user.secretHash)

    fun newRecoveryCode(): String {
        val code = PasswordHasher.recoveryCode()
        prefs.recoveryHash = PasswordHasher.hashRecovery(code)
        return code
    }

    // ---------- Administración de trabajadores (solo administrador) ----------

    suspend fun createWorker(name: String, username: String, pin: String, salary: Double): User {
        val display = name.trim()
        val user = username.trim()
        if (display.isEmpty()) throw AuthException("Escribe el nombre del trabajador")
        validateUsername(user)
        if (repo.findUser(user) != null) throw AuthException("Ese usuario ya existe, elige otro")
        SecretPolicy.pinError(pin)?.let { throw AuthException(it) }
        if (salary < 0) throw AuthException("El sueldo no puede ser negativo")
        val w = User(username = user, displayName = display, secretHash = PasswordHasher.hash(pin), role = Role.WORKER, salary = salary)
        return w.copy(id = repo.insertUser(w))
    }

    suspend fun resetWorkerPin(worker: User, pin: String) {
        if (worker.isAdmin) throw AuthException("La contraseña del administrador se cambia desde su propia cuenta")
        SecretPolicy.pinError(pin)?.let { throw AuthException(it) }
        repo.updateUser(worker.copy(secretHash = PasswordHasher.hash(pin), failedAttempts = 0, lockedUntil = 0))
    }
}

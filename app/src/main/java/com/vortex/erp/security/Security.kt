package com.vortex.erp.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

/**
 * Hash de contraseñas y PIN con PBKDF2 + sal aleatoria de 16 bytes.
 * Formato guardado: "pbkdf2$<algoritmo>$<iteraciones>$<sal>$<hash>".
 * Nunca se guarda ni se compara la contraseña en texto plano.
 */
object PasswordHasher {
    private const val ITERATIONS = 60_000
    private const val KEY_BITS = 256
    private val random = SecureRandom()

    private val algorithm: String by lazy {
        // PBKDF2WithHmacSHA256 existe desde Android 8; en versiones anteriores se usa SHA1.
        runCatching { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256"); "PBKDF2WithHmacSHA256" }
            .getOrDefault("PBKDF2WithHmacSHA1")
    }

    private fun derive(secret: String, salt: ByteArray, iterations: Int, algo: String): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, KEY_BITS)
        try { return SecretKeyFactory.getInstance(algo).generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    fun hash(secret: String): String {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        return "pbkdf2$$algorithm$$ITERATIONS$${b64(salt)}$${b64(derive(secret, salt, ITERATIONS, algorithm))}"
    }

    fun verify(secret: String, stored: String): Boolean = runCatching {
        val parts = stored.split("$")
        if (parts.size != 5 || parts[0] != "pbkdf2") return false
        val expected = unb64(parts[4])
        val actual = derive(secret, unb64(parts[3]), parts[2].toInt(), parts[1])
        MessageDigest.isEqual(expected, actual) // comparación en tiempo constante
    }.getOrDefault(false)

    /**
     * Hash del código de recuperación. El código ya es aleatorio (12 caracteres, ~60 bits) y
     * tiene bloqueo por intentos, así que basta SHA-256 con sal: no necesita PBKDF2 lento.
     */
    fun hashRecovery(code: String): String {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        return "sha256$${b64(salt)}$${b64(sha256(salt, code))}"
    }

    fun verifyRecovery(code: String, stored: String): Boolean = runCatching {
        val parts = stored.split("$")
        if (parts.size != 3 || parts[0] != "sha256") return false
        MessageDigest.isEqual(unb64(parts[2]), sha256(unb64(parts[1]), code))
    }.getOrDefault(false)

    private fun sha256(salt: ByteArray, text: String): ByteArray =
        MessageDigest.getInstance("SHA-256").run { update(salt); digest(text.toByteArray(Charsets.UTF_8)) }

    /** Código de recuperación legible (sin 0/O/1/I), p. ej. "K7QM-3XRA-PZ9D". */
    fun recoveryCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..12).map { alphabet[random.nextInt(alphabet.length)] }
            .chunked(4).joinToString("-") { it.joinToString("") }
    }
}

/** Reglas de contraseñas según el rol. */
object SecretPolicy {
    /** Administrador: contraseña de 8+ caracteres con letras y números. */
    fun adminError(p: String): String? = when {
        p.length < 8 -> "La contraseña del administrador debe tener al menos 8 caracteres"
        p.length > 64 -> "La contraseña es demasiado larga"
        !p.any { it.isLetter() } || !p.any { it.isDigit() } -> "La contraseña debe combinar letras y números"
        else -> null
    }

    /** Trabajador: PIN numérico de 4 a 8 dígitos, sin secuencias obvias. */
    fun pinError(p: String): String? = when {
        !p.all { it.isDigit() } || p.length !in 4..8 -> "El PIN debe tener de 4 a 8 dígitos"
        p.toSet().size == 1 -> "El PIN no puede repetir el mismo dígito"
        "0123456789".contains(p) || "9876543210".contains(p) -> "El PIN no puede ser una secuencia (1234, 4321…)"
        else -> null
    }

    fun errorFor(role: String, p: String) =
        if (role == com.vortex.erp.data.entity.Role.ADMIN) adminError(p) else pinError(p)
}

/**
 * Cifra valores sensibles (claves de Firebase) antes de guardarlos en SharedPreferences.
 * Usa una llave AES-256-GCM que vive en el Android Keystore y no se puede extraer del equipo.
 * Si el Keystore no está disponible (p. ej. en pruebas con Robolectric) se guarda marcado como "plain:".
 */
object SecretBox {
    private const val ALIAS = "vortex_prefs_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun key(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
            }.generateKey()
    }.getOrNull()

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val k = key() ?: return "plain:$plain"
        return runCatching {
            val c = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, k) }
            "gcm:" + b64(c.iv) + ":" + b64(c.doFinal(plain.toByteArray(Charsets.UTF_8)))
        }.getOrElse { "plain:$plain" }
    }

    fun decrypt(stored: String): String = when {
        stored.isEmpty() -> ""
        stored.startsWith("plain:") -> stored.removePrefix("plain:")
        stored.startsWith("gcm:") -> runCatching {
            val (iv, data) = stored.removePrefix("gcm:").split(":", limit = 2)
            val c = Cipher.getInstance(TRANSFORMATION)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, unb64(iv)))
            String(c.doFinal(unb64(data)), Charsets.UTF_8)
        }.getOrDefault("")
        else -> stored // valor antiguo sin cifrar
    }
}

package com.vortex.erp.util

import android.content.Context
import android.content.SharedPreferences
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Money {
    private val fmt: NumberFormat = NumberFormat.getCurrencyInstance(Locale("es", "MX")).apply {
        maximumFractionDigits = 2; minimumFractionDigits = 2
    }
    fun f(v: Double): String = fmt.format(v)
}

object DateUtils {
    const val DAY = 86_400_000L
    private val es = Locale("es", "MX")

    fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun daysAgo(n: Int): Long = Calendar.getInstance().apply {
        timeInMillis = startOfToday(); add(Calendar.DAY_OF_YEAR, -n)
    }.timeInMillis

    fun startOfMonth(): Long = Calendar.getInstance().apply {
        timeInMillis = startOfToday(); set(Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis

    fun shortDay(ts: Long): String = SimpleDateFormat("EEE", es).format(Date(ts)).take(3).replaceFirstChar { it.uppercase() }
    fun dateTime(ts: Long): String = SimpleDateFormat("dd/MM/yyyy HH:mm", es).format(Date(ts))
    fun date(ts: Long): String = SimpleDateFormat("dd MMM yyyy", es).format(Date(ts))
    fun time(ts: Long): String = SimpleDateFormat("HH:mm", es).format(Date(ts))
}

class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("vortex_prefs", Context.MODE_PRIVATE)

    private fun str(k: String, d: String = "") = sp.getString(k, d) ?: d
    private fun put(k: String, v: String?) = sp.edit().putString(k, v).apply()

    /** Usuario con sesión abierta (se valida contra la base en cada llamada). */
    var currentUser: String?
        get() = sp.getString("current_user", null)
        set(v) = put("current_user", v)

    var lastUser: String?
        get() = sp.getString("last_user", null)
        set(v) = put("last_user", v)

    /** Última actividad de la sesión, para cerrarla por inactividad. */
    var lastActivity: Long
        get() = sp.getLong("last_activity", 0L)
        set(v) = sp.edit().putLong("last_activity", v).apply()

    var businessName: String
        get() = str("business_name")
        set(v) = put("business_name", v)

    var businessAddress: String
        get() = str("business_address")
        set(v) = put("business_address", v)

    /** Identificador aleatorio del negocio (se usa como carpeta en Firestore). */
    var businessId: String
        get() = str("business_id")
        set(v) = put("business_id", v)

    /** Hash PBKDF2 del código de recuperación del administrador. */
    var recoveryHash: String
        get() = str("recovery_hash")
        set(v) = put("recovery_hash", v)

    var recoveryFailures: Int
        get() = sp.getInt("recovery_failures", 0)
        set(v) = sp.edit().putInt("recovery_failures", v).apply()

    var recoveryLockedUntil: Long
        get() = sp.getLong("recovery_locked_until", 0L)
        set(v) = sp.edit().putLong("recovery_locked_until", v).apply()

    var aiServerUrl: String
        get() = str("ai_url")
        set(v) = put("ai_url", v)

    // Claves de Firebase: se guardan cifradas con el Android Keystore.
    var firebaseApiKey: String
        get() = com.vortex.erp.security.SecretBox.decrypt(str("fb_api_key"))
        set(v) = put("fb_api_key", com.vortex.erp.security.SecretBox.encrypt(v))

    var firebaseAppId: String
        get() = com.vortex.erp.security.SecretBox.decrypt(str("fb_app_id"))
        set(v) = put("fb_app_id", com.vortex.erp.security.SecretBox.encrypt(v))

    var firebaseProjectId: String
        get() = str("fb_project_id")
        set(v) = put("fb_project_id", v)

    var autoSync: Boolean
        get() = sp.getBoolean("auto_sync", true)
        set(v) = sp.edit().putBoolean("auto_sync", v).apply()

    var lastSync: Long
        get() = sp.getLong("last_sync", 0L)
        set(v) = sp.edit().putLong("last_sync", v).apply()

    /** Borra toda la configuración (al eliminar el negocio del dispositivo). */
    fun clear() = sp.edit().clear().apply()
}

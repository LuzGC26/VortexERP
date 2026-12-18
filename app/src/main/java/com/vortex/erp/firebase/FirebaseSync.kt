package com.vortex.erp.firebase

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.vortex.erp.data.entity.CashMovement
import com.vortex.erp.data.entity.Product
import com.vortex.erp.data.repository.VortexRepository
import com.vortex.erp.util.Prefs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.google.android.gms.tasks.Task

/**
 * Integración con Firebase (Cloud Firestore + Firebase Auth).
 * - Si el proyecto incluye app/google-services.json, se usa la configuración por defecto.
 * - Si no, se puede configurar desde la pantalla Configuración (API Key, App ID, Project ID).
 * La app funciona siempre offline con Room; Firebase se usa como respaldo/sincronización en la nube.
 */
class FirebaseSync(
    private val context: Context,
    private val prefs: Prefs,
    private val repository: VortexRepository
) {
    private var app: FirebaseApp? = null

    val isConfigured: Boolean get() = app != null

    fun init(): Boolean {
        app = try {
            FirebaseApp.getApps(context).firstOrNull() ?: run {
                if (prefs.firebaseApiKey.isNotBlank() && prefs.firebaseAppId.isNotBlank() && prefs.firebaseProjectId.isNotBlank()) {
                    val options = FirebaseOptions.Builder()
                        .setApiKey(prefs.firebaseApiKey.trim())
                        .setApplicationId(prefs.firebaseAppId.trim())
                        .setProjectId(prefs.firebaseProjectId.trim())
                        .build()
                    FirebaseApp.initializeApp(context, options)
                } else FirebaseApp.initializeApp(context)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Firebase no configurado: ${e.message}")
            null
        }
        return app != null
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
    }

    /** Carpeta del negocio en Firestore: identificador aleatorio creado al configurar el negocio. */
    private fun businessId(): String =
        prefs.businessId.ifBlank { throw IllegalStateException("El negocio no está configurado") }

    private suspend fun ensureAuth() {
        val a = app ?: return
        val auth = FirebaseAuth.getInstance(a)
        if (auth.currentUser == null) {
            try { auth.signInAnonymously().await() } catch (e: Exception) {
                Log.w(TAG, "Auth anónima no disponible: ${e.message}")
            }
        }
    }

    /** Sube toda la información local a Cloud Firestore. */
    suspend fun upload(): Result<Int> = runCatching {
        val a = app ?: throw IllegalStateException("Firebase no está configurado")
        withTimeout(30_000) {
            ensureAuth()
            val fs = FirebaseFirestore.getInstance(a)
            val root = fs.collection("vortex_erp").document(businessId())
            val data = repository.exportAll()
            var count = 0
            data.forEach { (collection, list) ->
                list.chunked(400).forEach { chunk ->
                    val batch = fs.batch()
                    chunk.forEach { item ->
                        val id = when (item) {
                            is Product -> item.id
                            is CashMovement -> item.id
                            is com.vortex.erp.data.entity.Sale -> item.id
                            is com.vortex.erp.data.entity.SaleItem -> item.id
                            is com.vortex.erp.data.entity.CashCut -> item.id
                            else -> 0L
                        }
                        batch.set(root.collection(collection).document(id.toString()), item)
                        count++
                    }
                    batch.commit().await()
                }
            }
            root.set(mapOf("business" to prefs.businessName, "updatedAt" to System.currentTimeMillis())).await()
            prefs.lastSync = System.currentTimeMillis()
            count
        }
    }

    /** Descarga productos y movimientos desde la nube y los fusiona con Room. */
    suspend fun download(): Result<Int> = runCatching {
        val a = app ?: throw IllegalStateException("Firebase no está configurado")
        withTimeout(30_000) {
            ensureAuth()
            val root = FirebaseFirestore.getInstance(a).collection("vortex_erp").document(businessId())
            val prods = root.collection("products").get().await().documents.mapNotNull { d ->
                runCatching {
                    Product(
                        id = d.getLong("id") ?: 0L,
                        name = d.getString("name") ?: return@runCatching null,
                        barcode = d.getString("barcode") ?: "",
                        category = d.getString("category") ?: "General",
                        price = d.getDouble("price") ?: 0.0,
                        cost = d.getDouble("cost") ?: 0.0,
                        stock = (d.getLong("stock") ?: 0L).toInt(),
                        minStock = (d.getLong("minStock") ?: 5L).toInt()
                    )
                }.getOrNull()
            }
            val movs = root.collection("movements").get().await().documents.mapNotNull { d ->
                runCatching {
                    CashMovement(
                        id = d.getLong("id") ?: 0L,
                        timestamp = d.getLong("timestamp") ?: 0L,
                        type = d.getString("type") ?: return@runCatching null,
                        category = d.getString("category") ?: "",
                        description = d.getString("description") ?: "",
                        amount = d.getDouble("amount") ?: 0.0,
                        saleId = d.getLong("saleId")
                    )
                }.getOrNull()
            }
            repository.restoreProducts(prods)
            repository.restoreMovements(movs)
            prods.size + movs.size
        }
    }

    companion object { private const val TAG = "VortexFirebase" }
}

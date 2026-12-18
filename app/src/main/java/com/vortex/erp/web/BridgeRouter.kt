package com.vortex.erp.web

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.vortex.erp.BuildConfig
import com.vortex.erp.VortexApp
import com.vortex.erp.ai.AiApi
import com.vortex.erp.ai.AlertLevel
import com.vortex.erp.data.entity.CashMovement
import com.vortex.erp.data.entity.MovementType
import com.vortex.erp.data.entity.Product
import com.vortex.erp.data.entity.CashCut
import com.vortex.erp.data.entity.Role
import com.vortex.erp.data.entity.Sale
import com.vortex.erp.data.entity.SaleItem
import com.vortex.erp.data.entity.User
import com.vortex.erp.security.AuthException
import com.vortex.erp.data.repository.CartItem
import com.vortex.erp.util.DateUtils
import kotlinx.coroutines.launch

/** Error de negocio que se muestra tal cual al usuario en la interfaz HTML5. */
class BridgeException(message: String) : Exception(message)

/**
 * Enrutador del puente JavaScript ↔ Kotlin.
 *
 * La interfaz HTML5 (assets/www) llama `Vortex.call("modulo.accion", {args})`;
 * aquí se valida la sesión, el ROL y los datos, se ejecuta la lógica de negocio
 * (Room, Firebase, IA) y se devuelve un objeto que se serializa a JSON.
 *
 * Los permisos se aplican aquí y no en la interfaz: aunque alguien modificara el
 * HTML/JS, una cuenta de trabajador no puede leer finanzas, sueldos ni configuración.
 */
class BridgeRouter(private val app: VortexApp) {
    private val repo get() = app.repository
    private val prefs get() = app.prefs
    private val auth get() = app.auth
    val gson = Gson()

    /** Se pueden llamar sin sesión. */
    private val publicMethods = setOf("auth.state", "auth.setup", "auth.login", "auth.recover", "app.info")

    /** Permitidos a trabajadores (además de los públicos). Todo lo demás es solo para el administrador. */
    private val workerMethods = setOf(
        "auth.logout", "auth.me", "auth.changeSecret",
        "dashboard.get",
        "products.list", "products.get", "products.byBarcode", "products.save", "products.restock",
        "pos.checkout",
        "sales.list", "sales.ticket",
        "cuts.preview", "cuts.list", "cuts.perform"
    )

    suspend fun handle(method: String, argsJson: String?): Any? = try {
        dispatch(method, argsJson)
    } catch (e: AuthException) {
        throw BridgeException(e.message ?: "Acceso denegado")
    }

    private suspend fun dispatch(method: String, argsJson: String?): Any? {
        val a: JsonObject = argsJson?.takeIf { it.isNotBlank() }
            ?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }
            ?: JsonObject()

        if (method in publicMethods) return publicCall(method, a)

        val me = auth.current() ?: throw BridgeException("Tu sesión expiró. Inicia sesión de nuevo.")
        if (!me.isAdmin && method !in workerMethods) {
            throw BridgeException("No tienes permiso para esta sección. Solo el administrador puede verla.")
        }

        return when (method) {
            // ---------- Sesión ----------
            "auth.logout" -> { auth.logout(); true }
            "auth.me" -> sessionInfo(me)
            "auth.changeSecret" -> {
                auth.changeOwnSecret(me, a.str("current"), a.str("new"))
                if (me.isAdmin) "Contraseña actualizada" else "PIN actualizado"
            }

            // ---------- Dashboard ----------
            "dashboard.get" -> if (me.isAdmin) dashboard(me) else workerDashboard(me)

            // ---------- Productos / Inventario ----------
            "products.list" -> repo.productList()
            "products.get" -> productDetail(a.long("id"), me)
            "products.byBarcode" -> repo.productByBarcode(a.str("code"))
                ?: throw BridgeException("No existe un producto con el código ${a.str("code")}")
            "products.save" -> saveProduct(a)
            "products.delete" -> {
                val p = repo.product(a.long("id")) ?: throw BridgeException("El producto ya no existe")
                repo.deleteProduct(p); true
            }
            // El trabajador puede surtir, pero solo el administrador registra el pago como gasto.
            "products.restock" -> restock(a.long("id"), a.int("qty"), a.dbl("cost"), a.bool("pay") && me.isAdmin)
            "products.simulate" -> {
                val p = repo.product(a.long("id")) ?: throw BridgeException("El producto ya no existe")
                val price = a.dbl("price")
                if (price <= 0) throw BridgeException("Precio inválido")
                mapOf("text" to app.ai.simulatePrice(p, sold30(p.id), price))
            }

            // ---------- Punto de venta ----------
            "pos.checkout" -> checkout(a, me)

            // ---------- Tickets ----------
            "sales.list" -> repo.allSalesList().map { if (me.isAdmin) it else it.forWorker() }
            "sales.ticket" -> ticket(a.long("id"), me)

            // ---------- Finanzas (solo administrador) ----------
            "movements.list" -> repo.movementList()
            "movements.save" -> saveMovement(a)
            "movements.delete" -> {
                val m = repo.movementList().find { it.id == a.long("id") } ?: throw BridgeException("El movimiento ya no existe")
                if (m.saleId != null) throw BridgeException("Los movimientos de venta no se pueden eliminar")
                repo.deleteMovement(m); true
            }

            // ---------- Corte de caja ----------
            "cuts.preview" -> repo.pendingCutPreview().let { if (me.isAdmin) it else it.forWorker() }
            "cuts.list" -> repo.cutList().map { if (me.isAdmin) it else it.forWorker() }
            "cuts.perform" -> {
                if (!a.has("counted")) throw BridgeException("Captura el efectivo contado")
                val counted = a.dbl("counted")
                if (counted < 0) throw BridgeException("Monto inválido")
                repo.performCut(counted, me.displayName).let { if (me.isAdmin) it else it.forWorker() }
            }

            // ---------- Trabajadores (solo administrador) ----------
            "users.list" -> repo.userList().map { userInfo(it) }
            "users.save" -> saveUser(a, me)
            "users.resetPin" -> {
                val u = repo.userById(a.long("id")) ?: throw BridgeException("La cuenta ya no existe")
                auth.resetWorkerPin(u, a.str("pin")); "PIN de ${u.displayName} actualizado"
            }
            "users.delete" -> {
                val u = repo.userById(a.long("id")) ?: throw BridgeException("La cuenta ya no existe")
                if (u.isAdmin) throw BridgeException("La cuenta del administrador no se puede eliminar")
                repo.deleteUser(u); true
            }
            "users.paySalary" -> paySalary(a)
            "auth.newRecoveryCode" -> {
                if (!auth.verifySecret(me, a.str("password"))) throw BridgeException("La contraseña no es correcta")
                mapOf("code" to auth.newRecoveryCode())
            }

            // ---------- Asistente IA (solo administrador: analiza ganancias y gastos) ----------
            "ai.analyze" -> app.ai.analyze()
            "ai.ask" -> {
                val q = a.str("question").trim()
                if (q.isEmpty()) throw BridgeException("Escribe una pregunta")
                mapOf("answer" to runCatching { app.ai.ask(q) }.getOrElse { "No pude analizar eso: ${it.message}" })
            }

            // ---------- Configuración y respaldo (solo administrador) ----------
            "settings.get" -> settings(me)
            "settings.save" -> saveSettings(a, me)
            "settings.testAi" -> testAi(a.str("url"))
            "sync.upload" -> {
                if (!app.firebase.isConfigured) throw BridgeException("Firebase no está configurado")
                app.firebase.upload().fold({ mapOf("count" to it) }, { throw BridgeException("Error de sincronización: ${it.message}") })
            }
            "sync.download" -> {
                if (!app.firebase.isConfigured) throw BridgeException("Firebase no está configurado")
                app.firebase.download().fold({ mapOf("count" to it) }, { throw BridgeException("Error al restaurar: ${it.message}") })
            }
            "data.reset" -> {
                if (!auth.verifySecret(me, a.str("password"))) throw BridgeException("La contraseña no es correcta")
                repo.clearAll()
                prefs.clear()
                true
            }
            else -> throw BridgeException("Acción desconocida: $method")
        }
    }

    // ================= Acceso =================

    private suspend fun publicCall(method: String, a: JsonObject): Any? = when (method) {
        "app.info" -> mapOf("version" to BuildConfig.VERSION_NAME, "business" to prefs.businessName)
        "auth.state" -> {
            val me = auth.current(touch = false)
            mapOf(
                "needsSetup" to auth.needsSetup(),
                "session" to me?.let { sessionInfo(it) },
                "lastUser" to prefs.lastUser,
                "business" to prefs.businessName
            )
        }
        "auth.setup" -> {
            // setup() ya deja la sesión abierta: no se vuelve a verificar la contraseña.
            val (admin, code) = auth.setup(a.str("business"), a.str("name"), a.str("user"), a.str("password"), a.dbl("cash"))
            mapOf("session" to sessionInfo(admin), "recoveryCode" to code)
        }
        "auth.login" -> sessionInfo(auth.login(a.str("user"), a.str("secret")))
        "auth.recover" -> {
            val (admin, code) = auth.recover(a.str("code"), a.str("password"))
            mapOf("user" to admin.username, "recoveryCode" to code)
        }
        else -> null
    }

    private fun sessionInfo(u: User) = mapOf(
        "user" to u.username, "name" to u.displayName, "role" to u.role,
        "isAdmin" to u.isAdmin, "business" to prefs.businessName
    )

    /** Datos de una cuenta para la interfaz: nunca incluye el hash de la contraseña. */
    private fun userInfo(u: User) = mapOf(
        "id" to u.id, "username" to u.username, "name" to u.displayName, "role" to u.role,
        "isAdmin" to u.isAdmin, "active" to u.active, "salary" to u.salary, "lastLogin" to u.lastLogin,
        "locked" to (u.lockedUntil > System.currentTimeMillis())
    )

    private suspend fun saveUser(a: JsonObject, me: User): Map<String, Any?> {
        val id = a.long("id")
        if (id <= 0) return userInfo(auth.createWorker(a.str("name"), a.str("user"), a.str("pin"), a.dbl("salary")))
        val u = repo.userById(id) ?: throw BridgeException("La cuenta ya no existe")
        val name = a.str("name").trim().ifEmpty { throw BridgeException("Escribe el nombre") }
        val salary = a.dbl("salary")
        if (salary < 0) throw BridgeException("El sueldo no puede ser negativo")
        val active = if (a.has("active")) a.bool("active") else u.active
        if (u.id == me.id && !active) throw BridgeException("No puedes desactivar tu propia cuenta")
        val updated = u.copy(displayName = name, salary = salary, active = active,
            failedAttempts = if (active) u.failedAttempts else 0)
        repo.updateUser(updated)
        return userInfo(updated)
    }

    private suspend fun paySalary(a: JsonObject): CashMovement {
        val u = repo.userById(a.long("id")) ?: throw BridgeException("La cuenta ya no existe")
        val amount = a.dbl("amount")
        if (amount <= 0) throw BridgeException("Monto inválido")
        val kind = a.str("kind").ifBlank { "Sueldos" }
        if (kind !in setOf("Sueldos", "Comisiones")) throw BridgeException("Tipo de pago inválido")
        val note = a.str("note").trim()
        val m = CashMovement(type = MovementType.EXPENSE, category = kind,
            description = (if (kind == "Sueldos") "Sueldo de " else "Comisión de ") + u.displayName + if (note.isNotEmpty()) " · $note" else "",
            amount = amount)
        return m.copy(id = repo.addMovement(m))
    }

    // ================= Vistas por rol =================

    /** Venta sin costo ni ganancia, para trabajadores. */
    private fun Sale.forWorker() = mapOf(
        "id" to id, "timestamp" to timestamp, "total" to total, "itemsCount" to itemsCount,
        "paymentMethod" to paymentMethod, "cashReceived" to cashReceived, "change" to change, "seller" to seller
    )

    private fun SaleItem.forWorker() = mapOf(
        "productName" to productName, "quantity" to quantity, "unitPrice" to unitPrice
    )

    /** Corte sin utilidad, gastos ni otros ingresos, para trabajadores. */
    private fun CashCut.forWorker() = mapOf(
        "id" to id, "timestamp" to timestamp, "fromTimestamp" to fromTimestamp, "salesCount" to salesCount,
        "salesTotal" to salesTotal, "expectedCash" to expectedCash, "countedCash" to countedCash,
        "difference" to difference, "user" to user
    )

    private suspend fun dashboard(me: User): Map<String, Any?> {
        val d = repo.dashboard()
        val report = app.ai.localAnalyze(app.ai.buildContext())
        val urgent = report.alerts.filter { it.alertLevel == AlertLevel.CRITICAL || it.alertLevel == AlertLevel.WARNING }
        return mapOf(
            "role" to me.role,
            "user" to me.displayName,
            "business" to prefs.businessName,
            "data" to d,
            "alert" to (urgent.firstOrNull() ?: report.alerts.firstOrNull()),
            "urgent" to urgent.size
        )
    }

    private suspend fun workerDashboard(me: User): Map<String, Any?> {
        val today = repo.salesSince(DateUtils.startOfToday())
        val mine = today.filter { it.sellerUser == me.username }
        return mapOf(
            "role" to me.role,
            "user" to me.displayName,
            "business" to prefs.businessName,
            "data" to mapOf(
                "mySalesToday" to mine.sumOf { it.total },
                "myTicketsToday" to mine.size,
                "ticketsToday" to today.size,
                "lowStock" to repo.productList().filter { it.stock <= it.minStock }
            )
        )
    }

    private suspend fun sold30(id: Long) =
        repo.productSalesSince(DateUtils.daysAgo(29)).find { it.productId == id }?.qty ?: 0

    private suspend fun productDetail(id: Long, me: User): Map<String, Any?> {
        val p = repo.product(id) ?: throw BridgeException("El producto ya no existe")
        return mapOf("product" to p, "sold30" to sold30(id), "canDelete" to me.isAdmin, "canPay" to me.isAdmin)
    }

    private suspend fun saveProduct(a: JsonObject): Product {
        val name = a.str("name").trim()
        val price = a.dbl("price")
        val cost = a.dbl("cost")
        val stock = a.int("stock")
        val minStock = if (a.has("minStock")) a.int("minStock") else 5
        when {
            name.isEmpty() -> throw BridgeException("El nombre es obligatorio")
            price <= 0 -> throw BridgeException("Precio inválido")
            cost < 0 -> throw BridgeException("Costo inválido")
            stock < 0 -> throw BridgeException("Cantidad inválida")
            minStock < 0 -> throw BridgeException("Stock mínimo inválido")
        }
        val id = a.long("id")
        val barcode = a.str("barcode").trim()
        val category = a.str("category").trim().ifEmpty { "General" }
        return if (id > 0) {
            val base = repo.product(id) ?: throw BridgeException("El producto ya no existe")
            base.copy(name = name, barcode = barcode, category = category, price = price, cost = cost, stock = stock, minStock = minStock)
                .also { repo.updateProduct(it) }
        } else {
            val p = Product(name = name, barcode = barcode, category = category, price = price, cost = cost, stock = stock, minStock = minStock)
            p.copy(id = repo.addProduct(p))
        }
    }

    private suspend fun restock(id: Long, qty: Int, cost: Double, pay: Boolean): Product {
        val p = repo.product(id) ?: throw BridgeException("El producto ya no existe")
        if (qty <= 0) throw BridgeException("Cantidad inválida")
        val unitCost = if (cost > 0) cost else p.cost
        repo.updateProduct(p.copy(stock = p.stock + qty, cost = unitCost))
        if (pay) repo.addMovement(
            CashMovement(type = MovementType.EXPENSE, category = "Proveedores",
                description = "Compra: $qty x ${p.name}", amount = qty * unitCost)
        )
        return repo.product(id)!!
    }

    private suspend fun checkout(a: JsonObject, me: User): Map<String, Any?> {
        val items = a.getAsJsonArray("items")?.mapNotNull { it.asJsonObject } ?: emptyList()
        if (items.isEmpty()) throw BridgeException("El ticket está vacío")
        val cart = items.map { o ->
            val p = repo.product(o.long("id")) ?: throw BridgeException("Un producto del ticket ya no existe")
            val q = o.int("qty")
            if (q <= 0) throw BridgeException("Cantidad inválida de ${p.name}")
            CartItem(p, q)
        }
        val method = a.str("method").ifBlank { "Efectivo" }
        if (method !in setOf("Efectivo", "Tarjeta", "Transferencia")) throw BridgeException("Método de pago inválido")
        val total = cart.sumOf { it.subtotal }
        val received = if (method == "Efectivo") a.dbl("received") else total
        if (method == "Efectivo" && received < total) throw BridgeException("Monto insuficiente")
        val id = try {
            repo.checkout(cart, method, received, me.displayName, me.username)
        } catch (e: Exception) {
            throw BridgeException(e.message ?: "Error al registrar la venta")
        }
        if (prefs.autoSync && app.firebase.isConfigured) app.appScope.launch { runCatching { app.firebase.upload() } }
        return mapOf("saleId" to id, "total" to total, "method" to method,
            "change" to if (method == "Efectivo") received - total else 0.0)
    }

    private suspend fun ticket(id: Long, me: User): Map<String, Any?> {
        val sale = repo.sale(id) ?: throw BridgeException("El ticket no existe")
        val items = repo.saleItems(id)
        return mapOf(
            "sale" to if (me.isAdmin) sale else sale.forWorker(),
            "items" to if (me.isAdmin) items else items.map { it.forWorker() },
            "business" to prefs.businessName,
            "address" to prefs.businessAddress
        )
    }

    private suspend fun saveMovement(a: JsonObject): CashMovement {
        val amount = a.dbl("amount")
        val cat = a.str("category").trim()
        val type = a.str("type")
        if (amount <= 0) throw BridgeException("Monto inválido")
        if (cat.isEmpty()) throw BridgeException("Elige una categoría")
        if (type != MovementType.INCOME && type != MovementType.EXPENSE) throw BridgeException("Tipo de movimiento inválido")
        val desc = a.str("description").trim()
        val id = a.long("id")
        return if (id > 0) {
            val m = repo.movementList().find { it.id == id } ?: throw BridgeException("El movimiento ya no existe")
            if (m.saleId != null) throw BridgeException("Los movimientos de venta no se pueden editar")
            m.copy(type = type, category = cat, description = desc, amount = amount).also { repo.updateMovement(it) }
        } else {
            val m = CashMovement(type = type, category = cat, description = desc, amount = amount)
            m.copy(id = repo.addMovement(m))
        }
    }

    private fun settings(me: User) = mapOf(
        "business" to prefs.businessName,
        "address" to prefs.businessAddress,
        "aiUrl" to prefs.aiServerUrl,
        "fbApiKey" to prefs.firebaseApiKey,
        "fbAppId" to prefs.firebaseAppId,
        "fbProjectId" to prefs.firebaseProjectId,
        "autoSync" to prefs.autoSync,
        "firebaseConfigured" to app.firebase.isConfigured,
        "lastSync" to prefs.lastSync,
        "version" to BuildConfig.VERSION_NAME,
        "user" to me.username
    )

    private fun saveSettings(a: JsonObject, me: User): Map<String, Any?> {
        val aiUrl = a.str("aiUrl").trim()
        if (aiUrl.isNotEmpty() && !aiUrl.startsWith("http://") && !aiUrl.startsWith("https://"))
            throw BridgeException("La URL del servidor IA debe iniciar con http:// o https://")
        val business = a.str("business").trim()
        if (business.isEmpty()) throw BridgeException("Escribe el nombre del negocio")
        prefs.businessName = business.take(60)
        prefs.businessAddress = a.str("address").trim().take(80)
        prefs.aiServerUrl = aiUrl
        prefs.firebaseApiKey = a.str("fbApiKey").trim()
        prefs.firebaseAppId = a.str("fbAppId").trim()
        prefs.firebaseProjectId = a.str("fbProjectId").trim()
        prefs.autoSync = a.bool("autoSync")
        if (!app.firebase.isConfigured) app.firebase.init()
        return settings(me)
    }

    private suspend fun testAi(url: String): String {
        val u = url.trim()
        if (!u.startsWith("http")) return "Sin URL: se usa el motor IA local (offline)."
        return runCatching { AiApi.create(u).health() }
            .fold({ "Servidor IA conectado correctamente." }, { "No se pudo conectar: ${it.message}. Se usará la IA local." })
    }

    // ================= Utilidades JSON =================

    private fun JsonObject.str(k: String): String =
        get(k)?.takeIf { !it.isJsonNull }?.let { runCatching { it.asString }.getOrNull() } ?: ""
    private fun JsonObject.dbl(k: String): Double =
        get(k)?.takeIf { !it.isJsonNull }?.let { runCatching { it.asString.replace(",", ".").trim().toDouble() }.getOrNull() }
            ?.takeIf { it.isFinite() } ?: 0.0
    private fun JsonObject.long(k: String): Long = dbl(k).toLong()
    private fun JsonObject.int(k: String): Int = dbl(k).toInt()
    private fun JsonObject.bool(k: String): Boolean =
        get(k)?.takeIf { !it.isJsonNull }?.let { runCatching { it.asBoolean }.getOrNull() } ?: false
}

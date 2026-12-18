package com.vortex.erp

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vortex.erp.data.VortexDatabase
import com.vortex.erp.data.entity.CashCut
import com.vortex.erp.data.entity.CashMovement
import com.vortex.erp.data.entity.MovementType
import com.vortex.erp.data.entity.Product
import com.vortex.erp.data.repository.CartItem
import com.vortex.erp.data.repository.InsufficientStockException
import com.vortex.erp.security.AuthException
import com.vortex.erp.security.AuthManager
import com.vortex.erp.security.PasswordHasher
import com.vortex.erp.web.BridgeException
import com.vortex.erp.web.BridgeRouter
import com.vortex.erp.web.WebAppActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class VortexFlowTest {
    private val app get() = ApplicationProvider.getApplicationContext<VortexApp>()
    private val router by lazy { BridgeRouter(app) }

    private val adminPass = "Negocio2026"

    @Before
    fun clean() = runBlocking(kotlinx.coroutines.Dispatchers.IO) { app.repository.clearAll(); app.prefs.clear() }

    @After
    fun tearDown() = VortexDatabase.resetForTests()

    private fun idle() { repeat(5) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(150) } }

    private fun call(method: String, args: String = "{}"): Any? = runBlocking(kotlinx.coroutines.Dispatchers.IO) { router.handle(method, args) }

    private fun assertBridgeError(expected: String, block: () -> Unit) {
        try { block(); fail("Se esperaba error: $expected") }
        catch (e: BridgeException) { assertTrue(e.message, e.message!!.contains(expected)) }
    }

    /** Crea el negocio desde cero con su administrador (sesión abierta). */
    private fun setupBusiness(cash: Double = 500.0): String {
        val r = call("auth.setup", """{"business":"Abarrotes Luz","name":"Luz","user":"luz","password":"$adminPass","cash":$cash}""") as Map<*, *>
        return r["recoveryCode"] as String
    }

    private fun addProduct(name: String, price: Double, cost: Double, stock: Int, min: Int = 5) =
        call("products.save", """{"name":"$name","price":$price,"cost":$cost,"stock":$stock,"minStock":$min}""") as Product

    // ---------- Arranque desde cero ----------

    @Test
    fun appStartsEmptyAndRequiresSetup() {
        val state = call("auth.state") as Map<*, *>
        assertEquals(true, state["needsSetup"])
        assertNull(state["session"])
        assertEquals(0, runBlocking { app.repository.productList().size })
        assertEquals(0.0, runBlocking { app.repository.balance() }, 0.001)
        // No existe ninguna cuenta precargada (como admin/1234)
        assertBridgeError("incorrectos") { call("auth.login", """{"user":"admin","secret":"1234"}""") }
        assertBridgeError("sesión expiró") { call("products.list") }

        // Contraseña débil y usuario inválido rechazados
        assertBridgeError("8 caracteres") { call("auth.setup", """{"business":"X","name":"Y","user":"luz","password":"abc"}""") }
        assertBridgeError("letras y números") { call("auth.setup", """{"business":"X","name":"Y","user":"luz","password":"abcdefghij"}""") }
        assertBridgeError("usuario") { call("auth.setup", """{"business":"X","name":"Y","user":"a b","password":"$adminPass"}""") }

        val code = setupBusiness()
        assertTrue(code.matches(Regex("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}")))
        assertEquals(500.0, runBlocking { app.repository.balance() }, 0.001)
        assertBridgeError("ya está configurado") { setupBusiness() }

        val after = call("auth.state") as Map<*, *>
        assertEquals(false, after["needsSetup"])
        assertEquals(true, (after["session"] as Map<*, *>)["isAdmin"])
    }

    // ---------- Seguridad de cuentas ----------

    @Test
    fun passwordsAreHashedAndLoginLocksAfterFailures() = runBlocking {
        setupBusiness()
        val admin = app.repository.findUser("luz")!!
        assertFalse(admin.secretHash.contains(adminPass))
        assertTrue(admin.secretHash.startsWith("pbkdf2$"))
        assertNotEquals(PasswordHasher.hash(adminPass), PasswordHasher.hash(adminPass)) // sal distinta
        assertTrue(PasswordHasher.verify(adminPass, admin.secretHash))

        call("auth.logout")
        repeat(AuthManager.MAX_ATTEMPTS - 1) {
            assertBridgeError("incorrectos") { call("auth.login", """{"user":"luz","secret":"mala$it"}""") }
        }
        assertBridgeError("bloqueó") { call("auth.login", """{"user":"luz","secret":"otra"}""") }
        // Bloqueada: ni con la contraseña correcta entra
        assertBridgeError("bloqueada") { call("auth.login", """{"user":"luz","secret":"$adminPass"}""") }

        // Al pasar el bloqueo, entra y se reinician los intentos
        app.repository.updateUser(app.repository.findUser("luz")!!.copy(lockedUntil = 0))
        val ok = call("auth.login", """{"user":"luz","secret":"$adminPass"}""") as Map<*, *>
        assertEquals("ADMIN", ok["role"])
        assertEquals(0, app.repository.findUser("luz")!!.failedAttempts)

        // Sesión vencida por inactividad
        app.prefs.lastActivity = System.currentTimeMillis() - AuthManager.SESSION_TIMEOUT_MS - 1
        assertBridgeError("sesión expiró") { call("products.list") }
    }

    @Test
    fun recoveryCodeResetsAdminPassword() {
        val code = setupBusiness()
        call("auth.logout")
        assertBridgeError("incorrecto") { call("auth.recover", """{"code":"AAAA-BBBB-CCCC","password":"Nueva2026x"}""") }
        val r = call("auth.recover", """{"code":"${code.lowercase()}","password":"Nueva2026x"}""") as Map<*, *>
        val newCode = r["recoveryCode"] as String
        assertNotEquals(code, newCode)
        // El código viejo ya no sirve y la nueva contraseña sí
        assertBridgeError("incorrecto") { call("auth.recover", """{"code":"$code","password":"Otra2026xx"}""") }
        call("auth.login", """{"user":"luz","secret":"Nueva2026x"}""")
        assertBridgeError("actual no es correcta") { call("auth.changeSecret", """{"current":"x","new":"Otra2026xx"}""") }
        assertEquals("Contraseña actualizada", call("auth.changeSecret", """{"current":"Nueva2026x","new":"Otra2026xx"}"""))
    }

    // ---------- Roles: administrador y trabajadores ----------

    @Test
    fun workersCannotSeeFinances() = runBlocking {
        setupBusiness()
        val p = addProduct("Refresco 600ml", 18.0, 12.0, 20)

        // El administrador crea al trabajador (PIN débil rechazado)
        assertBridgeError("secuencia") { call("users.save", """{"name":"Pedro","user":"pedro","pin":"1234"}""") }
        val w = call("users.save", """{"name":"Pedro","user":"pedro","pin":"4826","salary":1500}""") as Map<*, *>
        assertFalse(w.containsKey("secretHash"))
        assertBridgeError("ya existe") { call("users.save", """{"name":"Otro","user":"PEDRO","pin":"4826"}""") }
        call("users.paySalary", """{"id":${w["id"]},"amount":1500}""")
        assertEquals(500.0 - 1500.0, app.repository.balance(), 0.001)

        // El trabajador entra con su PIN
        call("auth.logout")
        val s = call("auth.login", """{"user":"pedro","secret":"4826"}""") as Map<*, *>
        assertEquals(false, s["isAdmin"])

        // Puede: vender, inventario, tickets y cortes
        val nuevo = addProduct("Papas", 22.0, 15.0, 10)
        call("pos.checkout", """{"items":[{"id":${p.id},"qty":2}],"method":"Tarjeta"}""")
        val sales = call("sales.list") as List<*>
        val sale = sales.first() as Map<*, *>
        assertFalse(sale.containsKey("profit"))
        assertEquals("Pedro", sale["seller"])
        val ticket = call("sales.ticket", """{"id":${sale["id"]}}""") as Map<*, *>
        assertFalse(((ticket["items"] as List<*>).first() as Map<*, *>).containsKey("unitCost"))
        val preview = call("cuts.preview") as Map<*, *>
        assertFalse(preview.containsKey("profitTotal"))
        assertFalse(preview.containsKey("expenseTotal"))
        val dash = call("dashboard.get") as Map<*, *>
        assertEquals(36.0, (dash["data"] as Map<*, *>)["mySalesToday"] as Double, 0.001)
        assertFalse((dash["data"] as Map<*, *>).containsKey("cash"))

        // Surtir sí, pero sin registrar gastos en finanzas
        val before = app.repository.movementList().size
        call("products.restock", """{"id":${nuevo.id},"qty":5,"cost":15,"pay":true}""")
        assertEquals(15, app.repository.product(nuevo.id)!!.stock)
        assertEquals(before, app.repository.movementList().size)

        // No puede: finanzas, sueldos, trabajadores, IA, configuración, borrar productos ni datos
        listOf(
            "movements.list", "users.list", "users.paySalary", "ai.analyze", "ai.ask",
            "settings.get", "sync.upload", "data.reset", "products.delete", "products.simulate"
        ).forEach { m -> assertBridgeError("No tienes permiso") { call(m, """{"id":${p.id}}""") } }
        assertBridgeError("No tienes permiso") { call("movements.save", """{"type":"GASTO","category":"Renta","amount":10}""") }

        // Cambio de PIN propio
        call("auth.changeSecret", """{"current":"4826","new":"7391"}""")

        // Cuenta desactivada: ya no entra y su sesión abierta se cierra
        call("auth.logout")
        call("auth.login", """{"user":"luz","secret":"$adminPass"}""")
        call("users.save", """{"id":${w["id"]},"name":"Pedro","salary":1500,"active":false}""")
        call("auth.logout")
        assertBridgeError("desactivada") { call("auth.login", """{"user":"pedro","secret":"7391"}""") }
    }

    @Test
    fun adminBusinessFlowAndValidation() = runBlocking {
        setupBusiness(cash = 0.0)
        val refresco = addProduct("Refresco 600ml", 18.0, 12.5, 48, 12)
        val papas = addProduct("Papas Sabritas", 22.0, 15.0, 30, 8)
        addProduct("Atún en lata", 24.0, 17.5, 3, 6)
        val repo = app.repository

        // Venta → Ticket → Inventario → Caja → Ganancias
        val saleId = repo.checkout(listOf(CartItem(refresco, 2), CartItem(papas, 1)), "Efectivo", 100.0, "Luz", "luz")
        val sale = repo.sale(saleId)!!
        assertEquals(58.0, sale.total, 0.001)
        assertEquals(42.0, sale.change, 0.001)
        assertEquals(58.0 - (2 * 12.5 + 15.0), sale.profit, 0.001)
        assertEquals(46, repo.product(refresco.id)!!.stock)
        assertEquals(58.0, repo.balance(), 0.001)
        try { repo.checkout(listOf(CartItem(repo.product(refresco.id)!!, 9999)), "Tarjeta", 0.0, "Luz"); fail() }
        catch (e: InsufficientStockException) { }

        // Validaciones del punto de venta en el puente
        assertBridgeError("insuficiente") { call("pos.checkout", """{"items":[{"id":${refresco.id},"qty":1}],"method":"Efectivo","received":1}""") }
        assertBridgeError("Cantidad inválida") { call("pos.checkout", """{"items":[{"id":${refresco.id},"qty":0}],"method":"Tarjeta"}""") }
        assertBridgeError("vacío") { call("pos.checkout", """{"items":[],"method":"Tarjeta"}""") }
        assertBridgeError("nombre") { call("products.save", """{"name":"","price":10,"cost":5,"stock":1}""") }
        assertBridgeError("Precio") { call("products.save", """{"name":"X","price":-1,"cost":5,"stock":1}""") }
        assertBridgeError("Acción desconocida") { call("nada.existe") }
        // JSON mal formado no rompe la app
        assertBridgeError("Escribe tu usuario") { call("auth.login", "{esto no es json") }

        // Finanzas
        repo.addMovement(CashMovement(type = MovementType.EXPENSE, category = "Renta", description = "Local", amount = 20.0))
        @Suppress("UNCHECKED_CAST")
        val movs = call("movements.list") as List<CashMovement>
        assertBridgeError("no se pueden eliminar") { call("movements.delete", """{"id":${movs.first { it.saleId != null }.id}}""") }
        val d = repo.dashboard()
        assertEquals(58.0 - 20.0, d.cash, 0.001)
        assertEquals(1, d.lowStock.size)

        // Corte de caja con faltante
        val cut = call("cuts.perform", """{"counted":${d.cash - 10}}""") as CashCut
        assertEquals(-10.0, cut.difference, 0.001)
        assertEquals("Luz", cut.user)

        // IA con datos reales del negocio (motor local)
        val report = app.ai.analyze()
        assertTrue(report.source.contains("local"))
        assertTrue(report.alerts.isNotEmpty())
        assertTrue(app.ai.ask("¿Qué pasa si subo Papas Sabritas a 25?").contains("Simulación"))

        // Configuración
        assertBridgeError("http") { call("settings.save", """{"business":"X","aiUrl":"ftp://x"}""") }
        assertBridgeError("Firebase no está configurado") { call("sync.upload") }
        call("settings.save", """{"business":"Abarrotes Luz","fbApiKey":"clave-secreta"}""")
        assertEquals("clave-secreta", app.prefs.firebaseApiKey)

        // Borrar todo exige la contraseña y deja la app como nueva
        assertBridgeError("no es correcta") { call("data.reset", """{"password":"x"}""") }
        call("data.reset", """{"password":"$adminPass"}""")
        assertEquals(true, (call("auth.state") as Map<*, *>)["needsSetup"])
        assertTrue(router.gson.toJson(call("auth.state")).startsWith("{"))
    }

    @Test
    fun webAppLoadsHtml5Interface() {
        val activity = Robolectric.buildActivity(WebAppActivity::class.java).setup().get()
        idle()
        assertEquals(WebAppActivity.START_URL, shadowOf(activity.webView).lastLoadedUrl)

        val assets = app.assets
        val html = assets.open("www/index.html").bufferedReader().readText()
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertFalse("No debe haber credenciales precargadas", html.contains("1234") || html.contains("vortex)"))
        Regex("""(?:src|href)="((?:js|css)/[^"]+)"""").findAll(html).forEach {
            assets.open("www/" + it.groupValues[1]).close()
        }
    }
}

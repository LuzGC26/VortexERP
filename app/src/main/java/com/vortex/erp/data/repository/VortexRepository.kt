package com.vortex.erp.data.repository

import androidx.room.withTransaction
import com.vortex.erp.data.VortexDatabase
import com.vortex.erp.data.entity.*
import com.vortex.erp.util.DateUtils

data class CartItem(val product: Product, var quantity: Int) {
    val subtotal: Double get() = product.price * quantity
}

class InsufficientStockException(val productName: String, val available: Int) :
    Exception("Stock insuficiente de $productName (disponible: $available)")

data class DashboardData(
    val salesToday: Double,
    val ticketsToday: Int,
    val grossProfitToday: Double,
    val expensesToday: Double,
    val incomeToday: Double,
    val netProfitToday: Double,
    val salesMonth: Double,
    val netProfitMonth: Double,
    val cash: Double,
    val expensesByCategory: List<CategoryTotal>,
    val last7Days: List<DayTotal>,
    val lowStock: List<Product>
)

class VortexRepository(private val db: VortexDatabase) {
    private val users = db.userDao()
    private val products = db.productDao()
    private val sales = db.saleDao()
    private val cash = db.cashDao()

    // ---------- Usuarios (la lógica de acceso vive en security/AuthManager) ----------
    suspend fun userCount() = users.count()
    suspend fun userList() = users.all()
    suspend fun findUser(username: String) = users.findByUsername(username.trim())
    suspend fun userById(id: Long) = users.byId(id)
    suspend fun insertUser(user: User) = users.insert(user)
    suspend fun updateUser(user: User) = users.update(user)
    suspend fun deleteUser(user: User) = users.delete(user)
    suspend fun activeAdmins() = users.activeAdmins()

    // ---------- Productos ----------
    val allProducts = products.observeAll()
    val lowStockProducts = products.observeLowStock()
    suspend fun productList() = products.all()
    suspend fun product(id: Long) = products.byId(id)
    suspend fun productByBarcode(code: String) = products.byBarcode(code.trim())
    suspend fun addProduct(p: Product) = products.insert(p)
    suspend fun updateProduct(p: Product) = products.update(p.copy(updatedAt = System.currentTimeMillis()))
    suspend fun deleteProduct(p: Product) = products.delete(p)

    // ---------- Ventas (Venta → Ticket → Inventario → Caja → Ganancias) ----------
    val allSales = sales.observeAll()
    suspend fun sale(id: Long) = sales.byId(id)
    suspend fun saleItems(id: Long) = sales.itemsFor(id)
    suspend fun allSalesList() = sales.all()

    suspend fun checkout(cart: List<CartItem>, paymentMethod: String, cashReceived: Double, seller: String, sellerUser: String = ""): Long =
        db.withTransaction {
            // Validar stock actual en BD
            cart.forEach { ci ->
                val fresh = products.byId(ci.product.id)
                    ?: throw IllegalStateException("Producto eliminado: ${ci.product.name}")
                if (fresh.stock < ci.quantity) throw InsufficientStockException(fresh.name, fresh.stock)
            }
            val total = cart.sumOf { it.subtotal }
            val totalCost = cart.sumOf { it.product.cost * it.quantity }
            val now = System.currentTimeMillis()
            val saleId = sales.insertSale(
                Sale(
                    timestamp = now,
                    total = total,
                    totalCost = totalCost,
                    profit = total - totalCost,
                    itemsCount = cart.sumOf { it.quantity },
                    paymentMethod = paymentMethod,
                    cashReceived = if (paymentMethod == "Efectivo") cashReceived else total,
                    change = if (paymentMethod == "Efectivo") (cashReceived - total).coerceAtLeast(0.0) else 0.0,
                    seller = seller,
                    sellerUser = sellerUser
                )
            )
            // Ticket digital
            sales.insertItems(cart.map {
                SaleItem(
                    saleId = saleId, productId = it.product.id, productName = it.product.name,
                    quantity = it.quantity, unitPrice = it.product.price, unitCost = it.product.cost
                )
            })
            // Inventario
            cart.forEach { products.decreaseStock(it.product.id, it.quantity, now) }
            // Caja
            cash.insert(
                CashMovement(
                    timestamp = now, type = MovementType.INCOME, category = "Venta",
                    description = "Ticket #${saleId.toString().padStart(5, '0')} ($paymentMethod)",
                    amount = total, saleId = saleId
                )
            )
            saleId
        }

    // ---------- Caja / Finanzas ----------
    val allMovements = cash.observeAll()
    val cashBalance = cash.observeBalance()
    val cashCuts = cash.observeCuts()
    suspend fun movementList() = cash.all()
    suspend fun cutList() = cash.allCuts()
    suspend fun addMovement(m: CashMovement) = cash.insert(m)
    suspend fun updateMovement(m: CashMovement) = cash.update(m)
    suspend fun deleteMovement(m: CashMovement) = cash.delete(m)

    suspend fun pendingCutPreview(): CashCut {
        val from = cash.lastCut()?.timestamp ?: 0L
        val s = sales.since(from)
        val mv = cash.since(from)
        val income = mv.filter { it.type == MovementType.INCOME && it.category != "Venta" }.sumOf { it.amount }
        val expense = mv.filter { it.type == MovementType.EXPENSE }.sumOf { it.amount }
        return CashCut(
            fromTimestamp = from,
            salesCount = s.size,
            salesTotal = s.sumOf { it.total },
            profitTotal = s.sumOf { it.profit } - expense,
            incomeTotal = income,
            expenseTotal = expense,
            expectedCash = cash.balance(),
            countedCash = 0.0,
            difference = 0.0,
            user = ""
        )
    }

    suspend fun performCut(counted: Double, user: String): CashCut {
        val p = pendingCutPreview()
        val cut = p.copy(
            timestamp = System.currentTimeMillis(),
            countedCash = counted, difference = counted - p.expectedCash, user = user
        )
        db.withTransaction {
            if (cut.difference != 0.0) {
                cash.insert(
                    CashMovement(
                        type = if (cut.difference > 0) MovementType.INCOME else MovementType.EXPENSE,
                        category = "Ajuste de caja",
                        description = if (cut.difference > 0) "Sobrante en corte de caja" else "Faltante en corte de caja",
                        amount = kotlin.math.abs(cut.difference)
                    )
                )
            }
            cash.insertCut(cut)
        }
        return cut
    }

    // ---------- Dashboard ----------
    suspend fun dashboard(): DashboardData {
        val today = DateUtils.startOfToday()
        val month = DateUtils.startOfMonth()
        val sToday = sales.since(today)
        val mToday = cash.since(today)
        val sMonth = sales.since(month)
        val mMonth = cash.since(month)
        val expToday = mToday.filter { it.type == MovementType.EXPENSE }.sumOf { it.amount }
        val incToday = mToday.filter { it.type == MovementType.INCOME && it.category != "Venta" && it.category != "Fondo inicial" }.sumOf { it.amount }
        val expMonth = mMonth.filter { it.type == MovementType.EXPENSE }.sumOf { it.amount }
        val incMonth = mMonth.filter { it.type == MovementType.INCOME && it.category != "Venta" && it.category != "Fondo inicial" }.sumOf { it.amount }
        val gross = sToday.sumOf { it.profit }
        val week = sales.since(DateUtils.daysAgo(6))
        val days = (6 downTo 0).map { d ->
            val start = DateUtils.daysAgo(d)
            val end = start + DateUtils.DAY
            DayTotal(DateUtils.shortDay(start), week.filter { it.timestamp in start until end }.sumOf { it.total })
        }
        return DashboardData(
            salesToday = sToday.sumOf { it.total },
            ticketsToday = sToday.size,
            grossProfitToday = gross,
            expensesToday = expToday,
            incomeToday = incToday,
            netProfitToday = gross + incToday - expToday,
            salesMonth = sMonth.sumOf { it.total },
            netProfitMonth = sMonth.sumOf { it.profit } + incMonth - expMonth,
            cash = cash.balance(),
            expensesByCategory = cash.expensesByCategory(month),
            last7Days = days,
            lowStock = products.all().filter { it.stock <= it.minStock }
        )
    }

    // ---------- Datos para IA ----------
    suspend fun salesSince(from: Long) = sales.since(from)
    suspend fun movementsSince(from: Long) = cash.since(from)
    suspend fun productSalesSince(from: Long) = sales.productSalesSince(from)
    suspend fun balance() = cash.balance()

    // ---------- Respaldo (Firebase) ----------
    suspend fun exportAll() = mapOf(
        "products" to products.all(),
        "sales" to sales.all(),
        "saleItems" to sales.allItems(),
        "movements" to cash.all(),
        "cuts" to cash.allCuts()
    )

    suspend fun restoreProducts(list: List<Product>) = products.upsertAll(list)
    suspend fun restoreMovements(list: List<CashMovement>) = cash.upsertAll(list)

    suspend fun clearAll() = db.clearAllTables()

    /** Fondo de caja con el que abre el negocio (lo captura el administrador al configurarlo). */
    suspend fun openingCash(amount: Double) {
        if (amount > 0) cash.insert(
            CashMovement(type = MovementType.INCOME, category = "Fondo inicial", description = "Fondo de caja inicial", amount = amount)
        )
    }
}

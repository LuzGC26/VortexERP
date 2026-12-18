package com.vortex.erp.data.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Roles de las cuentas del negocio. */
object Role {
    /** Dueño o encargado: ve y administra todo (finanzas, sueldos, trabajadores, configuración). */
    const val ADMIN = "ADMIN"
    /** Trabajador: vende, maneja inventario, tickets y cortes de caja; no ve finanzas. */
    const val WORKER = "EMPLEADO"
}

/**
 * Cuenta de acceso. La contraseña/PIN nunca se guarda en texto: [secretHash] es
 * PBKDF2 con sal aleatoria (ver security/PasswordHasher).
 */
@Entity(tableName = "users", indices = [Index(value = ["username"], unique = true)])
data class User(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val username: String,
    val displayName: String,
    val secretHash: String,
    val role: String = Role.WORKER,
    val active: Boolean = true,
    val salary: Double = 0.0,
    val failedAttempts: Int = 0,
    val lockedUntil: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val lastLogin: Long = 0
) {
    val isAdmin: Boolean get() = role == Role.ADMIN
}

@Entity(tableName = "products")
data class Product(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val barcode: String = "",
    val category: String = "General",
    val price: Double,
    val cost: Double,
    val stock: Int,
    val minStock: Int = 5,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val stockStatus: StockStatus
        get() = when {
            stock <= 0 -> StockStatus.OUT
            stock <= minStock -> StockStatus.LOW
            stock <= minStock * 2 -> StockStatus.MEDIUM
            else -> StockStatus.OK
        }
    val margin: Double get() = if (price > 0) (price - cost) / price * 100.0 else 0.0
}

enum class StockStatus { OK, MEDIUM, LOW, OUT }

@Entity(tableName = "sales")
data class Sale(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val total: Double,
    val totalCost: Double,
    val profit: Double,
    val itemsCount: Int,
    val paymentMethod: String = "Efectivo",
    val cashReceived: Double = 0.0,
    val change: Double = 0.0,
    val seller: String = "",
    /** Usuario (login) que registró la venta, para filtrar "mis ventas". */
    val sellerUser: String = ""
)

@Entity(
    tableName = "sale_items",
    foreignKeys = [ForeignKey(
        entity = Sale::class,
        parentColumns = ["id"],
        childColumns = ["saleId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("saleId"), Index("productId")]
)
data class SaleItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val saleId: Long,
    val productId: Long,
    val productName: String,
    val quantity: Int,
    val unitPrice: Double,
    val unitCost: Double
) {
    val subtotal: Double get() = quantity * unitPrice
}

object MovementType {
    const val INCOME = "INGRESO"
    const val EXPENSE = "GASTO"
}

@Entity(tableName = "cash_movements", indices = [Index("timestamp")])
data class CashMovement(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val type: String,
    val category: String,
    val description: String,
    val amount: Double,
    val saleId: Long? = null
)

@Entity(tableName = "cash_cuts")
data class CashCut(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val fromTimestamp: Long,
    val salesCount: Int,
    val salesTotal: Double,
    val profitTotal: Double,
    val incomeTotal: Double,
    val expenseTotal: Double,
    val expectedCash: Double,
    val countedCash: Double,
    val difference: Double,
    val user: String
)

data class CategoryTotal(val category: String, val total: Double)
data class DayTotal(val day: String, val total: Double)
data class ProductSales(val productId: Long, val productName: String, val qty: Int, val revenue: Double)

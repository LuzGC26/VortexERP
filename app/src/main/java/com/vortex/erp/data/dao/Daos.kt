package com.vortex.erp.data.dao

import androidx.lifecycle.LiveData
import androidx.room.*
import com.vortex.erp.data.entity.*

@Dao
interface UserDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(user: User): Long

    @Update
    suspend fun update(user: User)

    @Query("SELECT * FROM users WHERE username = :username COLLATE NOCASE LIMIT 1")
    suspend fun findByUsername(username: String): User?

    @Query("SELECT COUNT(*) FROM users")
    suspend fun count(): Int

    @Query("SELECT * FROM users ORDER BY role, displayName COLLATE NOCASE")
    suspend fun all(): List<User>

    @Query("SELECT * FROM users WHERE id = :id")
    suspend fun byId(id: Long): User?

    @Query("SELECT COUNT(*) FROM users WHERE role = 'ADMIN' AND active = 1")
    suspend fun activeAdmins(): Int

    @Delete
    suspend fun delete(user: User)
}

@Dao
interface ProductDao {
    @Query("SELECT * FROM products ORDER BY name COLLATE NOCASE")
    fun observeAll(): LiveData<List<Product>>

    @Query("SELECT * FROM products ORDER BY name COLLATE NOCASE")
    suspend fun all(): List<Product>

    @Query("SELECT * FROM products WHERE id = :id")
    suspend fun byId(id: Long): Product?

    @Query("SELECT * FROM products WHERE barcode = :code LIMIT 1")
    suspend fun byBarcode(code: String): Product?

    @Query("SELECT * FROM products WHERE stock <= minStock ORDER BY stock")
    fun observeLowStock(): LiveData<List<Product>>

    @Insert
    suspend fun insert(product: Product): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(products: List<Product>)

    @Update
    suspend fun update(product: Product)

    @Delete
    suspend fun delete(product: Product)

    @Query("UPDATE products SET stock = stock - :qty, updatedAt = :now WHERE id = :id")
    suspend fun decreaseStock(id: Long, qty: Int, now: Long = System.currentTimeMillis())

    @Query("SELECT COUNT(*) FROM products")
    suspend fun count(): Int
}

@Dao
interface SaleDao {
    @Insert
    suspend fun insertSale(sale: Sale): Long

    @Insert
    suspend fun insertItems(items: List<SaleItem>)

    @Insert
    suspend fun insertSaleRaw(sales: List<Sale>)

    @Query("SELECT * FROM sales ORDER BY timestamp DESC")
    fun observeAll(): LiveData<List<Sale>>

    @Query("SELECT * FROM sales ORDER BY timestamp DESC")
    suspend fun all(): List<Sale>

    @Query("SELECT * FROM sale_items")
    suspend fun allItems(): List<SaleItem>

    @Query("SELECT * FROM sales WHERE id = :id")
    suspend fun byId(id: Long): Sale?

    @Query("SELECT * FROM sale_items WHERE saleId = :saleId")
    suspend fun itemsFor(saleId: Long): List<SaleItem>

    @Query("SELECT * FROM sales WHERE timestamp >= :from ORDER BY timestamp DESC")
    suspend fun since(from: Long): List<Sale>

    @Query("SELECT * FROM sales WHERE timestamp >= :from ORDER BY timestamp DESC")
    fun observeSince(from: Long): LiveData<List<Sale>>

    @Query("""SELECT si.productId AS productId, si.productName AS productName,
              SUM(si.quantity) AS qty, SUM(si.quantity * si.unitPrice) AS revenue
              FROM sale_items si INNER JOIN sales s ON s.id = si.saleId
              WHERE s.timestamp >= :from GROUP BY si.productId ORDER BY qty DESC""")
    suspend fun productSalesSince(from: Long): List<ProductSales>
}

@Dao
interface CashDao {
    @Insert
    suspend fun insert(m: CashMovement): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<CashMovement>)

    @Update
    suspend fun update(m: CashMovement)

    @Delete
    suspend fun delete(m: CashMovement)

    @Query("SELECT * FROM cash_movements ORDER BY timestamp DESC")
    fun observeAll(): LiveData<List<CashMovement>>

    @Query("SELECT * FROM cash_movements ORDER BY timestamp DESC")
    suspend fun all(): List<CashMovement>

    @Query("SELECT * FROM cash_movements WHERE timestamp >= :from ORDER BY timestamp DESC")
    suspend fun since(from: Long): List<CashMovement>

    @Query("SELECT COALESCE(SUM(CASE WHEN type = 'INGRESO' THEN amount ELSE -amount END), 0) FROM cash_movements")
    fun observeBalance(): LiveData<Double>

    @Query("SELECT COALESCE(SUM(CASE WHEN type = 'INGRESO' THEN amount ELSE -amount END), 0) FROM cash_movements")
    suspend fun balance(): Double

    @Query("""SELECT category, SUM(amount) AS total FROM cash_movements
              WHERE type = 'GASTO' AND timestamp >= :from GROUP BY category ORDER BY total DESC""")
    suspend fun expensesByCategory(from: Long): List<CategoryTotal>

    @Insert
    suspend fun insertCut(cut: CashCut): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCuts(list: List<CashCut>)

    @Query("SELECT * FROM cash_cuts ORDER BY timestamp DESC")
    fun observeCuts(): LiveData<List<CashCut>>

    @Query("SELECT * FROM cash_cuts ORDER BY timestamp DESC")
    suspend fun allCuts(): List<CashCut>

    @Query("SELECT * FROM cash_cuts ORDER BY timestamp DESC LIMIT 1")
    suspend fun lastCut(): CashCut?
}

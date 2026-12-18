package com.vortex.erp.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.vortex.erp.data.dao.CashDao
import com.vortex.erp.data.dao.ProductDao
import com.vortex.erp.data.dao.SaleDao
import com.vortex.erp.data.dao.UserDao
import com.vortex.erp.data.entity.*

@Database(
    entities = [User::class, Product::class, Sale::class, SaleItem::class, CashMovement::class, CashCut::class],
    version = 2,
    exportSchema = true
)
abstract class VortexDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun productDao(): ProductDao
    abstract fun saleDao(): SaleDao
    abstract fun cashDao(): CashDao

    companion object {
        @Volatile private var INSTANCE: VortexDatabase? = null

        fun get(context: Context): VortexDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext, VortexDatabase::class.java, "vortex_erp.db"
            ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
        }

        /** Solo para pruebas: cierra la base para que cada prueba use una conexión nueva. */
        fun resetForTests() = synchronized(this) { INSTANCE?.close(); INSTANCE = null }
    }
}

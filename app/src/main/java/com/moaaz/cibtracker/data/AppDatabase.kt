package com.moaaz.cibtracker.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions WHERE isDeleted = 0 ORDER BY timestampMillis DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE isDeleted = 0")
    suspend fun getAllActive(): List<TransactionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(tx: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(txs: List<TransactionEntity>): List<Long>

    @Query("UPDATE transactions SET category = :newCategory WHERE id = :id")
    suspend fun updateCategoryById(id: Long, newCategory: String)

    @Query("UPDATE transactions SET category = :newCategory WHERE UPPER(merchant) LIKE '%' || :keyword || '%'")
    suspend fun updateCategoryByMerchantKeyword(keyword: String, newCategory: String)

    // Soft-delete so SMS Inbox Sync never re-imports a transaction the user intentionally deleted
    @Query("UPDATE transactions SET isDeleted = 1 WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface MerchantRuleDao {
    @Query("SELECT * FROM merchant_rules")
    suspend fun getAll(): List<MerchantRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: MerchantRuleEntity)
}

@Dao
interface EppPlanDao {
    @Query("SELECT * FROM epp_plans ORDER BY startDateMillis DESC")
    fun observeAll(): Flow<List<EppPlanEntity>>

    @Query("SELECT * FROM epp_plans ORDER BY startDateMillis DESC")
    suspend fun getAll(): List<EppPlanEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(plans: List<EppPlanEntity>)

    @Query("DELETE FROM epp_plans")
    suspend fun clearAll()
}

@Database(
    entities = [TransactionEntity::class, MerchantRuleEntity::class, EppPlanEntity::class],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun eppPlanDao(): EppPlanDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "cib_card_tracker.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

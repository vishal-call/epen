package com.epen.tracker.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        TransactionEntity::class,
        PayeeRuleEntity::class,
        SplitLinkEntity::class,
        RecurringPatternEntity::class,
        UserAccountEntity::class,
        CategoryEntity::class,
        EmiReminderEntity::class
    ],
    version = 2,
    exportSchema = true
)
@TypeConverters(EpenTypeConverters::class)
abstract class EpenDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun payeeRuleDao(): PayeeRuleDao
    abstract fun categoryDao(): CategoryDao
    abstract fun userAccountDao(): UserAccountDao
    abstract fun splitLinkDao(): SplitLinkDao
    abstract fun recurringPatternDao(): RecurringPatternDao
    abstract fun emiReminderDao(): EmiReminderDao

    companion object {
        private const val DB_NAME = "epen_encrypted.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS emi_reminders (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        type TEXT NOT NULL,
                        amountPaise INTEGER NOT NULL,
                        dueDayOfMonth INTEGER NOT NULL,
                        lastPaidYearMonth TEXT,
                        snoozedUntilMillis INTEGER NOT NULL DEFAULT 0,
                        createdAtMillis INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
            }
        }

        fun create(context: Context): EpenDatabase {
            System.loadLibrary("sqlcipher")
            val passphrase = DatabaseKeyManager.getOrCreatePassphrase(context)
            val factory = SupportOpenHelperFactory(passphrase)

            lateinit var db: EpenDatabase
            db = Room.databaseBuilder(context.applicationContext, EpenDatabase::class.java, DB_NAME)
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_1_2)
                .addCallback(object : Callback() {
                    override fun onCreate(sqlDb: SupportSQLiteDatabase) {
                        super.onCreate(sqlDb)
                        CoroutineScope(Dispatchers.IO).launch {
                            db.categoryDao().insertAll(defaultCategories())
                        }
                    }
                })
                .build()
            return db
        }

        fun defaultCategories(): List<CategoryEntity> = listOf(
            CategoryEntity("food", "Food & Tea", "restaurant", 0xFFE65100),
            CategoryEntity("groceries", "Groceries", "shopping_cart", 0xFF2E7D32),
            CategoryEntity("travel", "Travel & Fuel", "directions_car", 0xFF1565C0),
            CategoryEntity("shopping", "Shopping", "shopping_bag", 0xFF6A1B9A),
            CategoryEntity("bills", "Bills & Rent", "receipt_long", 0xFF00838F),
            CategoryEntity("health", "Health", "medical_services", 0xFFC62828),
            CategoryEntity("entertainment", "Entertainment", "movie", 0xFFAD1457),
            CategoryEntity("other", "Other", "category", 0xFF455A64)
        )
    }
}

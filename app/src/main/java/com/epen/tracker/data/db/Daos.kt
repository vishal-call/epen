package com.epen.tracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.TypeConverter
import androidx.room.Update
import com.epen.tracker.domain.Cadence
import com.epen.tracker.domain.InstrumentType
import com.epen.tracker.domain.SplitStatus
import com.epen.tracker.domain.TransactionStatus
import com.epen.tracker.domain.TransactionType
import kotlinx.coroutines.flow.Flow

class EpenTypeConverters {
    @TypeConverter fun fromTxType(v: TransactionType): String = v.name
    @TypeConverter fun toTxType(v: String): TransactionType = TransactionType.valueOf(v)

    @TypeConverter fun fromInstrument(v: InstrumentType): String = v.name
    @TypeConverter fun toInstrument(v: String): InstrumentType = InstrumentType.valueOf(v)

    @TypeConverter fun fromStatus(v: TransactionStatus): String = v.name
    @TypeConverter fun toStatus(v: String): TransactionStatus = TransactionStatus.valueOf(v)

    @TypeConverter fun fromSplitStatus(v: SplitStatus): String = v.name
    @TypeConverter fun toSplitStatus(v: String): SplitStatus = SplitStatus.valueOf(v)

    @TypeConverter fun fromCadence(v: Cadence): String = v.name
    @TypeConverter fun toCadence(v: String): Cadence = Cadence.valueOf(v)
}

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: TransactionEntity): Long

    @Update
    suspend fun update(entity: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE upiRefId = :upiRefId LIMIT 1")
    suspend fun getByUpiRefId(upiRefId: String): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE amountPaise = :amountPaise
          AND type = :type
          AND timestampMillis BETWEEN :minTs AND :maxTs
        ORDER BY ABS(timestampMillis - :targetTs) ASC
        LIMIT 1
        """
    )
    suspend fun findFuzzyMatch(
        amountPaise: Long,
        type: TransactionType,
        minTs: Long,
        maxTs: Long,
        targetTs: Long
    ): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = 'DEBIT'
          AND amountPaise = :amountPaise
          AND timestampMillis >= :sinceMillis
        ORDER BY timestampMillis DESC
        LIMIT 1
        """
    )
    suspend fun findRecentDebitForReversal(amountPaise: Long, sinceMillis: Long): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = 'DEBIT'
          AND amountPaise > :creditAmountPaise
          AND timestampMillis >= :sinceMillis
        ORDER BY timestampMillis DESC
        LIMIT 5
        """
    )
    suspend fun findRecentLargerDebits(creditAmountPaise: Long, sinceMillis: Long): List<TransactionEntity>

    @Query("UPDATE transactions SET categoryId = :categoryId, status = :status WHERE id = :txId")
    suspend fun updateCategory(txId: Long, categoryId: String, status: TransactionStatus)

    @Query(
        """
        UPDATE transactions
        SET categoryId = :categoryId, status = 'CONFIRMED'
        WHERE status = 'NEEDS_REVIEW'
          AND ((:normalizedPayee IS NOT NULL AND normalizedPayee = :normalizedPayee)
               OR (:normalizedPayee IS NULL AND :rawPayee IS NOT NULL AND LOWER(COALESCE(rawPayee, '')) = LOWER(:rawPayee)))
        """
    )
    suspend fun confirmSimilarPending(normalizedPayee: String?, rawPayee: String?, categoryId: String)

    @Query("UPDATE transactions SET rawPayee = :payee, categoryId = :categoryId, status = :status WHERE id = :txId")
    suspend fun updatePayeeAndCategory(txId: Long, payee: String, categoryId: String, status: TransactionStatus)

    @Query("UPDATE transactions SET type = :type, status = :status WHERE id = :txId")
    suspend fun updateType(txId: Long, type: TransactionType, status: TransactionStatus)

    @Query("UPDATE transactions SET netAmountPaise = :netAmountPaise WHERE id = :txId")
    suspend fun updateNetAmount(txId: Long, netAmountPaise: Long)

    @Query("DELETE FROM transactions WHERE id = :txId")
    suspend fun deleteById(txId: Long)

    @Query("SELECT * FROM transactions ORDER BY timestampMillis DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE (:query = ''
           OR LOWER(COALESCE(rawPayee, '')) LIKE '%' || LOWER(:query) || '%'
           OR LOWER(COALESCE(vpa, '')) LIKE '%' || LOWER(:query) || '%'
           OR LOWER(COALESCE(categoryId, '')) LIKE '%' || LOWER(:query) || '%'
           OR LOWER(sourceApp) LIKE '%' || LOWER(:query) || '%'
           OR CAST(amountPaise / 100 AS TEXT) LIKE '%' || :query || '%')
        ORDER BY timestampMillis DESC
        LIMIT :limit
        """
    )
    fun observeFiltered(query: String, limit: Int = 200): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY timestampMillis DESC")
    suspend fun getAllTransactions(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE type = 'DEBIT' AND timestampMillis >= :sinceMillis ORDER BY timestampMillis ASC")
    suspend fun getDebitsSince(sinceMillis: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE status = 'NEEDS_REVIEW' ORDER BY timestampMillis DESC")
    fun observeNeedsReview(): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT COALESCE(SUM(netAmountPaise), 0) FROM transactions
        WHERE type = 'DEBIT' AND timestampMillis >= :sinceMillis
        """
    )
    fun observeSpendSince(sinceMillis: Long): Flow<Long>

    @Query(
        """
        SELECT COALESCE(SUM(netAmountPaise), 0) FROM transactions
        WHERE type = 'DEBIT' AND timestampMillis >= :startMillis AND timestampMillis < :endMillis
        """
    )
    fun observeSpendBetween(startMillis: Long, endMillis: Long): Flow<Long>

    @Query(
        """
        SELECT COALESCE(NULLIF(TRIM(rawPayee), ''), NULLIF(TRIM(vpa), ''), sourceApp) AS merchantName,
               COUNT(*) AS txCount,
               COALESCE(SUM(netAmountPaise), 0) AS totalPaise
        FROM transactions
        WHERE type = 'DEBIT' AND timestampMillis >= :sinceMillis
        GROUP BY COALESCE(NULLIF(TRIM(rawPayee), ''), NULLIF(TRIM(vpa), ''), sourceApp)
        ORDER BY totalPaise DESC
        LIMIT :limit
        """
    )
    fun observeTopMerchantsSince(sinceMillis: Long, limit: Int = 5): Flow<List<MerchantSpendRow>>

    @Query(
        """
        SELECT timestampMillis, netAmountPaise FROM transactions
        WHERE type = 'DEBIT' AND timestampMillis >= :sinceMillis
        """
    )
    fun observeDebitAmountsSince(sinceMillis: Long): Flow<List<TimestampAmountRow>>

    @Query(
        """
        SELECT COALESCE(SUM(netAmountPaise), 0) FROM transactions
        WHERE type = 'DEBIT'
          AND instrumentType = 'RUPAY_CREDIT_CARD'
          AND timestampMillis >= :sinceMillis
        """
    )
    fun observeRuPayCcSpendSince(sinceMillis: Long): Flow<Long>

    @Query(
        """
        SELECT COALESCE(categoryId, 'other') AS categoryId, COALESCE(SUM(netAmountPaise), 0) AS totalPaise
        FROM transactions
        WHERE type = 'DEBIT' AND timestampMillis >= :sinceMillis
        GROUP BY COALESCE(categoryId, 'other')
        ORDER BY totalPaise DESC
        """
    )
    fun observeCategorySpendSince(sinceMillis: Long): Flow<List<CategorySpendRow>>
}

data class CategorySpendRow(
    val categoryId: String,
    val totalPaise: Long
)

data class MerchantSpendRow(
    val merchantName: String,
    val txCount: Int,
    val totalPaise: Long
)

data class TimestampAmountRow(
    val timestampMillis: Long,
    val netAmountPaise: Long
)

@Dao
interface PayeeRuleDao {
    @Query("SELECT * FROM payee_rules WHERE normalizedKey = :key LIMIT 1")
    suspend fun getByKey(key: String): PayeeRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: PayeeRuleEntity)

    @Query("UPDATE payee_rules SET hitCount = hitCount + 1, lastUsedMillis = :now WHERE normalizedKey = :key")
    suspend fun recordHit(key: String, now: Long = System.currentTimeMillis())

    @Query("SELECT * FROM payee_rules ORDER BY hitCount DESC")
    fun observeAll(): Flow<List<PayeeRuleEntity>>

    @Query("UPDATE payee_rules SET autoSkipPopup = :autoSkip WHERE normalizedKey = :key")
    suspend fun updateAutoSkip(key: String, autoSkip: Boolean)

    @Query("DELETE FROM payee_rules WHERE normalizedKey = :key")
    suspend fun deleteByKey(key: String)
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY isDefault DESC, name ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories")
    suspend fun getAll(): List<CategoryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(categories: List<CategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(category: CategoryEntity)
}

@Dao
interface UserAccountDao {
    @Query("SELECT * FROM user_accounts")
    suspend fun getAll(): List<UserAccountEntity>

    @Query("SELECT * FROM user_accounts")
    fun observeAll(): Flow<List<UserAccountEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: UserAccountEntity): Long

    @Query("DELETE FROM user_accounts WHERE id = :id")
    suspend fun deleteById(id: Long)
}

data class SplitSuggestionRow(
    val linkId: Long,
    val parentDebitId: Long,
    val creditTxId: Long,
    val linkedAmountPaise: Long,
    val parentPayee: String?,
    val parentAmountPaise: Long,
    val parentNetAmountPaise: Long,
    val creditPayee: String?
)

@Dao
interface SplitLinkDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(link: SplitLinkEntity): Long

    @Query("SELECT * FROM split_links WHERE status = 'SUGGESTED' ORDER BY createdAtMillis DESC")
    fun observeSuggested(): Flow<List<SplitLinkEntity>>

    @Query(
        """
        SELECT s.id AS linkId,
               s.parentDebitId AS parentDebitId,
               s.creditTxId AS creditTxId,
               s.linkedAmountPaise AS linkedAmountPaise,
               p.rawPayee AS parentPayee,
               p.amountPaise AS parentAmountPaise,
               p.netAmountPaise AS parentNetAmountPaise,
               c.rawPayee AS creditPayee
        FROM split_links s
        INNER JOIN transactions p ON p.id = s.parentDebitId
        INNER JOIN transactions c ON c.id = s.creditTxId
        WHERE s.status = 'SUGGESTED'
        ORDER BY s.createdAtMillis DESC
        """
    )
    fun observeSuggestedDetails(): Flow<List<SplitSuggestionRow>>

    @Query("UPDATE split_links SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: SplitStatus)

    @Query("SELECT * FROM split_links WHERE creditTxId = :creditTxId AND status = 'CONFIRMED'")
    suspend fun findConfirmedByCreditTxId(creditTxId: Long): List<SplitLinkEntity>
}

@Dao
interface RecurringPatternDao {
    @Query("SELECT * FROM recurring_patterns ORDER BY expectedDayOfMonth ASC")
    fun observeAll(): Flow<List<RecurringPatternEntity>>

    @Query("SELECT * FROM recurring_patterns ORDER BY expectedDayOfMonth ASC")
    suspend fun getAll(): List<RecurringPatternEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(pattern: RecurringPatternEntity): Long

    @Query("DELETE FROM recurring_patterns")
    suspend fun clearAll()
}

@Dao
interface EmiReminderDao {
    @Query("SELECT * FROM emi_reminders ORDER BY dueDayOfMonth ASC")
    fun observeAll(): Flow<List<EmiReminderEntity>>

    @Query("SELECT * FROM emi_reminders ORDER BY dueDayOfMonth ASC")
    suspend fun getAll(): List<EmiReminderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(reminder: EmiReminderEntity): Long

    @Query("UPDATE emi_reminders SET lastPaidYearMonth = :yearMonth, snoozedUntilMillis = 0 WHERE id = :id")
    suspend fun markPaid(id: Long, yearMonth: String)

    @Query("UPDATE emi_reminders SET snoozedUntilMillis = :untilMillis WHERE id = :id")
    suspend fun snooze(id: Long, untilMillis: Long)

    @Query("DELETE FROM emi_reminders WHERE id = :id")
    suspend fun deleteById(id: Long)
}

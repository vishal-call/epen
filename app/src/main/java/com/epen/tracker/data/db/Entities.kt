package com.epen.tracker.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.epen.tracker.domain.Cadence
import com.epen.tracker.domain.InstrumentType
import com.epen.tracker.domain.SplitStatus
import com.epen.tracker.domain.TransactionStatus
import com.epen.tracker.domain.TransactionType

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["upiRefId"], unique = true),
        Index(value = ["timestampMillis"]),
        Index(value = ["status"]),
        Index(value = ["normalizedPayee"])
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val upiRefId: String? = null,
    val amountPaise: Long,
    val netAmountPaise: Long,
    val type: TransactionType,
    val sourceApp: String,
    val bankAccountLast4: String? = null,
    val bankName: String? = null,
    val instrumentType: InstrumentType = InstrumentType.UNKNOWN,
    val balanceAfterPaise: Long? = null,
    val rawPayee: String? = null,
    val normalizedPayee: String? = null,
    val vpa: String? = null,
    val categoryId: String? = null,
    val timestampMillis: Long,
    val status: TransactionStatus = TransactionStatus.NEEDS_REVIEW
)

@Entity(tableName = "payee_rules")
data class PayeeRuleEntity(
    @PrimaryKey val normalizedKey: String,
    val displayName: String,
    val defaultCategoryId: String,
    val autoSkipPopup: Boolean = true,
    val hitCount: Int = 1,
    val lastUsedMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "split_links",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["parentDebitId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["creditTxId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("parentDebitId"), Index("creditTxId")]
)
data class SplitLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val parentDebitId: Long,
    val creditTxId: Long,
    val linkedAmountPaise: Long,
    val status: SplitStatus = SplitStatus.SUGGESTED,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "recurring_patterns")
data class RecurringPatternEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val normalizedPayee: String,
    val categoryId: String,
    val expectedDayOfMonth: Int,
    val avgAmountPaise: Long,
    val cadence: Cadence = Cadence.MONTHLY,
    val lastSeenMillis: Long
)

@Entity(
    tableName = "user_accounts",
    indices = [Index(value = ["accountLast4"]), Index(value = ["vpa"])]
)
data class UserAccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val bankName: String,
    val accountLast4: String? = null,
    val vpa: String? = null,
    val instrumentType: InstrumentType = InstrumentType.SAVINGS_ACCOUNT
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val iconKey: String,
    val colorHex: Long,
    val isDefault: Boolean = true
)

@Entity(tableName = "emi_reminders")
data class EmiReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String, // "Person", "App EMI", "Bill"
    val amountPaise: Long,
    val dueDayOfMonth: Int,
    val lastPaidYearMonth: String? = null,
    val snoozedUntilMillis: Long = 0L,
    val createdAtMillis: Long = System.currentTimeMillis()
)

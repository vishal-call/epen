package com.epen.tracker.pipeline

import com.epen.tracker.data.db.RecurringPatternDao
import com.epen.tracker.data.db.RecurringPatternEntity
import com.epen.tracker.data.db.TransactionDao
import com.epen.tracker.data.db.TransactionEntity
import com.epen.tracker.domain.Cadence
import java.util.Calendar
import kotlin.math.abs

/**
 * Detects recurring EMIs, rent, OTT subscriptions, and utility cycles from local debit history.
 */
class RecurringPatternDetector(
    private val transactionDao: TransactionDao,
    private val recurringPatternDao: RecurringPatternDao
) {
    companion object {
        private const val LOOKBACK_DAYS = 120L
        private const val MS_PER_DAY = 24L * 60 * 60 * 1000
    }

    suspend fun scanAndUpdate(): Int {
        val since = System.currentTimeMillis() - LOOKBACK_DAYS * MS_PER_DAY
        val debits = transactionDao.getDebitsSince(since)
        val detected = detectPatterns(debits)
        val existing = recurringPatternDao.getAll()
        val same = existing.size == detected.size && existing.zip(detected).all { (a, b) ->
            a.normalizedPayee == b.normalizedPayee &&
                a.categoryId == b.categoryId &&
                a.expectedDayOfMonth == b.expectedDayOfMonth &&
                a.avgAmountPaise == b.avgAmountPaise &&
                a.cadence == b.cadence
        }
        if (!same) {
            recurringPatternDao.clearAll()
            detected.forEach { recurringPatternDao.upsert(it) }
        }
        return detected.size
    }

    fun detectPatterns(debits: List<TransactionEntity>): List<RecurringPatternEntity> {
        val grouped = debits
            .filter { !it.normalizedPayee.isNullOrBlank() || !it.rawPayee.isNullOrBlank() }
            .groupBy { it.normalizedPayee ?: it.rawPayee!!.lowercase() }

        val patterns = mutableListOf<RecurringPatternEntity>()
        for ((key, txs) in grouped) {
            if (txs.size < 2) continue
            val sorted = txs.sortedBy { it.timestampMillis }
            val intervalsDays = sorted.zipWithNext { a, b ->
                ((b.timestampMillis - a.timestampMillis) / MS_PER_DAY).toInt()
            }
            val avgInterval = intervalsDays.average()
            val cadence = when {
                avgInterval in 24.0..36.0 -> Cadence.MONTHLY
                avgInterval in 6.0..8.5 -> Cadence.WEEKLY
                else -> continue
            }

            val avgAmount = sorted.map { it.amountPaise }.average().toLong().coerceAtLeast(1L)
            val amountsConsistent = sorted.all {
                abs(it.amountPaise - avgAmount).toDouble() / avgAmount.toDouble() <= 0.15
            }
            if (!amountsConsistent) continue

            val lastTx = sorted.last()
            val cal = Calendar.getInstance().apply { timeInMillis = lastTx.timestampMillis }
            patterns.add(
                RecurringPatternEntity(
                    normalizedPayee = lastTx.rawPayee ?: key,
                    categoryId = lastTx.categoryId ?: "bills",
                    expectedDayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
                    avgAmountPaise = avgAmount,
                    cadence = cadence,
                    lastSeenMillis = lastTx.timestampMillis
                )
            )
        }
        return patterns.sortedBy { it.expectedDayOfMonth }
    }
}

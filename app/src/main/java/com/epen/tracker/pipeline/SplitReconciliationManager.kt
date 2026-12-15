package com.epen.tracker.pipeline

import androidx.room.withTransaction
import com.epen.tracker.data.db.EpenDatabase
import com.epen.tracker.data.db.SplitLinkDao
import com.epen.tracker.data.db.SplitSuggestionRow
import com.epen.tracker.data.db.TransactionDao
import com.epen.tracker.domain.SplitStatus
import com.epen.tracker.domain.TransactionStatus
import com.epen.tracker.domain.TransactionType

/**
 * Handles Net-Expense Split linking:
 * Adjusts parent debit's [netAmountPaise] while preserving raw [amountPaise] for auditability.
 */
class SplitReconciliationManager(
    private val transactionDao: TransactionDao,
    private val splitLinkDao: SplitLinkDao,
    private val database: EpenDatabase? = null
) {
    suspend fun confirmSplit(suggestion: SplitSuggestionRow) {
        val block: suspend () -> Unit = {
            val updatedNet = computeNetAmountAfterSplit(
                currentNetPaise = suggestion.parentNetAmountPaise,
                linkedCreditPaise = suggestion.linkedAmountPaise
            )
            transactionDao.updateNetAmount(suggestion.parentDebitId, updatedNet)
            // Mark the incoming peer credit as SELF_TRANSFER so it doesn't count as income
            transactionDao.updateType(
                txId = suggestion.creditTxId,
                type = TransactionType.SELF_TRANSFER,
                status = TransactionStatus.CONFIRMED
            )
            splitLinkDao.updateStatus(suggestion.linkId, SplitStatus.CONFIRMED)
        }
        if (database != null) {
            database.withTransaction { block() }
        } else {
            block()
        }
    }

    suspend fun dismissSplit(linkId: Long) {
        splitLinkDao.updateStatus(linkId, SplitStatus.DISMISSED)
    }

    companion object {
        fun computeNetAmountAfterSplit(currentNetPaise: Long, linkedCreditPaise: Long): Long =
            (currentNetPaise - linkedCreditPaise).coerceAtLeast(0L)
    }
}

package com.epen.tracker.pipeline

import com.epen.tracker.capture.ParserRegistry
import com.epen.tracker.data.db.PayeeRuleDao
import com.epen.tracker.data.db.TransactionDao
import com.epen.tracker.data.db.UserAccountDao
import com.epen.tracker.domain.TransactionSignal
import com.epen.tracker.domain.TransactionStatus
import com.epen.tracker.domain.TransactionType

sealed class CascadeOutcome {
    data class AutoResolved(
        val resolvedType: TransactionType,
        val categoryId: String?,
        val reversedDebitId: Long? = null
    ) : CascadeOutcome()

    data class NeedsOverlay(
        val hintCategoryId: String? = null,
        val isContactPayee: Boolean = false
    ) : CascadeOutcome()
}

/**
 * Deterministic local resolver (90/10/0):
 * 1. Self-Transfer Check
 * 2. Reversal / Failed Check (24h window)
 * 3. Exact Entity Memory (payee_rules)
 * 4. Local Keyword & Contacts Engine
 * 5. Cache Miss -> Adaptive Micro-UI
 */
class LocalIntelligenceCascade(
    private val transactionDao: TransactionDao,
    private val payeeRuleDao: PayeeRuleDao,
    private val userAccountDao: UserAccountDao,
    private val parserRegistry: ParserRegistry,
    private val contactsLookup: ContactsLookup
) {
    companion object {
        private const val REVERSAL_WINDOW_MS = 24L * 60 * 60 * 1000
    }

    suspend fun resolve(signal: TransactionSignal, normalizedKey: String?): CascadeOutcome {
        // 1. Self-Transfer Check
        val accounts = userAccountDao.getAll()
        val lowerVpa = signal.vpa?.lowercase()
        val lowerPayee = signal.rawPayee?.lowercase()
        val isSelfTransfer = accounts.any { acc ->
            val vpaMatch = !acc.vpa.isNullOrBlank() &&
                (lowerVpa == acc.vpa.lowercase() || lowerPayee?.contains(acc.vpa.lowercase()) == true)
            val ccBillMatch = signal.rawText.contains("credit card bill", ignoreCase = true) &&
                acc.accountLast4 != null && signal.rawText.contains(acc.accountLast4)
            val ownAccountTransferMatch = acc.accountLast4 != null &&
                signal.bankAccountLast4 != acc.accountLast4 &&
                signal.rawText.contains(acc.accountLast4) &&
                (signal.rawText.contains("transfer", ignoreCase = true) ||
                    signal.rawText.contains("self", ignoreCase = true) ||
                    lowerPayee == "self")
            vpaMatch || ccBillMatch || ownAccountTransferMatch
        } || lowerPayee == "self"
        if (isSelfTransfer) {
            return CascadeOutcome.AutoResolved(
                resolvedType = TransactionType.SELF_TRANSFER,
                categoryId = null
            )
        }

        // 2. Reversal / Failed Transaction Check
        if (signal.type == TransactionType.CREDIT) {
            val isRefundText = signal.rawText.contains("refund", ignoreCase = true) ||
                signal.rawText.contains("revers", ignoreCase = true)
            val matchingDebit = signal.upiRefId?.let { transactionDao.getByUpiRefId(it) }
                ?: if (isRefundText) {
                    transactionDao.findRecentDebitForReversal(
                        amountPaise = signal.amountPaise,
                        sinceMillis = signal.timestampMillis - REVERSAL_WINDOW_MS
                    )
                } else null

            if (matchingDebit != null && matchingDebit.type == TransactionType.DEBIT) {
                transactionDao.updateType(
                    txId = matchingDebit.id,
                    type = TransactionType.REVERSED,
                    status = TransactionStatus.CONFIRMED
                )
                return CascadeOutcome.AutoResolved(
                    resolvedType = TransactionType.REVERSED,
                    categoryId = matchingDebit.categoryId,
                    reversedDebitId = matchingDebit.id
                )
            }
        }

        // 3. Exact Entity Memory (payee_rules)
        if (normalizedKey != null) {
            val rule = payeeRuleDao.getByKey(normalizedKey)
            if (rule != null) {
                payeeRuleDao.recordHit(normalizedKey, signal.timestampMillis)
                if (rule.autoSkipPopup) {
                    return CascadeOutcome.AutoResolved(
                        resolvedType = signal.type,
                        categoryId = rule.defaultCategoryId
                    )
                }
                return CascadeOutcome.NeedsOverlay(hintCategoryId = rule.defaultCategoryId)
            }
        }

        // 4. Local Keyword & Contacts Engine
        val searchSurface = listOfNotNull(signal.rawPayee, signal.vpa).joinToString(" ").lowercase()
        val keywordCategory = parserRegistry.getMerchantKeywords().entries
            .firstOrNull { (keyword, _) -> searchSurface.contains(keyword.lowercase()) }
            ?.value

        if (keywordCategory != null) {
            return CascadeOutcome.AutoResolved(
                resolvedType = signal.type,
                categoryId = keywordCategory
            )
        }

        val isContact = contactsLookup.isSavedContact(signal.rawPayee)
        return CascadeOutcome.NeedsOverlay(
            hintCategoryId = if (isContact) "other" else null,
            isContactPayee = isContact
        )
    }
}

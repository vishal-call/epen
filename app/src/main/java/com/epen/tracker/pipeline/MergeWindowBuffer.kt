package com.epen.tracker.pipeline

import com.epen.tracker.data.db.CategoryDao
import com.epen.tracker.data.db.CategoryEntity
import com.epen.tracker.data.db.PayeeRuleDao
import com.epen.tracker.data.db.PayeeRuleEntity
import com.epen.tracker.data.db.SplitLinkDao
import com.epen.tracker.data.db.SplitLinkEntity
import com.epen.tracker.data.db.TransactionDao
import com.epen.tracker.data.db.TransactionEntity
import com.epen.tracker.domain.SignalChannel
import com.epen.tracker.domain.SplitStatus
import com.epen.tracker.domain.TransactionSignal
import com.epen.tracker.domain.TransactionStatus
import com.epen.tracker.domain.TransactionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class OverlayRequest(
    val transactionId: Long,
    val signal: TransactionSignal,
    val normalizedKey: String?,
    val displayPayee: String,
    val rankedCategories: List<CategoryEntity>
)

/**
 * 3-to-5 second real-time reconciliation engine.
 * - UPI Notifications trigger immediate cascade + <300ms overlay on cache miss.
 * - Bank SMS arrives 1-4s later and enriches the existing record in-place without duplicating.
 * - Standalone SMS (e.g. if notification was dropped) creates a record after the debounce window.
 */
class MergeWindowBuffer(
    private val transactionDao: TransactionDao,
    private val payeeRuleDao: PayeeRuleDao,
    private val categoryDao: CategoryDao,
    private val splitLinkDao: SplitLinkDao,
    private val cascade: LocalIntelligenceCascade,
    private val emiReminderManager: EmiReminderManager? = null,
    private val contactsLookup: ContactsLookup? = null,
    private val onShowOverlay: (OverlayRequest) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private data class PendingSms(
        val signal: TransactionSignal,
        val receivedAt: Long
    )

    private val pendingSmsList = mutableListOf<PendingSms>()

    companion object {
        private const val MERGE_WINDOW_MS = 4500L
        private const val FUZZY_MATCH_WINDOW_MS = 15_000L
        private const val SPLIT_LOOKBACK_MS = 48L * 60 * 60 * 1000
    }

    fun submit(signal: TransactionSignal, showOverlay: Boolean = true) {
        scope.launch {
            submitAndAwait(signal, showOverlay)
        }
    }

    suspend fun submitAndAwait(signal: TransactionSignal, showOverlay: Boolean = true) {
        when (signal.channel) {
            SignalChannel.UPI_NOTIFICATION, SignalChannel.SCREEN_READER -> handleNotification(signal, showOverlay)
            SignalChannel.BANK_SMS -> handleSms(signal, showOverlay)
        }
    }

    private suspend fun handleNotification(signal: TransactionSignal, showOverlay: Boolean) {
        val normalizedKey = PayeeNormalizer.stableKey(signal.rawPayee, signal.vpa)
        val displayPayee = signal.rawPayee?.takeIf { it.isNotBlank() }
            ?: signal.vpa
            ?: "Unknown Payee"

        val txId = mutex.withLock {
            // Guard against duplicate notification / screen-reader updates from the same UPI app
            val existing = findExisting(signal)
            if (existing != null) {
                if ((existing.upiRefId == null && signal.upiRefId != null) ||
                    (existing.rawPayee.isNullOrBlank() && !signal.rawPayee.isNullOrBlank())
                ) {
                    transactionDao.update(
                        existing.copy(
                            upiRefId = existing.upiRefId ?: signal.upiRefId,
                            rawPayee = existing.rawPayee?.takeIf { it.isNotBlank() } ?: signal.rawPayee,
                            normalizedPayee = existing.normalizedPayee ?: normalizedKey,
                            vpa = existing.vpa ?: signal.vpa
                        )
                    )
                }
                return
            }

            val outcome = cascade.resolve(signal, normalizedKey)
            val (resolvedType, categoryId, status) = when (outcome) {
                is CascadeOutcome.AutoResolved -> Triple(
                    outcome.resolvedType,
                    outcome.categoryId,
                    TransactionStatus.CONFIRMED
                )
                is CascadeOutcome.NeedsOverlay -> Triple(
                    signal.type,
                    outcome.hintCategoryId,
                    TransactionStatus.NEEDS_REVIEW
                )
            }

            val entity = TransactionEntity(
                upiRefId = signal.upiRefId,
                amountPaise = signal.amountPaise,
                netAmountPaise = signal.amountPaise,
                type = resolvedType,
                sourceApp = signal.sourceApp,
                bankAccountLast4 = signal.bankAccountLast4,
                bankName = signal.bankName,
                instrumentType = signal.instrumentType,
                balanceAfterPaise = signal.balanceAfterPaise,
                rawPayee = signal.rawPayee,
                normalizedPayee = normalizedKey,
                vpa = signal.vpa,
                categoryId = categoryId,
                timestampMillis = signal.timestampMillis,
                status = status
            )

            val insertedId = transactionDao.insert(entity)
            if (insertedId <= 0L) return

            // If SMS already arrived slightly before the notification, merge it immediately
            val matchingSms = popMatchingPendingSms(signal)
            if (matchingSms != null) {
                enrichFromSms(entity.copy(id = insertedId), matchingSms)
            }

            if (resolvedType == TransactionType.CREDIT) {
                detectSplitCandidate(insertedId, signal)
            } else if (resolvedType == TransactionType.DEBIT) {
                emiReminderManager?.tryAutoCompleteFromPayment(
                    payee = signal.rawPayee ?: signal.vpa,
                    amountPaise = signal.amountPaise,
                    timestampMillis = signal.timestampMillis
                )
            }

            if (showOverlay && outcome is CascadeOutcome.NeedsOverlay && resolvedType == TransactionType.DEBIT) {
                val categories = categoryDao.getAll()
                val ranked = ChipRanker.rankTop5(
                    categories = categories,
                    amountPaise = signal.amountPaise,
                    timestampMillis = signal.timestampMillis,
                    hintCategoryId = outcome.hintCategoryId
                )
                onShowOverlay(
                    OverlayRequest(
                        transactionId = insertedId,
                        signal = signal,
                        normalizedKey = normalizedKey,
                        displayPayee = displayPayee,
                        rankedCategories = ranked
                    )
                )
            }
            insertedId
        }
        // txId is persisted; SMS arriving in next 3-5s will enrich in-place
        @Suppress("UNUSED_VARIABLE") val unused = txId
    }

    private suspend fun handleSms(signal: TransactionSignal, showOverlay: Boolean) {
        val matchedImmediately = mutex.withLock {
            val existing = findExisting(signal)
            if (existing != null) {
                enrichFromSms(existing, signal)
                true
            } else {
                pendingSmsList.add(PendingSms(signal, System.currentTimeMillis()))
                false
            }
        }

        if (matchedImmediately) return

        // Wait for the merge window in case the UPI notification arrives slightly after SMS
        delay(MERGE_WINDOW_MS)

        mutex.withLock {
            val stillPending = pendingSmsList.indexOfFirst { it.signal === signal }
            if (stillPending == -1) return // Already consumed by handleNotification

            pendingSmsList.removeAt(stillPending)

            // Re-check DB in case notification arrived right before lock acquisition
            val existing = findExisting(signal)
            if (existing != null) {
                enrichFromSms(existing, signal)
                return
            }

            // Notification was dropped (e.g. OEM doze) -> persist SMS as standalone record
            val normalizedKey = PayeeNormalizer.stableKey(signal.rawPayee, signal.vpa)
            val outcome = cascade.resolve(signal, normalizedKey)
            val (resolvedType, categoryId, status) = when (outcome) {
                is CascadeOutcome.AutoResolved -> Triple(
                    outcome.resolvedType,
                    outcome.categoryId,
                    TransactionStatus.CONFIRMED
                )
                is CascadeOutcome.NeedsOverlay -> Triple(
                    signal.type,
                    outcome.hintCategoryId,
                    TransactionStatus.NEEDS_REVIEW
                )
            }

            val insertedId = transactionDao.insert(
                TransactionEntity(
                    upiRefId = signal.upiRefId,
                    amountPaise = signal.amountPaise,
                    netAmountPaise = signal.amountPaise,
                    type = resolvedType,
                    sourceApp = signal.sourceApp,
                    bankAccountLast4 = signal.bankAccountLast4,
                    bankName = signal.bankName,
                    instrumentType = signal.instrumentType,
                    balanceAfterPaise = signal.balanceAfterPaise,
                    rawPayee = signal.rawPayee,
                    normalizedPayee = normalizedKey,
                    vpa = signal.vpa,
                    categoryId = categoryId,
                    timestampMillis = signal.timestampMillis,
                    status = status
                )
            )
            if (insertedId > 0L && resolvedType == TransactionType.CREDIT) {
                detectSplitCandidate(insertedId, signal)
            } else if (insertedId > 0L && resolvedType == TransactionType.DEBIT) {
                emiReminderManager?.tryAutoCompleteFromPayment(
                    payee = signal.rawPayee ?: signal.vpa,
                    amountPaise = signal.amountPaise,
                    timestampMillis = signal.timestampMillis
                )
            }
            if (showOverlay && insertedId > 0L && outcome is CascadeOutcome.NeedsOverlay && resolvedType == TransactionType.DEBIT) {
                val categories = categoryDao.getAll()
                val ranked = ChipRanker.rankTop5(
                    categories = categories,
                    amountPaise = signal.amountPaise,
                    timestampMillis = signal.timestampMillis,
                    hintCategoryId = outcome.hintCategoryId
                )
                onShowOverlay(
                    OverlayRequest(
                        transactionId = insertedId,
                        signal = signal,
                        normalizedKey = normalizedKey,
                        displayPayee = signal.rawPayee ?: signal.vpa ?: signal.sourceApp,
                        rankedCategories = ranked
                    )
                )
            }
        }
    }

    private suspend fun findExisting(signal: TransactionSignal): TransactionEntity? {
        signal.upiRefId?.let { ref ->
            transactionDao.getByUpiRefId(ref)?.let { return it }
        }
        return transactionDao.findFuzzyMatch(
            amountPaise = signal.amountPaise,
            type = signal.type,
            minTs = signal.timestampMillis - FUZZY_MATCH_WINDOW_MS,
            maxTs = signal.timestampMillis + FUZZY_MATCH_WINDOW_MS,
            targetTs = signal.timestampMillis
        )
    }

    private suspend fun enrichFromSms(existing: TransactionEntity, sms: TransactionSignal) {
        transactionDao.update(
            existing.copy(
                upiRefId = existing.upiRefId ?: sms.upiRefId,
                bankAccountLast4 = sms.bankAccountLast4 ?: existing.bankAccountLast4,
                bankName = sms.bankName ?: existing.bankName,
                instrumentType = if (sms.instrumentType.name != "UNKNOWN") sms.instrumentType else existing.instrumentType,
                balanceAfterPaise = sms.balanceAfterPaise ?: existing.balanceAfterPaise,
                vpa = existing.vpa ?: sms.vpa
            )
        )
    }

    private fun popMatchingPendingSms(notif: TransactionSignal): TransactionSignal? {
        val idx = pendingSmsList.indexOfFirst { pending ->
            val refMatch = notif.upiRefId != null && notif.upiRefId == pending.signal.upiRefId
            val fuzzyMatch = notif.amountPaise == pending.signal.amountPaise &&
                notif.type == pending.signal.type &&
                kotlin.math.abs(notif.timestampMillis - pending.signal.timestampMillis) <= FUZZY_MATCH_WINDOW_MS
            refMatch || fuzzyMatch
        }
        return if (idx >= 0) pendingSmsList.removeAt(idx).signal else null
    }

    private suspend fun detectSplitCandidate(creditTxId: Long, creditSignal: TransactionSignal) {
        val lowerText = creditSignal.rawText.lowercase()
        val nonP2pKeywords = listOf("interest", "cashback", "dividend", "salary", "refund", "revers", "neft", "imps")
        if (nonP2pKeywords.any { lowerText.contains(it) }) return

        val isContact = contactsLookup?.isSavedContact(creditSignal.rawPayee) == true
        val isStaticVpa = PayeeNormalizer.normalizeVpa(creditSignal.vpa) != null
        if (!isContact && !isStaticVpa) return

        val candidates = transactionDao.findRecentLargerDebits(
            creditAmountPaise = creditSignal.amountPaise,
            sinceMillis = creditSignal.timestampMillis - SPLIT_LOOKBACK_MS
        )
        val bestParent = candidates.firstOrNull() ?: return
        splitLinkDao.insert(
            SplitLinkEntity(
                parentDebitId = bestParent.id,
                creditTxId = creditTxId,
                linkedAmountPaise = creditSignal.amountPaise,
                status = SplitStatus.SUGGESTED
            )
        )
    }

    suspend fun confirmOverlaySelection(
        transactionId: Long,
        categoryId: String,
        normalizedKey: String?,
        displayPayee: String
    ) {
        transactionDao.updateCategory(
            txId = transactionId,
            categoryId = categoryId,
            status = TransactionStatus.CONFIRMED
        )
        if (normalizedKey != null) {
            payeeRuleDao.upsert(
                PayeeRuleEntity(
                    normalizedKey = normalizedKey,
                    displayName = displayPayee,
                    defaultCategoryId = categoryId,
                    autoSkipPopup = true
                )
            )
        }
    }
}

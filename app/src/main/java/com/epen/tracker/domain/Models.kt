package com.epen.tracker.domain

enum class TransactionType {
    DEBIT,
    CREDIT,
    SELF_TRANSFER,
    REVERSED
}

enum class InstrumentType {
    SAVINGS_ACCOUNT,
    RUPAY_CREDIT_CARD,
    WALLET,
    UNKNOWN
}

enum class TransactionStatus {
    CONFIRMED,
    NEEDS_REVIEW
}

enum class SignalChannel {
    UPI_NOTIFICATION,
    BANK_SMS,
    SCREEN_READER
}

enum class SplitStatus {
    SUGGESTED,
    CONFIRMED,
    DISMISSED
}

enum class Cadence {
    WEEKLY,
    MONTHLY
}

/**
 * Normalized event emitted by any [com.epen.tracker.capture.SignalSource].
 * Monetary amounts are represented in paise (Long) to avoid floating-point drift.
 */
data class TransactionSignal(
    val channel: SignalChannel,
    val sourceApp: String,
    val amountPaise: Long,
    val type: TransactionType,
    val upiRefId: String? = null,
    val rawPayee: String? = null,
    val vpa: String? = null,
    val bankAccountLast4: String? = null,
    val bankName: String? = null,
    val instrumentType: InstrumentType = InstrumentType.UNKNOWN,
    val balanceAfterPaise: Long? = null,
    val timestampMillis: Long = System.currentTimeMillis(),
    val rawText: String = ""
)

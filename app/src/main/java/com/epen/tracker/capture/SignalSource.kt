package com.epen.tracker.capture

import com.epen.tracker.domain.TransactionSignal
import kotlinx.coroutines.flow.Flow

/**
 * Abstraction over transaction signal producers (NotificationListener, SMS Receiver,
 * or future RBI Account Aggregator). Keeps downstream reconciliation flavor-independent.
 */
interface SignalSource {
    val signals: Flow<TransactionSignal>
}

package com.epen.tracker.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.epen.tracker.BuildConfig
import com.epen.tracker.EpenApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class BankSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val sender = messages[0].originatingAddress ?: return
        val body = messages.joinToString(separator = "") { it.messageBody ?: "" }
        val timestamp = messages[0].timestampMillis

        if (BuildConfig.DEBUG) {
            Log.d("EpenCapture", "SMS from $sender | body=$body")
        }

        val app = context.applicationContext as? EpenApp ?: return
        val signal = app.container.parserRegistry.parseSms(
            sender = sender,
            body = body,
            timestampMillis = timestamp
        )
        if (signal == null) {
            if (BuildConfig.DEBUG) {
                Log.d("EpenCapture", "SMS did not match bank parser rules")
            }
            return
        }

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                withTimeoutOrNull(8500L) {
                    app.container.mergeWindowBuffer.submitAndAwait(signal)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

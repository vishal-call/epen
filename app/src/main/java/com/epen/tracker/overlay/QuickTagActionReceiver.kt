package com.epen.tracker.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.epen.tracker.EpenApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class QuickTagActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val txId = intent.getLongExtra(QuickTagNotifier.EXTRA_TX_ID, -1L)
        val categoryId = intent.getStringExtra(QuickTagNotifier.EXTRA_CATEGORY_ID) ?: return
        if (txId <= 0L) return

        val normalizedKey = intent.getStringExtra(QuickTagNotifier.EXTRA_NORMALIZED_KEY)
        val displayPayee = intent.getStringExtra(QuickTagNotifier.EXTRA_DISPLAY_PAYEE) ?: "Unknown Payee"

        QuickTagNotifier.cancel(context, txId)
        val app = context.applicationContext as? EpenApp ?: return
        app.container.overlayController.dismiss()

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.container.mergeWindowBuffer.confirmOverlaySelection(
                    transactionId = txId,
                    categoryId = categoryId,
                    normalizedKey = normalizedKey,
                    displayPayee = displayPayee
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}

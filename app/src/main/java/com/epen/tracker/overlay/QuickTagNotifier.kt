package com.epen.tracker.overlay

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.epen.tracker.R
import com.epen.tracker.pipeline.OverlayRequest
import com.epen.tracker.ui.MainActivity
import java.text.NumberFormat
import java.util.Locale

data class QuickTagActionSpec(
    val categoryId: String,
    val label: String
)

data class QuickTagNotificationSpec(
    val title: String,
    val text: String,
    val actions: List<QuickTagActionSpec>
)

/**
 * High-priority heads-up notification fallback for 1-tap category tagging.
 * Unlike TYPE_APPLICATION_OVERLAY, system notifications are never hidden over PhonePe/GPay/Paytm
 * by Android 12+ HIDE_OVERLAY_WINDOWS or OEM Payment Protection.
 */
object QuickTagNotifier {
    const val CHANNEL_ID = "epen_quick_tag"
    private const val NOTIF_BASE_ID = 41_000

    const val EXTRA_TX_ID = "extra_tx_id"
    const val EXTRA_CATEGORY_ID = "extra_category_id"
    const val EXTRA_NORMALIZED_KEY = "extra_normalized_key"
    const val EXTRA_DISPLAY_PAYEE = "extra_display_payee"

    private val shortLabels = mapOf(
        "food" to "Food",
        "shopping" to "Shop",
        "groceries" to "Groceries",
        "travel" to "Travel",
        "bills" to "Bills",
        "health" to "Health",
        "entertainment" to "Fun",
        "other" to "Other"
    )

    fun notificationIdFor(transactionId: Long): Int =
        NOTIF_BASE_ID + ((transactionId and 0x7FFFFFFFL) % 50_000L).toInt()

    fun buildSpec(request: OverlayRequest): QuickTagNotificationSpec {
        val inrFormat = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
        val amount = inrFormat.format(request.signal.amountPaise / 100.0).replace(".00", "")
        val title = "Tag $amount • ${request.displayPayee}"
        val text = "Paid via ${request.signal.sourceApp}. Tap a category below or open Epen."
        val actions = request.rankedCategories.take(3).map { cat ->
            QuickTagActionSpec(
                categoryId = cat.id,
                label = shortLabels[cat.id] ?: cat.name.take(12)
            )
        }
        return QuickTagNotificationSpec(title = title, text = text, actions = actions)
    }

    fun showQuickTag(context: Context, request: OverlayRequest) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(nm)

        val spec = buildSpec(request)
        val notifId = notificationIdFor(request.transactionId)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_epen_notif)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(45_000L)
            .setContentIntent(openPending)

        spec.actions.forEachIndexed { idx, action ->
            val actionIntent = Intent(context, QuickTagActionReceiver::class.java).apply {
                this.action = "com.epen.tracker.ACTION_QUICK_TAG_${request.transactionId}_$idx"
                putExtra(EXTRA_TX_ID, request.transactionId)
                putExtra(EXTRA_CATEGORY_ID, action.categoryId)
                putExtra(EXTRA_NORMALIZED_KEY, request.normalizedKey)
                putExtra(EXTRA_DISPLAY_PAYEE, request.displayPayee)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                notifId * 10 + idx,
                actionIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, action.label, pi)
        }

        runCatching { nm.notify(notifId, builder.build()) }
    }

    fun cancel(context: Context, transactionId: Long) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(notificationIdFor(transactionId)) }
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Quick Category Tagging",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "1-tap category actions right after UPI payments (works over PhonePe/GPay)"
            setShowBadge(false)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 60L)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }
}

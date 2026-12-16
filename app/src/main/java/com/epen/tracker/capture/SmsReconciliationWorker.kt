package com.epen.tracker.capture

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.epen.tracker.BuildConfig
import com.epen.tracker.EpenApp
import com.epen.tracker.R
import com.epen.tracker.pipeline.EmiReminderManager
import com.epen.tracker.ui.MainActivity
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Self-healing periodic worker:
 * 1. Rebinds NotificationListenerService if OEM killed it.
 * 2. Sweeps SMS inbox (last 48h) in localFull flavor to recover missed transactions.
 * 3. Runs RecurringPatternDetector over recent debit history.
 */
class SmsReconciliationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        UpiNotificationListener.requestRebindIfNeeded(applicationContext)

        val app = applicationContext as? EpenApp ?: return Result.success()
        val container = app.container

        if (BuildConfig.SMS_CAPTURE_ENABLED &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            sweepRecentSmsIncremental(applicationContext, container, throttleMs = 0L)
        }

        container.recurringPatternDetector.scanAndUpdate()
        checkAndNotifyDueEmis(container)
        return Result.success()
    }

    private suspend fun checkAndNotifyDueEmis(container: com.epen.tracker.AppContainer) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val dueSoon = container.database.emiReminderDao().getAll()
            .filter { EmiReminderManager.isDueSoon(it) }
        if (dueSoon.isEmpty()) return

        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "epen_emi_reminders"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "EMI & Bill Reminders", NotificationManager.IMPORTANCE_HIGH)
            )
        }

        val latestBal = container.database.transactionDao().getAllTransactions()
            .firstOrNull { it.balanceAfterPaise != null }?.balanceAfterPaise
        val inr = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
        val launchIntent = PendingIntent.getActivity(
            applicationContext,
            0,
            Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prefs = applicationContext.getSharedPreferences("epen_emi_notifs", Context.MODE_PRIVATE)
        val todayKey = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())

        dueSoon.forEach { emi ->
            val prefKey = "emi_notified_${emi.id}"
            if (prefs.getString(prefKey, null) == todayKey) return@forEach

            val diff = EmiReminderManager.daysUntilDue(emi.dueDayOfMonth)
            val whenText = if (diff == 0) "Due Today" else "Due Tomorrow (${emi.dueDayOfMonth}th)"
            val balNote = if (latestBal != null && latestBal < emi.amountPaise) {
                " • ⚠️ Low balance (${inr.format(latestBal / 100.0)})"
            } else ""

            val notif = NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(R.drawable.ic_epen_notif)
                .setContentTitle("$whenText: ${emi.name}")
                .setContentText("${inr.format(emi.amountPaise / 100.0)}$balNote")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(launchIntent)
                .build()
            nm.notify(4000 + emi.id.toInt(), notif)
            prefs.edit().putString(prefKey, todayKey).apply()
        }
    }

    companion object {
        private const val WORK_NAME = "epen_reconciliation_sweep"
        private const val SWEEP_PREFS = "epen_sweep_prefs"
        private const val KEY_LAST_SWEEP_MS = "last_sms_sweep_ms"
        private const val OVERLAP_MS = 5L * 60 * 1000
        private const val DEFAULT_LOOKBACK_MS = 48L * 60 * 60 * 1000

        suspend fun sweepRecentSmsIncremental(
            context: Context,
            container: com.epen.tracker.AppContainer,
            throttleMs: Long = 0L
        ) {
            if (!BuildConfig.SMS_CAPTURE_ENABLED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            val prefs = context.getSharedPreferences(SWEEP_PREFS, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val lastSweep = prefs.getLong(KEY_LAST_SWEEP_MS, 0L)
            if (throttleMs > 0L && lastSweep > 0L && (now - lastSweep) < throttleMs) {
                return
            }

            val sinceMillis = if (lastSweep > 0L) {
                (lastSweep - OVERLAP_MS).coerceAtLeast(now - DEFAULT_LOOKBACK_MS)
            } else {
                now - DEFAULT_LOOKBACK_MS
            }

            val uri = Uri.parse("content://sms/inbox")
            val projection = arrayOf("address", "body", "date")
            val selection = "date >= ?"
            val args = arrayOf(sinceMillis.toString())

            runCatching {
                context.contentResolver.query(
                    uri,
                    projection,
                    selection,
                    args,
                    "date DESC"
                )?.use { cursor ->
                    val addrIdx = cursor.getColumnIndex("address")
                    val bodyIdx = cursor.getColumnIndex("body")
                    val dateIdx = cursor.getColumnIndex("date")
                    if (addrIdx < 0 || bodyIdx < 0 || dateIdx < 0) return

                    while (cursor.moveToNext()) {
                        val sender = cursor.getString(addrIdx) ?: continue
                        val body = cursor.getString(bodyIdx) ?: continue
                        val ts = cursor.getLong(dateIdx)

                        val signal = container.parserRegistry.parseSms(sender, body, ts) ?: continue
                        val alreadyInDb = signal.upiRefId?.let {
                            container.database.transactionDao().getByUpiRefId(it) != null
                        } ?: (container.database.transactionDao().findFuzzyMatch(
                            amountPaise = signal.amountPaise,
                            type = signal.type,
                            minTs = ts - 15_000L,
                            maxTs = ts + 15_000L,
                            targetTs = ts
                        ) != null)

                        if (!alreadyInDb) {
                            container.mergeWindowBuffer.submitAndAwait(signal, showOverlay = false)
                        }
                    }
                }
                prefs.edit().putLong(KEY_LAST_SWEEP_MS, now).apply()
            }
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SmsReconciliationWorker>(
                12,
                TimeUnit.HOURS
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}

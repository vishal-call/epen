package com.epen.tracker.capture

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.epen.tracker.BuildConfig
import com.epen.tracker.EpenApp

class UpiNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        runCatching { activeNotifications?.forEach { processNotification(it) } }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        processNotification(sbn)
    }

    private fun processNotification(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val pkg = sbn.packageName ?: return
        val app = applicationContext as? EpenApp ?: return
        val registry = app.container.parserRegistry

        if (!registry.isSupportedUpiPackage(pkg)) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val text = listOfNotNull(
            bigText?.takeIf { it.isNotBlank() } ?: shortText?.takeIf { it.isNotBlank() },
            subText?.takeIf { it.isNotBlank() }
        ).distinct().joinToString(" ").ifBlank { null }

        if (BuildConfig.DEBUG) {
            Log.d("EpenCapture", "Notif from $pkg | title=$title | text=$text")
        }

        val signal = registry.parseNotification(
            packageName = pkg,
            title = title,
            text = text,
            timestampMillis = sbn.postTime
        )
        if (signal == null) {
            if (BuildConfig.DEBUG) {
                Log.d("EpenCapture", "Notif did not match parser rules for $pkg")
            }
            return
        }

        app.container.mergeWindowBuffer.submit(signal)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        requestRebind(ComponentName(this, UpiNotificationListener::class.java))
    }

    companion object {
        fun requestRebindIfNeeded(context: Context) {
            runCatching {
                requestRebind(ComponentName(context, UpiNotificationListener::class.java))
            }
        }
    }
}

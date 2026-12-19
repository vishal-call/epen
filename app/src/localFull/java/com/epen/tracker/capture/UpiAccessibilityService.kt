package com.epen.tracker.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.epen.tracker.BuildConfig
import com.epen.tracker.EpenApp
import com.epen.tracker.domain.SignalChannel
import com.epen.tracker.domain.TransactionSignal
import com.epen.tracker.domain.TransactionType
import com.epen.tracker.overlay.AccessibilityOverlayBridge
import java.util.concurrent.ConcurrentHashMap

/**
 * Strictly-scoped optional fallback for `localFull` sideload builds.
 * Locked via XML `android:packageNames` to supported UPI apps so it only inspects
 * completed payment confirmation screens when both Bank SMS and UPI notifications are OFF.
 */
class UpiAccessibilityService : AccessibilityService() {

    private val recentSignatures = ConcurrentHashMap<String, Long>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityOverlayBridge.register(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AccessibilityOverlayBridge.unregister(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        AccessibilityOverlayBridge.unregister(this)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (!SUPPORTED_PACKAGES.containsKey(pkg)) return

        val app = applicationContext as? EpenApp ?: return
        val root = try {
            rootInActiveWindow
        } catch (_: Throwable) {
            null
        } ?: return

        val lines = mutableListOf<String>()
        try {
            collectVisibleText(root, lines, depth = 0, remaining = intArrayOf(MAX_NODES))
        } finally {
            runCatching {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        }

        if (lines.isEmpty()) return

        val now = System.currentTimeMillis()
        val signal = parseScreenLines(pkg, lines, now) ?: return

        val dedupKey = "${signal.sourceApp}|${signal.amountPaise}|${signal.upiRefId ?: signal.rawPayee.orEmpty()}"
        val lastSeen = recentSignatures[dedupKey]
        if (lastSeen != null && (now - lastSeen) < DEDUP_WINDOW_MS) {
            return
        }
        recentSignatures[dedupKey] = now
        pruneOldSignatures(now)

        if (BuildConfig.DEBUG) {
            Log.d(
                "EpenCapture",
                "ScreenReader captured ${signal.sourceApp}: amount=${signal.amountPaise}, payee=${signal.rawPayee}, utr=${signal.upiRefId}"
            )
        }

        app.container.mergeWindowBuffer.submit(signal)
    }

    override fun onInterrupt() {
        // No persistent resources held.
    }

    private fun collectVisibleText(
        node: AccessibilityNodeInfo,
        out: MutableList<String>,
        depth: Int,
        remaining: IntArray
    ) {
        if (depth > MAX_DEPTH || remaining[0] <= 0) return
        remaining[0]--

        val txt = node.text?.toString()?.trim()
        if (!txt.isNullOrBlank() && out.lastOrNull() != txt) {
            out.add(txt)
        }
        val desc = node.contentDescription?.toString()?.trim()
        if (!desc.isNullOrBlank() && desc != txt && out.lastOrNull() != desc) {
            out.add(desc)
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (remaining[0] <= 0) break
            val child = node.getChild(i) ?: continue
            try {
                collectVisibleText(child, out, depth + 1, remaining)
            } finally {
                runCatching {
                    @Suppress("DEPRECATION")
                    child.recycle()
                }
            }
        }
    }

    private fun pruneOldSignatures(now: Long) {
        if (recentSignatures.size < 32) return
        val iterator = recentSignatures.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.value > DEDUP_WINDOW_MS * 2) {
                iterator.remove()
            }
        }
    }

    companion object {
        private const val MAX_DEPTH = 24
        private const val MAX_NODES = 220
        private const val DEDUP_WINDOW_MS = 20_000L

        val SUPPORTED_PACKAGES: Map<String, String> = mapOf(
            "com.phonepe.app" to "PhonePe",
            "com.google.android.apps.nbu.paisa.user" to "GPay",
            "net.one97.paytm" to "Paytm",
            "in.org.npci.upiapp" to "BHIM",
            "com.dreamplug.androidapp" to "CRED",
            "in.amazon.mShop.android.shopping" to "Amazon Pay",
            "money.super.payments" to "super.money",
            "com.naviapp" to "Navi"
        )

        private val NEGATIVE_SCREEN_CUES = listOf(
            "enter upi pin",
            "enter 4-digit",
            "enter 6-digit",
            "enter pin",
            "incorrect pin",
            "wrong pin",
            "proceed to pay",
            "pay securely",
            "pay now",
            "select bank account",
            "choose account to pay",
            "confirm payment",
            "enter amount",
            "payment failed",
            "transaction failed",
            "payment declined",
            "transaction declined",
            "could not be completed",
            "payment pending",
            "payment processing",
            "processing payment",
            "processing your payment",
            "transaction timed out",
            "timed out",
            "cancelled",
            "collect request",
            "approve payment",
            "insufficient balance"
        )

        private val POSITIVE_COMPLETION_CUES = listOf(
            "transaction successful",
            "payment successful",
            "paid successfully",
            "money sent",
            "transferred successfully",
            "you paid",
            "paid to",
            "sent to",
            "payment completed"
        )

        private val CREDIT_SCREEN_CUES = listOf(
            "received from",
            "credited to",
            "money received",
            "you received",
            "payment received"
        )

        private val AMOUNT_REGEX = Regex("""(?:₹|Rs\.?|INR)\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)""")
        private val INLINE_PAID_TO_REGEX = Regex("""(?i)(?:paid to|you paid|sent to|to)\s+([A-Za-z][A-Za-z0-9 .&'_-]{1,40})""")
        private val INLINE_PAID_AMOUNT_TO_REGEX = Regex("""(?i)(?:you paid|paid|sent)\s+(?:₹|Rs\.?|INR)\s*[0-9,.]+\s+(?:to\s+)?([A-Za-z][A-Za-z0-9 .&'_-]{1,40})""")
        private val VPA_REGEX = Regex("""([a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,})""")
        private val UTR_REGEX = Regex("""(?i)(?:utr|upi\s*(?:ref(?:\s*id|\s*no)?|transaction\s*id|txn\s*id)|ref(?:\s*no|\s*id)?)[\s:.-]*([0-9]{12})\b""")
        private val BARE_UTR_REGEX = Regex("""\b([0-9]{12})\b""")
        private val STANDALONE_PAYEE_LABEL = Regex("""(?i)^(paid to|sent to|to|from|received from)[:\s]*$""")
        private val UI_BOILERPLATE = setOf(
            "done", "share", "share receipt", "view details", "check balance",
            "pay again", "split expense", "remind", "repeat", "home",
            "transaction successful", "payment successful", "paid successfully",
            "completed", "money sent", "powered by upi", "upi", "verified"
        )

        fun parseScreenLines(
            packageName: String,
            rawLines: List<String>,
            timestampMillis: Long = System.currentTimeMillis()
        ): TransactionSignal? {
            val appName = SUPPORTED_PACKAGES[packageName] ?: return null
            val lines = rawLines.map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) return null

            val joined = lines.joinToString("\n")
            val lower = joined.lowercase()

            // Reject PIN pads, checkout screens, failed/pending/declined transactions.
            if (NEGATIVE_SCREEN_CUES.any { lower.contains(it) }) return null

            val isCredit = CREDIT_SCREEN_CUES.any { lower.contains(it) }
            val isCompleted = isCredit ||
                POSITIVE_COMPLETION_CUES.any { lower.contains(it) } ||
                lines.any { line ->
                    val l = line.lowercase()
                    l == "paid" || l == "completed" || l.startsWith("paid ₹") || l.startsWith("paid rs")
                }

            if (!isCompleted) return null

            // Extract monetary amount (require currency symbol to avoid matching phone numbers or UTRs)
            val amountPaise = lines.firstNotNullOfOrNull { line ->
                AMOUNT_REGEX.find(line)?.groupValues?.getOrNull(1)
                    ?.let { ParserRegistry.parseAmountToPaise(it) }
            } ?: return null

            val vpa = VPA_REGEX.find(joined)?.groupValues?.getOrNull(1)
            val upiRef = UTR_REGEX.find(joined)?.groupValues?.getOrNull(1)
                ?: lines.firstNotNullOfOrNull { line ->
                    val l = line.lowercase()
                    if (l.contains("utr") || l.contains("ref") || l.contains("upi") || line.all(Char::isDigit)) {
                        BARE_UTR_REGEX.find(line)?.groupValues?.getOrNull(1)
                    } else null
                }

            val payee = extractPayee(lines, vpa)
            val txType = if (isCredit) TransactionType.CREDIT else TransactionType.DEBIT

            return TransactionSignal(
                channel = SignalChannel.SCREEN_READER,
                sourceApp = appName,
                amountPaise = amountPaise,
                type = txType,
                upiRefId = upiRef,
                rawPayee = payee,
                vpa = vpa,
                timestampMillis = timestampMillis,
                rawText = lines.take(12).joinToString(" | ")
            )
        }

        private fun extractPayee(lines: List<String>, vpa: String?): String? {
            // 1. "Paid to" on one line, merchant/person name on the next line (PhonePe / Paytm style)
            for (i in 0 until lines.lastIndex) {
                if (STANDALONE_PAYEE_LABEL.matches(lines[i])) {
                    val candidate = cleanPayeeCandidate(lines[i + 1])
                    if (candidate != null) return candidate
                }
            }

            // 2. "You paid ₹400 to Rahul" / "Paid ₹145 to Sri Lakshmi Traders"
            for (line in lines) {
                val m1 = INLINE_PAID_AMOUNT_TO_REGEX.find(line)
                if (m1 != null) {
                    val candidate = cleanPayeeCandidate(m1.groupValues[1])
                    if (candidate != null) return candidate
                }
            }

            // 3. "Paid to Sri Lakshmi Traders" / "To Rahul"
            for (line in lines) {
                val m2 = INLINE_PAID_TO_REGEX.find(line)
                if (m2 != null) {
                    val candidate = cleanPayeeCandidate(m2.groupValues[1])
                    if (candidate != null) return candidate
                }
            }

            return vpa
        }

        private fun cleanPayeeCandidate(raw: String): String? {
            val cleaned = raw
                .replace(VPA_REGEX, "")
                .replace(Regex("""(?i)\b(on|via|using|successfully|completed)\b.*$"""), "")
                .trim()
                .trimEnd('.', ',', '-', ':', '|')
            if (cleaned.length < 2) return null
            if (cleaned.any { it == '₹' }) return null
            if (cleaned.all { it.isDigit() || it.isWhitespace() }) return null
            if (UI_BOILERPLATE.contains(cleaned.lowercase())) return null
            return cleaned
        }
    }
}

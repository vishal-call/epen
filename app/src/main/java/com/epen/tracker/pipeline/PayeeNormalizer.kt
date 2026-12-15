package com.epen.tracker.pipeline

/**
 * Normalizes merchant names and strips dynamic QR transaction tokens from VPAs
 * (e.g. paytmqr28100505...@paytm, bharatpe.900123...@fbpe) so payee rules stick.
 */
object PayeeNormalizer {
    private val dynamicQrVpaRegex = Regex(
        """^(paytmqr|bharatpe|yespay\.ypb|gpay\.|phonepe\.|q\d+)[a-z0-9._-]*@([a-z0-9]+)$""",
        RegexOption.IGNORE_CASE
    )
    private val whitespaceRegex = Regex("""\s+""")
    private val nonAlphaNumRegex = Regex("""[^a-z0-9@._\s-]""")

    fun normalizeVpa(vpa: String?): String? {
        val raw = vpa?.trim()?.lowercase() ?: return null
        if (!raw.contains("@")) return null
        val dynamicMatch = dynamicQrVpaRegex.find(raw)
        if (dynamicMatch != null) {
            // Dynamic QR VPAs are ephemeral per-terminal/tx; do not key solely on the random digits
            return null
        }
        return raw
    }

    fun normalizeDisplayName(rawPayee: String?): String? {
        val cleaned = rawPayee
            ?.trim()
            ?.lowercase()
            ?.replace(nonAlphaNumRegex, " ")
            ?.replace(whitespaceRegex, " ")
            ?.trim()
        return cleaned?.takeIf { it.isNotBlank() }
    }

    /**
     * Returns a stable lookup key for [com.epen.tracker.data.db.PayeeRuleEntity].
     * Prefers static VPA when available, otherwise falls back to normalized merchant name.
     */
    fun stableKey(rawPayee: String?, vpa: String?): String? {
        val staticVpa = normalizeVpa(vpa)
        if (staticVpa != null) return "vpa:$staticVpa"
        val name = normalizeDisplayName(rawPayee)
        if (name != null) return "name:$name"
        return null
    }
}

package com.epen.tracker.capture

import android.content.Context
import com.epen.tracker.domain.InstrumentType
import com.epen.tracker.domain.SignalChannel
import com.epen.tracker.domain.TransactionSignal
import com.epen.tracker.domain.TransactionType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.roundToLong

@Serializable
data class RegistryConfig(
    val version: Int = 1,
    val upiApps: List<UpiAppConfig> = emptyList(),
    val bankSms: BankSmsConfig = BankSmsConfig(),
    val merchantKeywords: Map<String, String> = emptyMap()
)

@Serializable
data class UpiAppConfig(
    val packageName: String,
    val appName: String,
    val rules: List<UpiRuleConfig>
)

@Serializable
data class UpiRuleConfig(
    val type: String,
    val pattern: String,
    val amountGroup: Int = 1,
    val payeeGroup: Int = 2
)

@Serializable
data class BankSmsConfig(
    val debitKeywords: List<String> = emptyList(),
    val creditKeywords: List<String> = emptyList(),
    val creditCardKeywords: List<String> = emptyList(),
    val ignoreKeywords: List<String> = emptyList(),
    val amountPattern: String = "",
    val accountLast4Pattern: String = "",
    val upiRefPattern: String = "",
    val balancePattern: String = "",
    val vpaPattern: String = ""
)

class ParserRegistry(
    private val context: Context? = null,
    private val initialJson: String? = null
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var config: RegistryConfig = loadConfig()

    @Volatile
    private var compiledUpiApps: Map<String, Pair<UpiAppConfig, List<Pair<UpiRuleConfig, Regex>>>> =
        compileUpiApps(config)

    @Volatile
    private var compiledSms: CompiledSmsPatterns = compileSms(config.bankSms)

    private class CompiledSmsPatterns(
        val amount: Regex,
        val accountLast4: Regex,
        val upiRef: Regex,
        val balance: Regex,
        val vpa: Regex
    )

    private fun loadConfig(): RegistryConfig {
        if (initialJson != null) {
            return json.decodeFromString(initialJson)
        }
        val ctx = requireNotNull(context) { "Context required when initialJson is null" }
        val overrideFile = File(ctx.filesDir, "parser_registry_override.json")
        val raw = if (overrideFile.exists()) {
            overrideFile.readText()
        } else {
            ctx.assets.open("parser_registry.json").bufferedReader().use { it.readText() }
        }
        return json.decodeFromString(raw)
    }

    fun reload() {
        val fresh = loadConfig()
        config = fresh
        compiledUpiApps = compileUpiApps(fresh)
        compiledSms = compileSms(fresh.bankSms)
    }

    private fun compileUpiApps(cfg: RegistryConfig) = cfg.upiApps.associate { app ->
        app.packageName to (app to app.rules.map { it to Regex(it.pattern) })
    }

    private fun compileSms(sms: BankSmsConfig) = CompiledSmsPatterns(
        amount = Regex(sms.amountPattern),
        accountLast4 = Regex(sms.accountLast4Pattern),
        upiRef = Regex(sms.upiRefPattern),
        balance = Regex(sms.balancePattern),
        vpa = Regex(sms.vpaPattern)
    )

    fun isSupportedUpiPackage(packageName: String): Boolean =
        compiledUpiApps.containsKey(packageName)

    fun getMerchantKeywords(): Map<String, String> = config.merchantKeywords

    fun parseNotification(
        packageName: String,
        title: String?,
        text: String?,
        timestampMillis: Long = System.currentTimeMillis()
    ): TransactionSignal? {
        val (appCfg, rules) = compiledUpiApps[packageName] ?: return null
        val combined = listOfNotNull(title?.trim(), text?.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (combined.isBlank()) return null

        val vpa = compiledSms.vpa.find(combined)?.groupValues?.getOrNull(1)
        val upiRef = compiledSms.upiRef.find(combined)?.groupValues?.getOrNull(1)

        for ((rule, regex) in rules) {
            val match = regex.find(combined) ?: continue
            val amountStr = match.groupValues.getOrNull(rule.amountGroup) ?: continue
            val amountPaise = parseAmountToPaise(amountStr) ?: continue
            val payee = match.groupValues.getOrNull(rule.payeeGroup)?.trim()
                ?.takeIf { it.isNotBlank() }

            val txType = if (rule.type.equals("CREDIT", ignoreCase = true)) {
                TransactionType.CREDIT
            } else {
                TransactionType.DEBIT
            }

            return TransactionSignal(
                channel = SignalChannel.UPI_NOTIFICATION,
                sourceApp = appCfg.appName,
                amountPaise = amountPaise,
                type = txType,
                upiRefId = upiRef,
                rawPayee = payee,
                vpa = vpa,
                timestampMillis = timestampMillis,
                rawText = combined
            )
        }
        return null
    }

    fun parseSms(
        sender: String,
        body: String,
        timestampMillis: Long = System.currentTimeMillis()
    ): TransactionSignal? {
        val lower = body.lowercase()
        val smsCfg = config.bankSms

        if (smsCfg.ignoreKeywords.any { lower.contains(it) }) return null

        val isDebit = smsCfg.debitKeywords.any { lower.contains(it) }
        val isCredit = smsCfg.creditKeywords.any { lower.contains(it) }
        if (!isDebit && !isCredit) return null

        // Avoid OTPs or promotional messages without a monetary amount
        val amountMatch = compiledSms.amount.find(body) ?: return null
        val amountPaise = parseAmountToPaise(amountMatch.groupValues[1]) ?: return null

        val upiRef = compiledSms.upiRef.find(body)?.groupValues?.getOrNull(1)
        val isUpiRelated = lower.contains("upi") || upiRef != null
        if (!isUpiRelated && !lower.contains("card") && !lower.contains("a/c")) return null

        val txType = if (isDebit && !isCredit) TransactionType.DEBIT
        else if (isCredit && !isDebit) TransactionType.CREDIT
        else if (lower.indexOfAny(smsCfg.debitKeywords) <= lower.indexOfAny(smsCfg.creditKeywords)) {
            TransactionType.DEBIT
        } else {
            TransactionType.CREDIT
        }

        val accountLast4 = compiledSms.accountLast4.find(body)?.groupValues?.getOrNull(1)
        val balancePaise = compiledSms.balance.find(body)?.groupValues?.getOrNull(1)
            ?.let(::parseAmountToPaise)
        val vpa = compiledSms.vpa.find(body)?.groupValues?.getOrNull(1)
        val extractedPayee = extractSmsPayee(body, vpa) ?: vpa

        val isCreditCard = smsCfg.creditCardKeywords.any { lower.contains(it) }
        val instrument = if (isCreditCard) {
            InstrumentType.RUPAY_CREDIT_CARD
        } else if (accountLast4 != null) {
            InstrumentType.SAVINGS_ACCOUNT
        } else {
            InstrumentType.UNKNOWN
        }

        return TransactionSignal(
            channel = SignalChannel.BANK_SMS,
            sourceApp = sender,
            amountPaise = amountPaise,
            type = txType,
            upiRefId = upiRef,
            rawPayee = extractedPayee,
            vpa = vpa,
            bankAccountLast4 = accountLast4,
            bankName = sender.replace(Regex("^[A-Z]{2}-"), ""),
            instrumentType = instrument,
            balanceAfterPaise = balancePaise,
            timestampMillis = timestampMillis,
            rawText = body
        )
    }

    private fun String.indexOfAny(terms: List<String>): Int {
        var best = Int.MAX_VALUE
        for (term in terms) {
            val idx = indexOf(term)
            if (idx in 0 until best) best = idx
        }
        return best
    }

    companion object {
        private val smsPayeePatterns = listOf(
            Regex("""(?i)UPI/(?:P2[AM]/)?\d{9,14}/([A-Za-z0-9._ -]{2,35}?)(?:\s+(?:on|via|ref|upi)\b|/|\.|,|$)"""),
            Regex("""(?i)(?:paid|sent|transferred|debited)\s+(?:to|towards)\s+(?:VPA\s+[a-zA-Z0-9._-]+@[a-zA-Z0-9]+\s*\(?\s*)?([A-Za-z][A-Za-z0-9 .&'-]{1,35}?)(?:\s+(?:on|via|using|ref|upi|for)\b|\.|,|\)|$)"""),
            Regex("""(?i)\b(?:to|at)\s+([A-Za-z][A-Za-z0-9 .&'-]{2,35}?)(?:\s+(?:on|via|using|ref|upi|for)\b|\.|,|$)"""),
            Regex("""(?i)\bfrom\s+([A-Za-z][A-Za-z0-9 .&'-]{2,35}?)(?:\s+(?:via|on|ref|for)\b|\.|,|$)""")
        )

        fun extractSmsPayee(body: String, vpa: String? = null): String? {
            for (pattern in smsPayeePatterns) {
                val candidate = pattern.find(body)?.groupValues?.getOrNull(1)
                    ?.trim()
                    ?.trimEnd('.', ',', '-', ')')
                    ?.takeIf { it.length >= 2 && !it.equals("UPI", ignoreCase = true) && !it.equals("A/c", ignoreCase = true) }
                if (candidate != null) return candidate
            }
            return vpa
        }

        fun parseAmountToPaise(raw: String): Long? {
            val cleaned = raw.replace(",", "").trim()
            val value = cleaned.toDoubleOrNull() ?: return null
            if (value <= 0.0) return null
            return (value * 100.0).roundToLong()
        }
    }
}

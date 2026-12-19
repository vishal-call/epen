package com.epen.tracker

import com.epen.tracker.capture.ParserRegistry
import com.epen.tracker.data.db.EmiReminderEntity
import com.epen.tracker.data.db.EpenDatabase
import com.epen.tracker.data.db.TimestampAmountRow
import com.epen.tracker.data.db.TransactionEntity
import com.epen.tracker.domain.Cadence
import com.epen.tracker.domain.InstrumentType
import com.epen.tracker.domain.SignalChannel
import com.epen.tracker.domain.TransactionType
import com.epen.tracker.pipeline.ChipRanker
import com.epen.tracker.pipeline.EmiReminderManager
import com.epen.tracker.pipeline.InsightsCalculator
import com.epen.tracker.pipeline.PayeeNormalizer
import com.epen.tracker.pipeline.RecurringPatternDetector
import com.epen.tracker.pipeline.SplitReconciliationManager
import com.epen.tracker.sync.BackupAndExportManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineUnitTest {

    @Test
    fun `dynamic QR VPA tokens are stripped while static VPAs are preserved`() {
        assertNull(PayeeNormalizer.normalizeVpa("paytmqr281005051234@paytm"))
        assertNull(PayeeNormalizer.normalizeVpa("bharatpe.900123456@fbpe"))
        assertEquals("rahul.sharma@okicici", PayeeNormalizer.normalizeVpa("Rahul.Sharma@okicici"))
        assertEquals(
            "name:chai point indiranagar",
            PayeeNormalizer.stableKey("Chai Point Indiranagar", "paytmqr281005051234@paytm")
        )
    }

    @Test
    fun `parseAmountToPaise handles commas and decimals accurately`() {
        assertEquals(14500L, ParserRegistry.parseAmountToPaise("145.00"))
        assertEquals(125050L, ParserRegistry.parseAmountToPaise("1,250.50"))
        assertNull(ParserRegistry.parseAmountToPaise("0"))
    }

    @Test
    fun `chip ranker returns at most 5 categories and respects hint`() {
        val categories = EpenDatabase.defaultCategories()
        val ranked = ChipRanker.rankTop5(
            categories = categories,
            amountPaise = 2500L,
            timestampMillis = System.currentTimeMillis(),
            hintCategoryId = "health"
        )
        assertEquals(5, ranked.size)
        assertEquals("health", ranked.first().id)
    }

    @Test
    fun `split reconciliation reduces net amount without going negative`() {
        assertEquals(40000L, SplitReconciliationManager.computeNetAmountAfterSplit(120000L, 80000L))
        assertEquals(0L, SplitReconciliationManager.computeNetAmountAfterSplit(40000L, 60000L))
    }

    @Test
    fun `recurring pattern detector identifies monthly subscription`() {
        val dayMs = 24L * 60 * 60 * 1000
        val base = 1_700_000_000_000L
        val debits = listOf(
            TransactionEntity(
                id = 1,
                amountPaise = 64900L,
                netAmountPaise = 64900L,
                type = TransactionType.DEBIT,
                sourceApp = "PhonePe",
                rawPayee = "Netflix India",
                normalizedPayee = "name:netflix india",
                categoryId = "entertainment",
                timestampMillis = base
            ),
            TransactionEntity(
                id = 2,
                amountPaise = 64900L,
                netAmountPaise = 64900L,
                type = TransactionType.DEBIT,
                sourceApp = "PhonePe",
                rawPayee = "Netflix India",
                normalizedPayee = "name:netflix india",
                categoryId = "entertainment",
                timestampMillis = base + 30L * dayMs
            )
        )
        val detector = RecurringPatternDetector(
            transactionDao = throwOnCall(),
            recurringPatternDao = throwOnCall()
        )
        val patterns = detector.detectPatterns(debits)
        assertEquals(1, patterns.size)
        assertEquals(Cadence.MONTHLY, patterns.first().cadence)
        assertEquals(64900L, patterns.first().avgAmountPaise)
    }

    @Test
    fun `csv exporter formats header and escapes quotes`() {
        val csv = BackupAndExportManager.formatCsv(
            listOf(
                TransactionEntity(
                    id = 7,
                    amountPaise = 14500L,
                    netAmountPaise = 14500L,
                    type = TransactionType.DEBIT,
                    sourceApp = "PhonePe",
                    rawPayee = "Chai \"Point\"",
                    categoryId = "food",
                    timestampMillis = 1_700_000_000_000L
                )
            )
        )
        assertTrue(csv.contains("id,timestamp,type,amount_inr,net_amount_inr"))
        assertTrue(csv.contains("\"Chai \"\"Point\"\"\""))
        assertTrue(csv.contains("145.00"))
    }

    @Test
    fun `emi reminder detects due tomorrow and skips paid month`() {
        val cal = java.util.Calendar.getInstance()
        val tomorrowDay = cal.get(java.util.Calendar.DAY_OF_MONTH) + 1
        val now = cal.timeInMillis
        val dueTomorrow = EmiReminderEntity(
            id = 1,
            name = "Rahul",
            type = "Person",
            amountPaise = 300000L,
            dueDayOfMonth = tomorrowDay
        )
        assertTrue(EmiReminderManager.isDueSoon(dueTomorrow, now))

        val alreadyPaid = dueTomorrow.copy(lastPaidYearMonth = EmiReminderManager.currentYearMonth(now))
        assertTrue(!EmiReminderManager.isDueSoon(alreadyPaid, now))
    }

    @Test
    fun `emi auto-complete matches payment by name and amount`() = kotlinx.coroutines.test.runTest {
        val cal = java.util.Calendar.getInstance()
        val now = cal.timeInMillis
        val todayDay = cal.get(java.util.Calendar.DAY_OF_MONTH)
        var markedId: Long? = null
        var markedYm: String? = null

        val fakeDao = object : com.epen.tracker.data.db.EmiReminderDao {
            private val list = listOf(
                EmiReminderEntity(
                    id = 42L,
                    name = "Rahul EMI",
                    type = "Person",
                    amountPaise = 300000L,
                    dueDayOfMonth = todayDay
                )
            )
            override fun observeAll() = kotlinx.coroutines.flow.flowOf(list)
            override suspend fun getAll() = list
            override suspend fun upsert(reminder: EmiReminderEntity) = reminder.id
            override suspend fun markPaid(id: Long, yearMonth: String) {
                markedId = id
                markedYm = yearMonth
            }
            override suspend fun snooze(id: Long, untilMillis: Long) {}
            override suspend fun deleteById(id: Long) {}
        }

        val manager = EmiReminderManager(fakeDao)
        val matched = manager.tryAutoCompleteFromPayment("Rahul Kumar", 300000L, now)
        assertEquals(42L, matched?.id)
        assertEquals(42L, markedId)
        assertEquals(EmiReminderManager.currentYearMonth(now), markedYm)
    }

    @Test
    fun `extractSmsPayee parses Indian bank SMS merchant and person names`() {
        assertEquals(
            "Swiggy",
            ParserRegistry.extractSmsPayee("Rs.240.00 debited from A/c XX7901 via UPI/432198765432/Swiggy on 14-12-26")
        )
        assertEquals(
            "Rahul Kumar",
            ParserRegistry.extractSmsPayee("INR 500.00 sent to Rahul Kumar via UPI Ref 123456789012. Avl Bal Rs.4200")
        )
        assertEquals(
            "Zomato",
            ParserRegistry.extractSmsPayee("Spent Rs.180 at Zomato on Card XX4821")
        )
    }

    @Test
    fun `emi circular day distance handles month boundaries`() {
        assertEquals(1, EmiReminderManager.circularDayDistance(1, 30, 30))
        assertEquals(2, EmiReminderManager.circularDayDistance(30, 1, 31))
        assertEquals(3, EmiReminderManager.circularDayDistance(15, 18, 31))
    }

    @Test
    fun `parser registry parses Indian bank SMS and rejects promos and OTPs`() {
        val jsonFile = listOf(
            java.io.File("src/main/assets/parser_registry.json"),
            java.io.File("app/src/main/assets/parser_registry.json")
        ).first { it.exists() }
        val registry = ParserRegistry(initialJson = jsonFile.readText())

        // Real HDFC UPI debit SMS
        val hdfc = registry.parseSms(
            sender = "AX-HDFCBK",
            body = "Sent Rs.245.00 from HDFC Bank A/c XX4821 to Swiggy on 15-12-26. UPI Ref No 435198765432. Avl Bal Rs.12,450.50"
        )
        assertEquals(24500L, hdfc?.amountPaise)
        assertEquals(TransactionType.DEBIT, hdfc?.type)
        assertEquals("4821", hdfc?.bankAccountLast4)
        assertEquals("435198765432", hdfc?.upiRefId)
        assertEquals(1245050L, hdfc?.balanceAfterPaise)
        assertEquals(InstrumentType.SAVINGS_ACCOUNT, hdfc?.instrumentType)

        // RuPay Credit Card UPI SMS
        val rupay = registry.parseSms(
            sender = "VM-ICICIB",
            body = "Rs.1,200.00 spent on ICICI RuPay Credit Card XX9012 at Zomato via UPI Ref 556677889900"
        )
        assertEquals(120000L, rupay?.amountPaise)
        assertEquals(InstrumentType.RUPAY_CREDIT_CARD, rupay?.instrumentType)
        assertEquals("9012", rupay?.bankAccountLast4)

        // Promo / Minimum Due / OTP must be rejected
        assertNull(
            registry.parseSms(
                sender = "AX-HDFCBK",
                body = "Minimum due of Rs.2,500.00 on your Credit Card XX9012 is due on 20-12-26."
            )
        )
        assertNull(
            registry.parseSms(
                sender = "VM-SBIBNK",
                body = "OTP 482910 for txn of Rs.500.00 on A/c XX1234. Do not share."
            )
        )
    }

    @Test
    fun `parser registry parses PhonePe GPay Paytm BHIM and CRED notifications`() {
        val jsonFile = listOf(
            java.io.File("src/main/assets/parser_registry.json"),
            java.io.File("app/src/main/assets/parser_registry.json")
        ).first { it.exists() }
        val registry = ParserRegistry(initialJson = jsonFile.readText())

        val phonepe = registry.parseNotification("com.phonepe.app", "Paid ₹145.00 to Sri Lakshmi Traders", null)
        assertEquals(14500L, phonepe?.amountPaise)
        assertEquals("Sri Lakshmi Traders", phonepe?.rawPayee)
        assertEquals("PhonePe", phonepe?.sourceApp)

        val gpay = registry.parseNotification("com.google.android.apps.nbu.paisa.user", "You paid Rahul ₹400", null)
        assertEquals(40000L, gpay?.amountPaise)
        assertEquals("Rahul", gpay?.rawPayee)

        val cred = registry.parseNotification("com.dreamplug.androidapp", "Paid ₹850 to Blue Tokai", null)
        assertEquals(85000L, cred?.amountPaise)
        assertEquals("Blue Tokai", cred?.rawPayee)
        assertEquals("CRED", cred?.sourceApp)

        val bhim = registry.parseNotification("in.org.npci.upiapp", "Paid Rs.60 to Metro Rail", null)
        assertEquals(6000L, bhim?.amountPaise)
        assertEquals("Metro Rail", bhim?.rawPayee)
    }

    @Test
    fun `insights calculator computes month over month delta and weekday weekend split`() {
        assertEquals(-25, InsightsCalculator.monthOverMonthDeltaPct(75000L, 100000L))
        assertEquals(50, InsightsCalculator.monthOverMonthDeltaPct(150000L, 100000L))
        assertNull(InsightsCalculator.monthOverMonthDeltaPct(50000L, 0L))

        val cal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 14, 12, 0, 0) // Monday
        }
        val monTs = cal.timeInMillis
        cal.set(2026, java.util.Calendar.DECEMBER, 13, 12, 0, 0) // Sunday
        val sunTs = cal.timeInMillis

        val split = InsightsCalculator.computeWeekdayWeekend(
            listOf(
                TimestampAmountRow(monTs, 30000L),
                TimestampAmountRow(sunTs, 10000L)
            )
        )
        assertEquals(30000L, split.weekdayPaise)
        assertEquals(10000L, split.weekendPaise)
        assertEquals(75, split.weekdayPct)
        assertEquals(25, split.weekendPct)
    }

    @Test
    fun `portable backup packs and unpacks encrypted passphrase and db bytes`() {
        val sampleDb = ByteArray(2048) { (it % 251).toByte() }
        val sampleKey = ByteArray(32) { (it * 7 + 3).toByte() }
        val packed = BackupAndExportManager.packPortableBackup(sampleDb, sampleKey, "my-secret-pass")

        val (unpackedKey, unpackedDb) = BackupAndExportManager.unpackPortableBackup(packed, "my-secret-pass")
        assertTrue(sampleKey.contentEquals(unpackedKey))
        assertTrue(sampleDb.contentEquals(unpackedDb))

        val wrongPwFailed = runCatching {
            BackupAndExportManager.unpackPortableBackup(packed, "wrong-pass")
        }.isFailure
        assertTrue(wrongPwFailed)
    }

    @Test
    fun `accessibility screen reader parses completed UPI screens and rejects checkout or failed screens`() {
        val phonepeSuccess = com.epen.tracker.capture.UpiAccessibilityService.parseScreenLines(
            packageName = "com.phonepe.app",
            rawLines = listOf(
                "Transaction Successful",
                "16 Dec 2026 at 09:42 PM",
                "Paid to",
                "Sri Lakshmi Traders",
                "srilakshmi@ybl",
                "₹145.00",
                "UTR: 435189012345",
                "Done"
            )
        )
        assertNotNull(phonepeSuccess)
        assertEquals(SignalChannel.SCREEN_READER, phonepeSuccess?.channel)
        assertEquals("PhonePe", phonepeSuccess?.sourceApp)
        assertEquals(14500L, phonepeSuccess?.amountPaise)
        assertEquals("Sri Lakshmi Traders", phonepeSuccess?.rawPayee)
        assertEquals("srilakshmi@ybl", phonepeSuccess?.vpa)
        assertEquals("435189012345", phonepeSuccess?.upiRefId)

        val gpaySuccess = com.epen.tracker.capture.UpiAccessibilityService.parseScreenLines(
            packageName = "com.google.android.apps.nbu.paisa.user",
            rawLines = listOf(
                "You paid ₹400",
                "To Rahul Sharma",
                "rahul@okicici",
                "Completed",
                "UPI transaction ID 612345678901",
                "Pay again"
            )
        )
        assertNotNull(gpaySuccess)
        assertEquals("GPay", gpaySuccess?.sourceApp)
        assertEquals(40000L, gpaySuccess?.amountPaise)
        assertEquals("Rahul Sharma", gpaySuccess?.rawPayee)
        assertEquals("612345678901", gpaySuccess?.upiRefId)

        val paytmSuccess = com.epen.tracker.capture.UpiAccessibilityService.parseScreenLines(
            packageName = "net.one97.paytm",
            rawLines = listOf(
                "Paid Successfully",
                "₹1,250.50",
                "To",
                "Metro Rail",
                "UPI Ref No 712345678902"
            )
        )
        assertNotNull(paytmSuccess)
        assertEquals("Paytm", paytmSuccess?.sourceApp)
        assertEquals(125050L, paytmSuccess?.amountPaise)
        assertEquals("Metro Rail", paytmSuccess?.rawPayee)
        assertEquals("712345678902", paytmSuccess?.upiRefId)

        // Reject checkout / PIN / failed / pending screens
        assertNull(
            com.epen.tracker.capture.UpiAccessibilityService.parseScreenLines(
                packageName = "com.phonepe.app",
                rawLines = listOf("Enter 6-digit UPI PIN", "Paying ₹145.00 to Sri Lakshmi Traders", "Confirm payment")
            )
        )
        assertNull(
            com.epen.tracker.capture.UpiAccessibilityService.parseScreenLines(
                packageName = "com.google.android.apps.nbu.paisa.user",
                rawLines = listOf("Proceed to pay", "₹400", "To Rahul Sharma", "Select bank account")
            )
        )
        assertNull(
            com.epen.tracker.capture.UpiAccessibilityService.parseScreenLines(
                packageName = "net.one97.paytm",
                rawLines = listOf("Payment Failed", "₹1,250.50", "To Metro Rail")
            )
        )
        assertNull(
            com.epen.tracker.capture.UpiAccessibilityService.parseScreenLines(
                packageName = "com.phonepe.app",
                rawLines = listOf("Payment Pending", "₹145.00", "Paid to Sri Lakshmi Traders")
            )
        )
    }

    @Test
    fun `quick tag notification spec renders top 3 category actions and stable ids`() {
        val signal = com.epen.tracker.domain.TransactionSignal(
            channel = SignalChannel.UPI_NOTIFICATION,
            sourceApp = "PhonePe",
            amountPaise = 24900L,
            type = TransactionType.DEBIT,
            rawPayee = "Swiggy"
        )
        val categories = listOf(
            com.epen.tracker.data.db.CategoryEntity("food", "Food & Dining", "restaurant", 0xFFEA580C),
            com.epen.tracker.data.db.CategoryEntity("groceries", "Groceries", "shopping_cart", 0xFF16A34A),
            com.epen.tracker.data.db.CategoryEntity("travel", "Travel", "directions_car", 0xFF2563EB),
            com.epen.tracker.data.db.CategoryEntity("shopping", "Shopping", "shopping_bag", 0xFF9333EA)
        )
        val spec = com.epen.tracker.overlay.QuickTagNotifier.buildSpec(
            com.epen.tracker.pipeline.OverlayRequest(
                transactionId = 42L,
                signal = signal,
                normalizedKey = "swiggy",
                displayPayee = "Swiggy",
                rankedCategories = categories
            )
        )
        assertTrue(spec.title.contains("Swiggy"))
        assertTrue(spec.text.contains("PhonePe"))
        assertEquals(3, spec.actions.size)
        assertEquals(listOf("Food", "Groceries", "Travel"), spec.actions.map { it.label })
        assertEquals(
            com.epen.tracker.overlay.QuickTagNotifier.notificationIdFor(42L),
            com.epen.tracker.overlay.QuickTagNotifier.notificationIdFor(42L)
        )
    }

    private inline fun <reified T> throwOnCall(): T =
        java.lang.reflect.Proxy.newProxyInstance(
            T::class.java.classLoader,
            arrayOf(T::class.java)
        ) { _, _, _ -> error("Unexpected DAO call in pure unit test") } as T
}

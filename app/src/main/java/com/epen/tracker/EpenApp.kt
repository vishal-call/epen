package com.epen.tracker

import android.app.Application
import android.content.Context
import com.epen.tracker.capture.ParserRegistry
import com.epen.tracker.capture.SmsReconciliationWorker
import com.epen.tracker.data.db.EpenDatabase
import com.epen.tracker.overlay.OverlayController
import com.epen.tracker.pipeline.ContactsLookup
import com.epen.tracker.pipeline.EmiReminderManager
import com.epen.tracker.pipeline.LocalIntelligenceCascade
import com.epen.tracker.pipeline.MergeWindowBuffer
import com.epen.tracker.pipeline.RecurringPatternDetector
import com.epen.tracker.pipeline.SplitReconciliationManager
import com.epen.tracker.sync.AppUpdateManager
import com.epen.tracker.sync.BackupAndExportManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val database: EpenDatabase by lazy { EpenDatabase.create(context) }
    val parserRegistry: ParserRegistry by lazy { ParserRegistry(context) }
    val contactsLookup: ContactsLookup by lazy { ContactsLookup(context) }
    val overlayController: OverlayController by lazy { OverlayController(context) }
    val emiReminderManager: EmiReminderManager by lazy {
        EmiReminderManager(database.emiReminderDao())
    }
    val splitReconciliationManager: SplitReconciliationManager by lazy {
        SplitReconciliationManager(
            transactionDao = database.transactionDao(),
            splitLinkDao = database.splitLinkDao(),
            database = database
        )
    }
    val recurringPatternDetector: RecurringPatternDetector by lazy {
        RecurringPatternDetector(
            transactionDao = database.transactionDao(),
            recurringPatternDao = database.recurringPatternDao()
        )
    }
    val appUpdateManager: AppUpdateManager by lazy { AppUpdateManager(context) }
    val backupAndExportManager: BackupAndExportManager by lazy {
        BackupAndExportManager(
            context = context,
            database = database,
            transactionDao = database.transactionDao(),
            parserRegistry = parserRegistry
        )
    }

    val cascade: LocalIntelligenceCascade by lazy {
        LocalIntelligenceCascade(
            transactionDao = database.transactionDao(),
            payeeRuleDao = database.payeeRuleDao(),
            userAccountDao = database.userAccountDao(),
            parserRegistry = parserRegistry,
            contactsLookup = contactsLookup
        )
    }

    val mergeWindowBuffer: MergeWindowBuffer by lazy {
        MergeWindowBuffer(
            transactionDao = database.transactionDao(),
            payeeRuleDao = database.payeeRuleDao(),
            categoryDao = database.categoryDao(),
            splitLinkDao = database.splitLinkDao(),
            cascade = cascade,
            emiReminderManager = emiReminderManager,
            contactsLookup = contactsLookup,
            onShowOverlay = { request ->
                overlayController.show(
                    request = request,
                    onSelectCategory = { txId, categoryId, normalizedKey, displayPayee ->
                        com.epen.tracker.overlay.QuickTagNotifier.cancel(context, txId)
                        mergeWindowBuffer.confirmOverlaySelection(
                            transactionId = txId,
                            categoryId = categoryId,
                            normalizedKey = normalizedKey,
                            displayPayee = displayPayee
                        )
                    },
                    onCreateCategoryAndTag = { txId, categoryName, normalizedKey, displayPayee ->
                        com.epen.tracker.overlay.QuickTagNotifier.cancel(context, txId)
                        val catId = categoryName.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")
                            .ifBlank { "custom_${System.currentTimeMillis()}" }
                        database.categoryDao().upsert(
                            com.epen.tracker.data.db.CategoryEntity(
                                id = catId,
                                name = categoryName.trim(),
                                iconKey = "star",
                                colorHex = 0xFF2563EB,
                                isDefault = false
                            )
                        )
                        mergeWindowBuffer.confirmOverlaySelection(
                            transactionId = txId,
                            categoryId = catId,
                            normalizedKey = normalizedKey,
                            displayPayee = displayPayee
                        )
                    }
                )
            }
        )
    }
}

class EpenApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            // Pre-warm SQLCipher, Android Keystore key, and regex registry off the main thread
            container.parserRegistry
            container.database.categoryDao().getAll()
        }
        SmsReconciliationWorker.schedule(this)
    }
}

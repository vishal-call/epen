package com.epen.tracker.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.epen.tracker.AppContainer
import com.epen.tracker.BuildConfig
import com.epen.tracker.EpenApp
import com.epen.tracker.capture.SmsReconciliationWorker
import com.epen.tracker.capture.UpiNotificationListener
import com.epen.tracker.data.db.CategoryEntity
import com.epen.tracker.data.db.CategorySpendRow
import com.epen.tracker.data.db.EmiReminderEntity
import com.epen.tracker.data.db.PayeeRuleEntity
import com.epen.tracker.data.db.SplitSuggestionRow
import com.epen.tracker.data.db.TransactionEntity
import com.epen.tracker.data.db.UserAccountEntity
import com.epen.tracker.domain.InstrumentType
import com.epen.tracker.domain.SignalChannel
import com.epen.tracker.domain.TransactionSignal
import com.epen.tracker.domain.TransactionStatus
import com.epen.tracker.domain.TransactionType
import com.epen.tracker.pipeline.EmiReminderManager
import com.epen.tracker.pipeline.PayeeNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UpiNotificationListener.requestRebindIfNeeded(this)
        val container = (application as EpenApp).container

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                EpenRootScreen(container = container)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val container = (application as EpenApp).container
        lifecycleScope.launch(Dispatchers.IO) {
            SmsReconciliationWorker.sweepRecentSmsIncremental(
                context = applicationContext,
                container = container,
                throttleMs = 5L * 60 * 1000
            )
        }
    }
}

@Composable
private fun EpenRootScreen(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }
    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var updateStatusText by remember { mutableStateOf<String?>(null) }
    var availableApkUrl by remember { mutableStateOf<String?>(null) }
    var isUpdatingApp by remember { mutableStateOf(false) }

    val transactions by container.database.transactionDao().observeFiltered(searchQuery, 200)
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())
    val needsReview by container.database.transactionDao().observeNeedsReview()
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())
    val categories by container.database.categoryDao().observeAll()
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())
    val rules by container.database.payeeRuleDao().observeAll()
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())
    val accounts by container.database.userAccountDao().observeAll()
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())
    val splitSuggestions by container.database.splitLinkDao().observeSuggestedDetails()
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())
    val recurringPatterns by container.database.recurringPatternDao().observeAll()
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())
    val emis by container.database.emiReminderDao().observeAll()
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())

    val monthStartMillis = remember {
        Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val todayStartMillis = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    val monthlySpendPaise by container.database.transactionDao().observeSpendSince(monthStartMillis)
        .distinctUntilChanged()
        .collectAsState(initial = 0L)
    val todaySpendPaise by container.database.transactionDao().observeSpendSince(todayStartMillis)
        .distinctUntilChanged()
        .collectAsState(initial = 0L)
    val ruPayCcSpendPaise by container.database.transactionDao().observeRuPayCcSpendSince(monthStartMillis)
        .distinctUntilChanged()
        .collectAsState(initial = 0L)
    val categorySpend by container.database.transactionDao().observeCategorySpendSince(monthStartMillis)
        .distinctUntilChanged()
        .collectAsState(initial = emptyList())

    val smsPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissionRefreshTick++ }

    val restoreDbLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = container.backupAndExportManager.restoreEncryptedDbFromUri(uri)
                if (res.isSuccess) {
                    android.widget.Toast.makeText(context, "Backup restored! Reloading Epen...", android.widget.Toast.LENGTH_SHORT).show()
                    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
                    if (launchIntent != null) {
                        context.startActivity(Intent.makeRestartActivityTask(launchIntent.component))
                        Runtime.getRuntime().exit(0)
                    }
                } else {
                    val msg = "Restore failed: ${res.exceptionOrNull()?.message ?: "Invalid file"}"
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val hasNotificationAccess = remember(permissionRefreshTick) { isNotificationServiceEnabled(context) }
    val hasOverlayAccess = remember(permissionRefreshTick) { Settings.canDrawOverlays(context) }
    val hasSmsAccess = remember(permissionRefreshTick) {
        if (!BuildConfig.SMS_CAPTURE_ENABLED) true
        else ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val isBatteryUnrestricted = remember(permissionRefreshTick) {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(context.packageName)
    }

    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val latestBalance = transactions.firstOrNull { it.balanceAfterPaise != null }?.balanceAfterPaise
    val dueEmisSoon = remember(emis) { emis.filter { EmiReminderManager.isDueSoon(it) } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(EpenScreenBgBrush)
            .statusBarsPadding()
    ) {
        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = {
                fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
            },
            label = "tabTransition"
        ) { tab ->
            when (tab) {
                0 -> HomeScreen(
                inr = inr,
                todaySpendPaise = todaySpendPaise,
                monthlySpendPaise = monthlySpendPaise,
                ruPayCcSpendPaise = ruPayCcSpendPaise,
                latestBalancePaise = latestBalance,
                transactions = transactions,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                categories = categories,
                categorySpend = categorySpend,
                splitSuggestions = splitSuggestions,
                dueEmisSoon = dueEmisSoon,
                totalEmisRemainingPaise = emis.filter {
                    it.lastPaidYearMonth != EmiReminderManager.currentYearMonth()
                }.sumOf { it.amountPaise },
                needsReviewCount = needsReview.size,
                hasAllPermissions = hasNotificationAccess && hasOverlayAccess && hasSmsAccess && isBatteryUnrestricted,
                onOpenReview = { selectedTab = 1 },
                onOpenEmis = { selectedTab = 2 },
                onOpenSettings = { selectedTab = 3 },
                onConfirmSplit = { suggestion ->
                    scope.launch { container.splitReconciliationManager.confirmSplit(suggestion) }
                },
                onDismissSplit = { linkId ->
                    scope.launch { container.splitReconciliationManager.dismissSplit(linkId) }
                },
                onAddCategory = { name ->
                    val catId = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")
                        .ifBlank { "custom_${System.currentTimeMillis()}" }
                    scope.launch {
                        container.database.categoryDao().upsert(
                            CategoryEntity(
                                id = catId,
                                name = name.trim(),
                                iconKey = "star",
                                colorHex = 0xFF2563EB,
                                isDefault = false
                            )
                        )
                    }
                },
                onEditTransaction = { tx, newPayee, newCategoryId ->
                    scope.launch {
                        container.database.transactionDao().updatePayeeAndCategory(
                            txId = tx.id,
                            payee = newPayee,
                            categoryId = newCategoryId,
                            status = TransactionStatus.CONFIRMED
                        )
                    }
                },
                onMarkSelfTransfer = { tx ->
                    scope.launch {
                        container.database.transactionDao().updateType(
                            txId = tx.id,
                            type = TransactionType.SELF_TRANSFER,
                            status = TransactionStatus.CONFIRMED
                        )
                    }
                },
                onDeleteTransaction = { tx ->
                    scope.launch {
                        val confirmedSplits = container.database.splitLinkDao().findConfirmedByCreditTxId(tx.id)
                        for (link in confirmedSplits) {
                            val parent = container.database.transactionDao().getById(link.parentDebitId)
                            if (parent != null) {
                                val restored = (parent.netAmountPaise + link.linkedAmountPaise)
                                    .coerceAtMost(parent.amountPaise)
                                container.database.transactionDao().updateNetAmount(parent.id, restored)
                            }
                        }
                        container.database.transactionDao().deleteById(tx.id)
                    }
                },
                onSimulatePayment = {
                    val now = System.currentTimeMillis()
                    val ref = (100000000000L + (now % 899999999999L)).toString()
                    scope.launch {
                        container.mergeWindowBuffer.submit(
                            TransactionSignal(
                                channel = SignalChannel.UPI_NOTIFICATION,
                                sourceApp = "PhonePe",
                                amountPaise = 14500L,
                                type = TransactionType.DEBIT,
                                rawPayee = "Sri Lakshmi Traders",
                                vpa = "paytmqr281005051234@paytm",
                                timestampMillis = now,
                                rawText = "Paid Rs. 145 to Sri Lakshmi Traders"
                            )
                        )
                        delay(1500)
                        container.mergeWindowBuffer.submit(
                            TransactionSignal(
                                channel = SignalChannel.BANK_SMS,
                                sourceApp = "HDFCBK",
                                amountPaise = 14500L,
                                type = TransactionType.DEBIT,
                                upiRefId = ref,
                                bankAccountLast4 = "4821",
                                bankName = "HDFCBK",
                                instrumentType = InstrumentType.SAVINGS_ACCOUNT,
                                balanceAfterPaise = 4285000L,
                                timestampMillis = now + 1500,
                                rawText = "Rs.145.00 debited from A/c XX4821 via UPI Ref $ref. Avl Bal Rs.42850.00"
                            )
                        )
                    }
                }
            )

            1 -> SwipeTriageScreen(
                pendingTransactions = needsReview,
                categories = categories,
                rules = rules,
                inr = inr,
                onConfirmCategory = { tx, category ->
                    scope.launch {
                        container.database.transactionDao().updateCategory(
                            txId = tx.id,
                            categoryId = category.id,
                            status = TransactionStatus.CONFIRMED
                        )
                        val key = tx.normalizedPayee ?: PayeeNormalizer.stableKey(tx.rawPayee, tx.vpa)
                        if (key != null) {
                            container.database.payeeRuleDao().upsert(
                                PayeeRuleEntity(
                                    normalizedKey = key,
                                    displayName = tx.rawPayee ?: tx.vpa ?: key,
                                    defaultCategoryId = category.id,
                                    autoSkipPopup = true
                                )
                            )
                        }
                    }
                },
                onMarkSelfTransfer = { tx ->
                    scope.launch {
                        container.database.transactionDao().updateType(
                            txId = tx.id,
                            type = TransactionType.SELF_TRANSFER,
                            status = TransactionStatus.CONFIRMED
                        )
                    }
                },
                onToggleAutoSkip = { key, enabled ->
                    scope.launch { container.database.payeeRuleDao().updateAutoSkip(key, enabled) }
                },
                onDeleteRule = { key ->
                    scope.launch { container.database.payeeRuleDao().deleteByKey(key) }
                }
            )

            2 -> EmiScreen(
                emis = emis,
                recurringPatterns = recurringPatterns,
                latestBalancePaise = latestBalance,
                inr = inr,
                onAddEmi = { name, type, amountPaise, dueDay ->
                    scope.launch {
                        container.database.emiReminderDao().upsert(
                            EmiReminderEntity(
                                name = name,
                                type = type,
                                amountPaise = amountPaise,
                                dueDayOfMonth = dueDay
                            )
                        )
                    }
                },
                onMarkPaid = { emi ->
                    scope.launch {
                        container.database.emiReminderDao().markPaid(
                            emi.id,
                            EmiReminderManager.currentYearMonth()
                        )
                    }
                },
                onSnooze1Day = { emi ->
                    scope.launch {
                        container.database.emiReminderDao().snooze(
                            emi.id,
                            System.currentTimeMillis() + 24L * 60 * 60 * 1000
                        )
                    }
                },
                onDeleteEmi = { id ->
                    scope.launch { container.database.emiReminderDao().deleteById(id) }
                },
                onAdoptRecurring = { p ->
                    scope.launch {
                        container.database.emiReminderDao().upsert(
                            EmiReminderEntity(
                                name = p.normalizedPayee,
                                type = "Bill",
                                amountPaise = p.avgAmountPaise,
                                dueDayOfMonth = p.expectedDayOfMonth
                            )
                        )
                    }
                }
            )

            3 -> AccountsAndSetupScreen(
                accounts = accounts,
                hasNotificationAccess = hasNotificationAccess,
                hasOverlayAccess = hasOverlayAccess,
                hasSmsAccess = hasSmsAccess,
                isBatteryUnrestricted = isBatteryUnrestricted,
                smsCaptureEnabled = BuildConfig.SMS_CAPTURE_ENABLED,
                onRequestNotification = {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                },
                onRequestOverlay = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                },
                onRequestSms = {
                    if (hasSmsAccess) {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    } else {
                        val perms = buildList {
                            add(Manifest.permission.RECEIVE_SMS)
                            add(Manifest.permission.READ_SMS)
                            add(Manifest.permission.READ_CONTACTS)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        smsPermissionsLauncher.launch(perms)
                    }
                },
                onRequestBattery = {
                    if (isBatteryUnrestricted) {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } else {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                },
                onAddAccount = { label, bank, last4, vpa, instrument ->
                    scope.launch {
                        container.database.userAccountDao().upsert(
                            UserAccountEntity(
                                label = label,
                                bankName = bank,
                                accountLast4 = last4,
                                vpa = vpa,
                                instrumentType = instrument
                            )
                        )
                    }
                },
                onDeleteAccount = { id ->
                    scope.launch { container.database.userAccountDao().deleteById(id) }
                },
                onExportCsv = {
                    scope.launch {
                        val uri = container.backupAndExportManager.exportCsvToUri()
                        container.backupAndExportManager.launchShareIntent(uri, "text/csv", "Export Epen CSV")
                    }
                },
                onBackupEncryptedDb = {
                    scope.launch {
                        val uri = container.backupAndExportManager.exportEncryptedDbToUri()
                        container.backupAndExportManager.launchShareIntent(
                            uri,
                            "application/octet-stream",
                            "Save Encrypted Epen Backup"
                        )
                    }
                },
                onRestoreEncryptedDb = {
                    restoreDbLauncher.launch(arrayOf("*/*"))
                },
                onRunSweepNow = {
                    WorkManager.getInstance(context).enqueue(
                        OneTimeWorkRequestBuilder<SmsReconciliationWorker>().build()
                    )
                },
                onUpdateRegexUrl = { url ->
                    scope.launch {
                        container.backupAndExportManager.updateRegexConfigFromUrl(url)
                    }
                },
                appVersionLabel = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                initialUpdateSource = remember { container.appUpdateManager.getSavedSource() },
                updateStatusText = updateStatusText,
                availableApkUrl = availableApkUrl,
                isCheckingOrDownloading = isUpdatingApp,
                onCheckAppUpdate = { source ->
                    scope.launch {
                        isUpdatingApp = true
                        val res = container.appUpdateManager.checkForUpdate(source)
                        isUpdatingApp = false
                        res.onSuccess { info ->
                            if (info.isNewer) {
                                availableApkUrl = info.apkUrl
                                updateStatusText = "Update ${info.versionName} available! Tap below to install."
                            } else {
                                availableApkUrl = null
                                updateStatusText = "You're on the latest version (v${BuildConfig.VERSION_NAME}) ✓"
                            }
                        }.onFailure { err ->
                            availableApkUrl = null
                            updateStatusText = err.message ?: "Update check failed"
                        }
                    }
                },
                onInstallAppUpdate = { apkUrl ->
                    scope.launch {
                        isUpdatingApp = true
                        val res = container.appUpdateManager.downloadAndInstallApk(apkUrl)
                        isUpdatingApp = false
                        res.onSuccess { launched ->
                            if (!launched) {
                                updateStatusText = "Allow 'Install unknown apps' for Epen, then tap again."
                            }
                        }.onFailure { err ->
                            updateStatusText = err.message ?: "Download failed"
                        }
                    }
                }
            )
            }
        }

        // Floating Glassy Pill Bottom Navigation Dock
        FloatingPillNav(
            selectedTab = selectedTab,
            reviewCount = needsReview.size,
            emiDueCount = dueEmisSoon.size,
            onSelect = { selectedTab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp)
        )
    }
}

@Composable
private fun FloatingPillNav(
    selectedTab: Int,
    reviewCount: Int,
    emiDueCount: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .shadow(16.dp, RoundedCornerShape(999.dp))
            .border(1.dp, CredBorder, RoundedCornerShape(999.dp)),
        shape = RoundedCornerShape(999.dp),
        color = CredCharcoalCard.copy(alpha = 0.96f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillNavItem(Icons.Default.PieChart, "Home", selectedTab == 0, 0) { onSelect(0) }
            PillNavItem(Icons.Default.SwapVert, "Review", selectedTab == 1, reviewCount) { onSelect(1) }
            PillNavItem(Icons.Default.CalendarMonth, "EMIs", selectedTab == 2, emiDueCount) { onSelect(2) }
            PillNavItem(Icons.Default.Settings, "Settings", selectedTab == 3, 0) { onSelect(3) }
        }
    }
}

@Composable
private fun PillNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(if (selected) CredMint else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        BadgedBox(
            badge = {
                if (badgeCount > 0) {
                    Badge(containerColor = Color(0xFFEF4444)) {
                        Text("$badgeCount", color = Color.White, fontSize = 9.sp)
                    }
                }
            }
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) CredObsidianBg else CredMutedText,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun HomeScreen(
    inr: NumberFormat,
    todaySpendPaise: Long,
    monthlySpendPaise: Long,
    ruPayCcSpendPaise: Long,
    latestBalancePaise: Long?,
    transactions: List<TransactionEntity>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    categories: List<CategoryEntity>,
    categorySpend: List<CategorySpendRow>,
    splitSuggestions: List<SplitSuggestionRow>,
    dueEmisSoon: List<EmiReminderEntity>,
    totalEmisRemainingPaise: Long,
    needsReviewCount: Int,
    hasAllPermissions: Boolean,
    onOpenReview: () -> Unit,
    onOpenEmis: () -> Unit,
    onOpenSettings: () -> Unit,
    onConfirmSplit: (SplitSuggestionRow) -> Unit,
    onDismissSplit: (Long) -> Unit,
    onAddCategory: (String) -> Unit,
    onEditTransaction: (TransactionEntity, String, String) -> Unit,
    onMarkSelfTransfer: (TransactionEntity) -> Unit,
    onDeleteTransaction: (TransactionEntity) -> Unit,
    onSimulatePayment: () -> Unit
) {
    var showBalance by remember { mutableStateOf(false) }
    var showAllCategories by remember { mutableStateOf(false) }
    var showNotificationsSheet by remember { mutableStateOf(false) }
    var dismissedAlerts by remember { mutableStateOf(false) }
    var activeCategoryFilter by remember { mutableStateOf<String?>(null) }
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var editingTx by remember { mutableStateOf<TransactionEntity?>(null) }

    val spendByCat = remember(categorySpend) { categorySpend.associate { it.categoryId to it.totalPaise } }
    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val filteredTxs = remember(transactions, activeCategoryFilter, searchQuery) {
        val q = searchQuery.trim().lowercase()
        transactions.filter { tx ->
            val catOk = activeCategoryFilter == null || (tx.categoryId ?: "other") == activeCategoryFilter
            val searchOk = q.isEmpty() ||
                (tx.rawPayee?.lowercase()?.contains(q) == true) ||
                (tx.vpa?.lowercase()?.contains(q) == true) ||
                tx.sourceApp.lowercase().contains(q) ||
                (tx.categoryId?.let { categoryMap[it]?.name?.lowercase()?.contains(q) } == true) ||
                ((tx.netAmountPaise / 100.0).toString().contains(q))
            catOk && searchOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Editorial Header + Glassy Blue Hero Card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column {
                        Text(
                            text = "EPEN • OFFLINE UPI",
                            color = CredMutedText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "YOUR TOTAL",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.4).sp,
                            lineHeight = 23.sp
                        )
                        Text(
                            text = "SPENDS",
                            color = CredMutedText,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = (-0.4).sp,
                            lineHeight = 23.sp
                        )
                    }
                    val alertCount = if (dismissedAlerts) 0 else {
                        dueEmisSoon.size +
                            splitSuggestions.size +
                            (if (needsReviewCount > 0) 1 else 0) +
                            (if (!hasAllPermissions) 1 else 0)
                    }
                    Surface(
                        color = CredCharcoalCard,
                        border = BorderStroke(1.dp, CredBorder),
                        shape = CircleShape,
                        modifier = Modifier
                            .size(40.dp)
                            .clickable { showNotificationsSheet = true }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            BadgedBox(
                                badge = {
                                    if (alertCount > 0) {
                                        Badge(containerColor = Color(0xFFEF4444)) {
                                            Text("$alertCount", color = Color.White, fontSize = 9.sp)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Notifications,
                                    contentDescription = "Notifications",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.White)
                        .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(22.dp))
                        .padding(18.dp)
                ) {
                    val creditsPaise = remember(transactions) {
                        transactions.filter { it.type == TransactionType.CREDIT }.sumOf { it.amountPaise }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "MONTHLY SPEND",
                                color = Color(0xFF64748B),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = Color(0xFFF1F5F9),
                                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "THIS MONTH",
                                        color = Color(0xFF0F172A),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showBalance = !showBalance },
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFF1F5F9))
                                ) {
                                    Icon(
                                        imageVector = if (showBalance) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle balance",
                                        tint = Color(0xFF0F172A),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        Text(
                            text = inr.format(monthlySpendPaise / 100.0),
                            color = Color(0xFF0F172A),
                            fontSize = 31.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.6).sp
                        )
                        Text(
                            text = if (showBalance && latestBalancePaise != null) {
                                "Last Bank Bal: ${inr.format(latestBalancePaise / 100.0)}"
                            } else {
                                "Bank Balance: ••••••"
                            },
                            color = Color(0xFF64748B),
                            fontSize = 11.sp
                        )

                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(Color.White.copy(alpha = 0.18f))
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HeroMetricCol("TODAY", formatCompactInr(todaySpendPaise, inr), Color(0xFF4ADE80), Modifier.weight(1f))
                            HeroMetricCol("CREDITS", "+${formatCompactInr(creditsPaise, inr)}", Color(0xFF38BDF8), Modifier.weight(1f))
                            HeroMetricCol("EMIs LEFT", formatCompactInr(totalEmisRemainingPaise, inr), Color(0xFFFBBF24), Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Compact EMI Due-Soon Banner
        if (dueEmisSoon.isNotEmpty()) {
            val topDue = dueEmisSoon.first()
            val diff = EmiReminderManager.daysUntilDue(topDue.dueDayOfMonth)
            val dueText = if (diff == 0) "Due Today" else "Due Tomorrow (${topDue.dueDayOfMonth}th)"
            val lowBal = latestBalancePaise != null && latestBalancePaise < topDue.amountPaise
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF1F5F9)),
                    border = BorderStroke(1.dp, Color(0xFFCBD5E1)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clickable(onClick = onOpenEmis)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "⏰ $dueText: ${topDue.name}",
                                color = Color(0xFF0F172A),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "${inr.format(topDue.amountPaise / 100.0)}${if (lowBal) " • ⚠️ Low balance" else ""}",
                                color = Color(0xFF475569),
                                fontSize = 11.sp
                            )
                        }
                        Text("View →", color = Color(0xFF1E293B), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        // RuPay Credit Card Tracker
        if (ruPayCcSpendPaise > 0L) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF5F6F8)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("RuPay Credit Card on UPI", color = Color(0xFF1D4ED8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("Unbilled cycle spend", color = Color(0xFF6B7280), fontSize = 11.sp)
                        }
                        Text(inr.format(ruPayCcSpendPaise / 100.0), color = Color(0xFF111318), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
            }
        }

        // Split Suggestions
        if (splitSuggestions.isNotEmpty()) {
            items(splitSuggestions, key = { it.linkId }) { s ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF0FDF4)),
                    border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Link ${inr.format(s.linkedAmountPaise / 100.0)} from ${s.creditPayee ?: "Friend"} to ${inr.format(s.parentAmountPaise / 100.0)} ${s.parentPayee ?: "Expense"}?",
                            color = Color(0xFF111318),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onConfirmSplit(s) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                                modifier = Modifier.weight(1f)
                            ) { Text("Link Split", color = Color.White) }
                            OutlinedButton(onClick = { onDismissSplit(s.linkId) }, modifier = Modifier.weight(1f)) {
                                Text("Ignore")
                            }
                        }
                    }
                }
            }
        }

        // 2-Column Categories Grid (Tap to filter)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Categories", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (categories.size > 4) {
                            Text(
                                text = if (showAllCategories) "Show Less ▴" else "More (${categories.size - 4}) ▾",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CredMint,
                                modifier = Modifier.clickable { showAllCategories = !showAllCategories }
                            )
                        }
                        Text(
                            "Saved →",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CredMutedText,
                            modifier = Modifier.clickable(onClick = onOpenReview)
                        )
                    }
                }

                val visibleCats = if (showAllCategories) categories else categories.take(4)
                visibleCats.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { cat ->
                            val amt = spendByCat[cat.id] ?: 0L
                            val pct = if (monthlySpendPaise > 0L) ((amt * 100.0) / monthlySpendPaise).toInt() else 0
                            val selected = activeCategoryFilter == cat.id
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (selected) Color(0xFFF8FAFF) else Color.White)
                                    .border(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) Color(0xFF2563EB) else Color(0xFFE2E8F0),
                                        shape = RoundedCornerShape(16.dp)
                                    )
                                    .clickable {
                                        activeCategoryFilter = if (selected) null else cat.id
                                    }
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(cat.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFF64748B), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(inr.format(amt / 100.0), fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF0F172A))
                                    Text("$pct% of spend", fontSize = 11.sp, color = if (pct > 40) Color(0xFFDC2626) else Color(0xFF16A34A))
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                    }
                }

                Surface(
                    color = CredCharcoalCard,
                    border = BorderStroke(1.dp, CredBorder),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAddCategoryDialog = true }
                ) {
                    Text(
                        text = "+ Add New Category",
                        color = CredMint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(vertical = 11.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }

        // Recent Transactions Header + Simulate
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = activeCategoryFilter?.let { categoryMap[it]?.name ?: it } ?: "Recent Transactions",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
                Text(
                    text = if (activeCategoryFilter != null) "Show All ✕" else "+ Simulate",
                    color = CredMint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable {
                        if (activeCategoryFilter != null) activeCategoryFilter = null
                        else onSimulatePayment()
                    }
                )
            }
        }

        // Instant Search Bar
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("Search payee, category, or amount...", fontSize = 13.sp, color = Color(0xFF64748B)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF64748B), modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", tint = Color(0xFF64748B), modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )
        }

        items(filteredTxs, key = { it.id }) { tx ->
            val dismissState = rememberSwipeToDismissBoxState(
                confirmValueChange = { value ->
                    if (value == SwipeToDismissBoxValue.EndToStart) {
                        onDeleteTransaction(tx)
                        true
                    } else {
                        false
                    }
                }
            )
            SwipeToDismissBox(
                state = dismissState,
                enableDismissFromStartToEnd = false,
                enableDismissFromEndToStart = true,
                backgroundContent = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFDC2626))
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete",
                            tint = Color.White
                        )
                    }
                }
            ) {
                TransactionRow(
                    tx = tx,
                    categoryName = tx.categoryId?.let { categoryMap[it]?.name ?: it },
                    inr = inr,
                    onClick = { editingTx = tx }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(104.dp)) }
    }

    if (showNotificationsSheet) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x730F172A))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = { showNotificationsSheet = false }
                ),
            contentAlignment = Alignment.TopCenter
        ) {
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp),
                shadowElevation = 16.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Notifications", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (dismissedAlerts) "Reset" else "Clear All",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF475569),
                                modifier = Modifier.clickable { dismissedAlerts = !dismissedAlerts }
                            )
                            Text(
                                text = "✕",
                                fontSize = 16.sp,
                                color = Color(0xFF64748B),
                                modifier = Modifier.clickable { showNotificationsSheet = false }
                            )
                        }
                    }

                    if (!dismissedAlerts) {
                        dueEmisSoon.forEach { emi ->
                            val diff = EmiReminderManager.daysUntilDue(emi.dueDayOfMonth)
                            val whenTxt = if (diff == 0) "Due Today" else "Due Tomorrow (${emi.dueDayOfMonth}th)"
                            val low = latestBalancePaise != null && latestBalancePaise < emi.amountPaise
                            NotificationAlertRow(
                                title = "⏰ $whenTxt: ${emi.name}",
                                subtitle = "${inr.format(emi.amountPaise / 100.0)}${if (low) " • ⚠️ Low balance" else ""}",
                                onClick = {
                                    showNotificationsSheet = false
                                    onOpenEmis()
                                }
                            )
                        }
                        splitSuggestions.forEach { s ->
                            NotificationAlertRow(
                                title = "💸 Split Match: ${s.creditPayee ?: "Friend"}",
                                subtitle = "Link ${inr.format(s.linkedAmountPaise / 100.0)} to ${s.parentPayee ?: "Expense"}?",
                                onClick = {
                                    onConfirmSplit(s)
                                    showNotificationsSheet = false
                                }
                            )
                        }
                        if (needsReviewCount > 0) {
                            NotificationAlertRow(
                                title = "📝 $needsReviewCount payment waiting in Review",
                                subtitle = "Tap to quick-tag & save rule",
                                onClick = {
                                    showNotificationsSheet = false
                                    onOpenReview()
                                }
                            )
                        }
                        NotificationAlertRow(
                            title = if (hasAllPermissions) "🛡️ UPI & Bank SMS Capture Active" else "⚠️ Background Permissions Needed",
                            subtitle = if (hasAllPermissions) "Listeners healthy" else "Tap to complete Setup in Settings",
                            onClick = {
                                showNotificationsSheet = false
                                onOpenSettings()
                            }
                        )
                    } else {
                        Text(
                            "All caught up — no new alerts.",
                            color = Color(0xFF64748B),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                }
            }
        }
    }

    if (showAddCategoryDialog) {
        var newName by remember { mutableStateOf("") }
        ModalBottomSheet(onDismissRequest = { showAddCategoryDialog = false }, containerColor = Color.White) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("New Category", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111318))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("e.g. Subscriptions, Gym, Gifts") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showAddCategoryDialog = false }, modifier = Modifier.weight(1f)) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            if (newName.isNotBlank()) {
                                onAddCategory(newName.trim())
                                showAddCategoryDialog = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                        modifier = Modifier.weight(1f)
                    ) { Text("Save", color = Color.White) }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    editingTx?.let { tx ->
        var editedPayee by remember(tx.id) { mutableStateOf(tx.rawPayee ?: tx.vpa ?: tx.sourceApp) }
        ModalBottomSheet(onDismissRequest = { editingTx = null }, containerColor = Color.White) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Edit Payment • ${inr.format(tx.amountPaise / 100.0)}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111318)
                )
                OutlinedTextField(
                    value = editedPayee,
                    onValueChange = { editedPayee = it },
                    label = { Text("Payee Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.forEach { cat ->
                        val active = tx.categoryId == cat.id
                        Surface(
                            color = if (active) Color(0xFFEFF6FF) else Color(0xFFF9FAFB),
                            border = BorderStroke(1.dp, if (active) Color(0xFF2563EB) else Color(0xFFE5E7EB)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.clickable {
                                onEditTransaction(tx, editedPayee.trim().ifBlank { tx.sourceApp }, cat.id)
                                editingTx = null
                            }
                        ) {
                            Text(
                                text = cat.name,
                                color = Color(0xFF111318),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        onMarkSelfTransfer(tx)
                        editingTx = null
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Mark as Self-Transfer")
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun TransactionRow(
    tx: TransactionEntity,
    categoryName: String?,
    inr: NumberFormat,
    onClick: () -> Unit
) {
    val amountColor = when (tx.type) {
        TransactionType.CREDIT -> Color(0xFF16A34A)
        TransactionType.SELF_TRANSFER, TransactionType.REVERSED -> Color(0xFF64748B)
        TransactionType.DEBIT -> Color(0xFF0F172A)
    }
    GlassContainer(
        cornerRadius = 14.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = tx.rawPayee ?: tx.vpa ?: tx.sourceApp,
                    color = Color(0xFF0F172A),
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildList {
                    add(tx.sourceApp)
                    tx.bankAccountLast4?.let { add("XX$it") }
                    if (tx.instrumentType == InstrumentType.RUPAY_CREDIT_CARD) add("RuPay CC")
                    categoryName?.let { add(it) }
                    if (tx.type == TransactionType.SELF_TRANSFER) add("Self-Transfer")
                    if (tx.type == TransactionType.REVERSED) add("Reversed")
                    if (tx.status == TransactionStatus.NEEDS_REVIEW) add("Needs Review")
                }.joinToString(" • ")
                Text(
                    text = meta,
                    color = Color(0xFF6B7280),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = inr.format(tx.netAmountPaise / 100.0),
                    color = amountColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                if (tx.netAmountPaise != tx.amountPaise) {
                    Text(
                        text = "raw ${inr.format(tx.amountPaise / 100.0)}",
                        color = Color(0xFF9CA3AF),
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationAlertRow(title: String, subtitle: String, onClick: () -> Unit) {
    GlassContainer(
        cornerRadius = 14.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF0F172A))
                Text(subtitle, fontSize = 11.sp, color = Color(0xFF64748B))
            }
            Text("→", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569))
        }
    }
}

@Composable
private fun HeroMetricCol(label: String, value: String, barColor: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 3.dp, height = 28.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(barColor)
        )
        Column {
            Text(
                text = label,
                color = Color(0xFF64748B),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = value,
                color = Color(0xFF0F172A),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatCompactInr(paise: Long, inr: NumberFormat): String =
    inr.format(paise / 100.0).replace(".00", "")

private fun isNotificationServiceEnabled(context: Context): Boolean {
    val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        ?: return false
    val cn = ComponentName(context, UpiNotificationListener::class.java).flattenToString()
    return flat.split(":").any { it.equals(cn, ignoreCase = true) }
}

package com.epen.tracker.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epen.tracker.data.db.UserAccountEntity
import com.epen.tracker.domain.InstrumentType

@Composable
fun AccountsAndSetupScreen(
    accounts: List<UserAccountEntity>,
    hasNotificationAccess: Boolean,
    hasOverlayAccess: Boolean,
    hasSmsAccess: Boolean,
    hasAccessibilityAccess: Boolean,
    isBatteryUnrestricted: Boolean,
    smsCaptureEnabled: Boolean,
    onRequestNotification: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestSms: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestBattery: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onAddAccount: (label: String, bank: String, last4: String?, vpa: String?, instrument: InstrumentType) -> Unit,
    onDeleteAccount: (Long) -> Unit,
    onExportCsv: () -> Unit,
    onBackupEncryptedDb: () -> Unit,
    onRestoreEncryptedDb: () -> Unit,
    onRunSweepNow: () -> Unit,
    onUpdateRegexUrl: (String) -> Unit,
    appVersionLabel: String,
    initialUpdateSource: String,
    updateStatusText: String?,
    availableApkUrl: String?,
    isCheckingOrDownloading: Boolean,
    onCheckAppUpdate: (String) -> Unit,
    onInstallAppUpdate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var label by remember { mutableStateOf("") }
    var bank by remember { mutableStateOf("") }
    var last4 by remember { mutableStateOf("") }
    var vpa by remember { mutableStateOf("") }
    var isRuPayCc by remember { mutableStateOf(false) }
    var regexUrl by remember { mutableStateOf("") }
    var updateSource by remember(initialUpdateSource) { mutableStateOf(initialUpdateSource) }
    var restrictedDialogTarget by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    restrictedDialogTarget?.let { (permTitle, openPermSettings) ->
        AlertDialog(
            onDismissRequest = { restrictedDialogTarget = null },
            containerColor = Color.White,
            titleContentColor = Color(0xFF0F172A),
            textContentColor = Color(0xFF334155),
            title = {
                Text("Unlock $permTitle", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Android 13+ blocks sideloaded apps from sensitive toggles until you approve them once in App Info.",
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Text(
                        "1. Tap \"Open Settings\" and try turning on the switch once (if it says Restricted setting).\n" +
                            "2. Tap \"Open App Info (⋮)\" -> tap ⋮ (top-right) -> \"Allow restricted settings\", then enable it.",
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = Color(0xFF0F172A)
                    )
                    OutlinedButton(
                        onClick = {
                            restrictedDialogTarget = null
                            onOpenAppInfo()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Open App Info (⋮ -> Allow restricted settings)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        restrictedDialogTarget = null
                        openPermSettings()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CredMint)
                ) {
                    Text("Open Settings", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { restrictedDialogTarget = null }) {
                    Text("Close", color = Color(0xFF64748B))
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(8.dp))
            Text("Settings", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                "Own VPAs, RuPay CC, Permissions & Backup",
                color = Color(0xFFCBD5E1),
                fontSize = 12.sp
            )
        }

        item {
            SettingsSectionHeader("ADD OWN ACCOUNT / VPA")
            Spacer(modifier = Modifier.height(6.dp))
            GlassContainer(
                cornerRadius = 18.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    UnderlineInputField(
                        label = "Label",
                        value = label,
                        onValueChange = { label = it },
                        placeholder = "e.g. IDFC Savings / Tata Neu CC"
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        UnderlineInputField(
                            label = "Bank",
                            value = bank,
                            onValueChange = { bank = it },
                            placeholder = "HDFC / SBI",
                            modifier = Modifier.weight(1f)
                        )
                        UnderlineInputField(
                            label = "Last 4",
                            value = last4,
                            onValueChange = { if (it.length <= 4) last4 = it },
                            placeholder = "4821",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    UnderlineInputField(
                        label = "Own UPI ID (optional)",
                        value = vpa,
                        onValueChange = { vpa = it },
                        placeholder = "name@okaxis"
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("RuPay Credit Card on UPI", color = Color(0xFF0F172A), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Switch(checked = isRuPayCc, onCheckedChange = { isRuPayCc = it })
                    }
                    Button(
                        onClick = {
                            if (label.isNotBlank()) {
                                onAddAccount(
                                    label.trim(),
                                    bank.trim().ifBlank { "Bank" },
                                    last4.trim().takeIf { it.length == 4 },
                                    vpa.trim().takeIf { it.contains("@") },
                                    if (isRuPayCc) InstrumentType.RUPAY_CREDIT_CARD else InstrumentType.SAVINGS_ACCOUNT
                                )
                                label = ""
                                bank = ""
                                last4 = ""
                                vpa = ""
                                isRuPayCc = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = CredMint),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Text("Save Account", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
        }

        items(accounts, key = { it.id }) { acc ->
            GlassContainer(
                cornerRadius = 16.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(acc.label, color = Color(0xFF0F172A), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        val details = listOfNotNull(
                            acc.bankName,
                            acc.accountLast4?.let { "XX$it" },
                            acc.vpa,
                            if (acc.instrumentType == InstrumentType.RUPAY_CREDIT_CARD) "RuPay CC" else "Savings"
                        ).joinToString(" • ")
                        Text(details, color = CredMutedText, fontSize = 12.sp)
                    }
                    IconButton(onClick = { onDeleteAccount(acc.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFF6B7280))
                    }
                }
            }
        }

        item {
            val totalChecks = if (smsCaptureEnabled) 5 else 3
            val activeChecks = listOfNotNull(
                hasNotificationAccess,
                hasOverlayAccess,
                if (smsCaptureEnabled) hasSmsAccess else null,
                if (smsCaptureEnabled) hasAccessibilityAccess else null,
                isBatteryUnrestricted
            ).count { it }
            val allActive = activeChecks == totalChecks

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsSectionHeader("OEM SURVIVAL CHECKLIST")
                Surface(
                    color = if (allActive) Color(0xFFDCFCE7) else Color(0xFFFEF3C7),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "$activeChecks/$totalChecks Active",
                        color = if (allActive) Color(0xFF166534) else Color(0xFFB45309),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            GlassContainer(
                cornerRadius = 18.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SetupChecklistRow(
                        icon = Icons.Default.NotificationsActive,
                        title = "Notification Access",
                        subtitle = "Capture PhonePe, GPay & Paytm",
                        granted = hasNotificationAccess,
                        onClick = {
                            if (smsCaptureEnabled && !hasNotificationAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                restrictedDialogTarget = "Notification Access" to onRequestNotification
                            } else {
                                onRequestNotification()
                            }
                        }
                    )
                    HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(horizontal = 14.dp))
                    SetupChecklistRow(
                        icon = Icons.Default.Layers,
                        title = "Display Over Other Apps",
                        subtitle = "1-tap semicircle quick tag",
                        granted = hasOverlayAccess,
                        onClick = onRequestOverlay
                    )
                    if (smsCaptureEnabled) {
                        HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(horizontal = 14.dp))
                        SetupChecklistRow(
                            icon = Icons.Default.Sms,
                            title = "SMS & Contacts",
                            subtitle = "Bank balance & UTR enrichment",
                            granted = hasSmsAccess,
                            onClick = onRequestSms
                        )
                        HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(horizontal = 14.dp))
                        SetupChecklistRow(
                            icon = Icons.Default.Visibility,
                            title = "Screen Reader Fallback (Optional)",
                            subtitle = "Capture even if notifications & SMS are OFF",
                            granted = hasAccessibilityAccess,
                            onClick = {
                                if (!hasAccessibilityAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    restrictedDialogTarget = "Screen Reader Fallback" to onRequestAccessibility
                                } else {
                                    onRequestAccessibility()
                                }
                            }
                        )
                    }
                    HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(horizontal = 14.dp))
                    SetupChecklistRow(
                        icon = Icons.Default.BatteryChargingFull,
                        title = "Unrestricted Battery (Optional)",
                        subtitle = "Optional • Recommended for Vivo/Xiaomi",
                        granted = isBatteryUnrestricted,
                        onClick = onRequestBattery
                    )
                }
            }
        }

        item {
            SettingsSectionHeader("BACKUP, EXPORT & RESILIENCE")
            Spacer(modifier = Modifier.height(6.dp))
            GlassContainer(
                cornerRadius = 18.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsActionRow(
                        icon = Icons.Default.FileDownload,
                        iconTint = Color(0xFFEA580C),
                        label = "Export CSV",
                        onClick = onExportCsv
                    )
                    HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(horizontal = 14.dp))
                    SettingsActionRow(
                        icon = Icons.Default.Backup,
                        iconTint = CredMint,
                        label = "Backup DB",
                        onClick = onBackupEncryptedDb
                    )
                    HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(horizontal = 14.dp))
                    SettingsActionRow(
                        icon = Icons.Default.Restore,
                        iconTint = Color(0xFFD97706),
                        label = "Restore Encrypted DB (.db.enc)",
                        onClick = onRestoreEncryptedDb
                    )
                    HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(horizontal = 14.dp))
                    SettingsActionRow(
                        icon = Icons.Default.Refresh,
                        iconTint = Color(0xFF0284C7),
                        label = "Run SMS Sweep & Recurring Scan",
                        onClick = onRunSweepNow
                    )
                }
            }
        }

        item {
            GlassContainer(
                cornerRadius = 18.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    UnderlineInputField(
                        label = "Remote parser_registry.json URL",
                        value = regexUrl,
                        onValueChange = { regexUrl = it },
                        placeholder = "https://"
                    )
                    Button(
                        onClick = {
                            if (regexUrl.startsWith("https://")) {
                                onUpdateRegexUrl(regexUrl.trim())
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = CredMint),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Text("Update Regex Templates", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
        }

        if (smsCaptureEnabled) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingsSectionHeader("APP UPDATES (GITHUB RELEASES)")
                    Text(
                        text = appVersionLabel,
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                GlassContainer(
                    cornerRadius = 18.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        UnderlineInputField(
                            label = "GitHub Repo (owner/repo) or version.json URL",
                            value = updateSource,
                            onValueChange = { updateSource = it },
                            placeholder = "e.g. vishal/epen"
                        )
                        if (!updateStatusText.isNullOrBlank()) {
                            Text(
                                text = updateStatusText,
                                color = if (availableApkUrl != null) Color(0xFF16A34A) else CredMutedText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (availableApkUrl != null) {
                            Button(
                                onClick = { onInstallAppUpdate(availableApkUrl) },
                                enabled = !isCheckingOrDownloading,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.fillMaxWidth().height(46.dp)
                            ) {
                                Text(
                                    text = if (isCheckingOrDownloading) "Downloading APK..." else "Download & Install Update",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        } else {
                            Button(
                                onClick = { onCheckAppUpdate(updateSource) },
                                enabled = !isCheckingOrDownloading,
                                colors = ButtonDefaults.buttonColors(containerColor = CredMint),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.fillMaxWidth().height(46.dp)
                            ) {
                                Text(
                                    text = if (isCheckingOrDownloading) "Checking..." else "Check for Updates",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(104.dp)) }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        color = Color(0xFF94A3B8),
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun UnderlineInputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, color = CredMutedText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = Color(0xFF0F172A), fontSize = 14.sp, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(CredMint),
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    if (value.isEmpty()) {
                        Text(placeholder, color = Color(0xFF94A3B8), fontSize = 14.sp)
                    }
                    inner()
                }
            }
        )
        HorizontalDivider(color = Color(0xFFCBD5E1), thickness = 1.dp)
    }
}

@Composable
fun SetupChecklistRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (granted) Color(0xFFDCFCE7) else Color(0xFFEFF6FF)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (granted) Color(0xFF16A34A) else CredMint,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color(0xFF0F172A), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = CredMutedText, fontSize = 11.sp)
        }
        Switch(
            checked = granted,
            onCheckedChange = { onClick() }
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(iconTint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
        }
        Text(label, color = Color(0xFF0F172A), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Color(0xFF94A3B8),
            modifier = Modifier.size(18.dp)
        )
    }
}

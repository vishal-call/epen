package com.epen.tracker.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epen.tracker.data.db.EmiReminderEntity
import com.epen.tracker.data.db.RecurringPatternEntity
import com.epen.tracker.pipeline.EmiReminderManager
import java.text.NumberFormat
import java.util.Calendar
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class EmiFilter { UPCOMING, PAID, ALL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmiScreen(
    emis: List<EmiReminderEntity>,
    recurringPatterns: List<RecurringPatternEntity>,
    latestBalancePaise: Long?,
    inr: NumberFormat,
    onAddEmi: (name: String, type: String, amountPaise: Long, dueDay: Int) -> Unit,
    onMarkPaid: (EmiReminderEntity) -> Unit,
    onSnooze1Day: (EmiReminderEntity) -> Unit,
    onDeleteEmi: (Long) -> Unit,
    onAdoptRecurring: (RecurringPatternEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var filter by remember { mutableStateOf(EmiFilter.UPCOMING) }
    var showAddSheet by remember { mutableStateOf(false) }

    val now = System.currentTimeMillis()
    val currentYm = remember { EmiReminderManager.currentYearMonth(now) }
    val todayDay = remember { Calendar.getInstance().get(Calendar.DAY_OF_MONTH) }

    val totalMonthly = emis.sumOf { it.amountPaise }
    val paidTotal = emis.filter { it.lastPaidYearMonth == currentYm }.sumOf { it.amountPaise }
    val remaining = (totalMonthly - paidTotal).coerceAtLeast(0L)
    val paidPct = if (totalMonthly > 0L) ((paidTotal * 100.0) / totalMonthly).toInt().coerceIn(0, 100) else 0

    val filtered = remember(emis, filter, currentYm) {
        emis.filter {
            when (filter) {
                EmiFilter.UPCOMING -> it.lastPaidYearMonth != currentYm
                EmiFilter.PAID -> it.lastPaidYearMonth == currentYm
                EmiFilter.ALL -> true
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("EMIs & Bills", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("1-day-before alerts • Auto-completes on pay", fontSize = 12.sp, color = Color(0xFFCBD5E1), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = { showAddSheet = true },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CredMint)
                ) {
                    Text("+ Add EMI", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        // Monthly Commitments Hero Card with 180° Arc Gauge
        item {
            val animatedPct by animateFloatAsState(
                targetValue = paidPct / 100f,
                animationSpec = tween(durationMillis = 450),
                label = "emiArcProgress"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.White)
                    .border(1.dp, CredBorder, RoundedCornerShape(22.dp))
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "MONTHLY COMMITMENTS",
                            color = CredMutedText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        Surface(
                            color = Color(0xFFF8FAFC),
                            border = BorderStroke(1.dp, CredBorder),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "$paidPct% Paid",
                                color = Color(0xFF0F172A),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }

                    // Semicircular Arc Gauge + Centered Total
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(124.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Canvas(
                            modifier = Modifier
                                .width(220.dp)
                                .height(110.dp)
                        ) {
                            val strokeW = 14.dp.toPx()
                            val arcSize = Size(size.width - strokeW, (size.height - strokeW / 2f) * 2f)
                            val topLeft = Offset(strokeW / 2f, strokeW / 2f)
                            drawArc(
                                color = Color(0xFFE2E8F0),
                                startAngle = 180f,
                                sweepAngle = 180f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeW, cap = StrokeCap.Round)
                            )
                            val activeSweep = (180f * animatedPct).coerceAtLeast(if (totalMonthly > 0L) 6f else 0f)
                            if (activeSweep > 0f) {
                                drawArc(
                                    color = CredMint,
                                    startAngle = 180f,
                                    sweepAngle = activeSweep,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                                )
                            }
                        }
                        Text(
                            text = inr.format(totalMonthly / 100.0),
                            color = Color(0xFF0F172A),
                            fontSize = 27.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Paid This Month", color = CredMutedText, fontSize = 11.sp)
                            Text(
                                text = inr.format(paidTotal / 100.0),
                                color = Color(0xFF0F172A),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Remaining", color = CredMutedText, fontSize = 11.sp)
                            Text(
                                text = inr.format(remaining / 100.0),
                                color = if (remaining > 0L) Color(0xFFD97706) else Color(0xFF16A34A),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // 7-Day Due Timeline Strip
        item {
            val days = remember(todayDay) {
                (0..6).map { offset ->
                    val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, offset) }
                    c.get(Calendar.DAY_OF_MONTH)
                }
            }
            GlassContainer(
                cornerRadius = 16.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    days.forEachIndexed { idx, day ->
                        val hasDue = emis.any { it.lastPaidYearMonth != currentYm && it.dueDayOfMonth == day }
                        val isToday = idx == 0
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = if (isToday) "Today" else "Day",
                                fontSize = 10.sp,
                                color = if (isToday) Color(0xFF0F172A) else CredMutedText,
                                fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(if (isToday) CredMint else Color.Transparent),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "$day",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isToday) Color.White else Color(0xFF0F172A)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (hasDue) Color(0xFFF59E0B) else Color.Transparent)
                            )
                        }
                    }
                }
            }
        }

        // Underline Tabs (Upcoming | Paid | All)
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    UnderlineFilterTab("Upcoming", filter == EmiFilter.UPCOMING) { filter = EmiFilter.UPCOMING }
                    UnderlineFilterTab("Paid", filter == EmiFilter.PAID) { filter = EmiFilter.PAID }
                    UnderlineFilterTab("All (${emis.size})", filter == EmiFilter.ALL) { filter = EmiFilter.ALL }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.14f), thickness = 1.dp)
            }
        }

        if (filtered.isEmpty()) {
            item {
                Text(
                    text = "No EMIs in this view. Tap + Add EMI to create one.",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp)
                )
            }
        } else {
            itemsIndexed(filtered, key = { _, emi -> emi.id }) { index, emi ->
                val isPaid = emi.lastPaidYearMonth == currentYm
                val isDueSoon = EmiReminderManager.isDueSoon(emi, now)
                val diff = EmiReminderManager.daysUntilDue(emi.dueDayOfMonth, now)
                val dueText = when {
                    isPaid -> "Paid this month ✓"
                    diff == 0 -> "Due Today!"
                    diff == 1 -> "Due Tomorrow (${formatDayOrdinal(emi.dueDayOfMonth)})"
                    diff > 1 -> "In $diff days (${formatDayOrdinal(emi.dueDayOfMonth)})"
                    else -> "Overdue (${-diff}d)"
                }
                val badgeColor = when {
                    isPaid -> Color(0xFF16A34A)
                    isDueSoon || diff < 0 -> Color(0xFFF59E0B)
                    else -> CredMint
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Left Vertical Timeline Rail
                    Column(
                        modifier = Modifier
                            .width(42.dp)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(badgeColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = formatDayOrdinal(emi.dueDayOfMonth),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (index < filtered.lastIndex) {
                            Canvas(
                                modifier = Modifier
                                    .width(2.dp)
                                    .weight(1f)
                                    .padding(top = 6.dp)
                            ) {
                                drawLine(
                                    color = Color.White.copy(alpha = 0.28f),
                                    start = Offset(size.width / 2f, 0f),
                                    end = Offset(size.width / 2f, size.height),
                                    strokeWidth = 3f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
                                )
                            }
                        }
                    }

                    // Ticket-Style Pure White EMI Card
                    GlassContainer(
                        cornerRadius = 18.dp,
                        highlightBlue = isDueSoon,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = emi.name,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = Color(0xFF0F172A),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                Surface(
                                    color = when {
                                        isPaid -> Color(0xFFDCFCE7)
                                        emi.type == "Person" -> Color(0xFFEDE9FE)
                                        else -> Color(0xFFDBEAFE)
                                    },
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Text(
                                        text = if (isPaid) "PAID" else emi.type,
                                        color = when {
                                            isPaid -> Color(0xFF166534)
                                            emi.type == "Person" -> Color(0xFF5B21B6)
                                            else -> Color(0xFF1E40AF)
                                        },
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            Column {
                                Text(
                                    text = inr.format(emi.amountPaise / 100.0),
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 21.sp,
                                    color = Color(0xFF0F172A)
                                )
                                Text(dueText, fontSize = 11.sp, color = CredMutedText)
                            }

                            // Dashed ticket divider
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                            ) {
                                drawLine(
                                    color = Color(0xFFCBD5E1),
                                    start = Offset(0f, 0f),
                                    end = Offset(size.width, 0f),
                                    strokeWidth = 2f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                                )
                            }

                            if (!isPaid) {
                                SlideToMarkPaidButton(onConfirmed = { onMarkPaid(emi) })
                                Text(
                                    text = "Snooze 1d",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CredMutedText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSnooze1Day(emi) }
                                        .padding(vertical = 4.dp)
                                )
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {},
                                        enabled = false,
                                        colors = ButtonDefaults.buttonColors(
                                            disabledContainerColor = Color(0xFFF0FDF4),
                                            disabledContentColor = Color(0xFF15803D)
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("✓ Paid", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Button(
                                        onClick = { onDeleteEmi(emi.id) },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFEF2F2)),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Remove", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB91C1C))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Detected Recurring Patterns (1-tap adopt as EMI)
        if (recurringPatterns.isNotEmpty()) {
            item {
                Text(
                    "Detected Recurring (Auto-Add)",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            items(recurringPatterns, key = { it.id }) { p ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFEFF6FF)),
                    border = BorderStroke(1.dp, Color(0xFFBFDBFE)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(p.normalizedPayee, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Color(0xFF111318))
                            Text("${inr.format(p.avgAmountPaise / 100.0)}/mo • Day ${p.expectedDayOfMonth}", fontSize = 11.sp, color = Color(0xFF6B7280))
                        }
                        Button(
                            onClick = { onAdoptRecurring(p) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D4ED8)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("+ Track", fontSize = 12.sp, color = Color.White)
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(104.dp)) }
    }

    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            containerColor = Color.White
        ) {
            AddEmiSheetContent(
                onDismiss = { showAddSheet = false },
                onSave = { name, type, amountPaise, dueDay ->
                    onAddEmi(name, type, amountPaise, dueDay)
                    showAddSheet = false
                }
            )
        }
    }
}

@Composable
private fun UnderlineFilterTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.55f),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(2.5.dp)
                .background(if (selected) Color.White else Color.Transparent)
        )
    }
}

@Composable
private fun SlideToMarkPaidButton(onConfirmed: () -> Unit) {
    val density = LocalDensity.current
    var dragPx by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFFF1F5F9))
            .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(999.dp))
            .padding(4.dp)
    ) {
        val thumbSize = 40.dp
        val maxOffsetPx = with(density) { (maxWidth - thumbSize - 8.dp).toPx().coerceAtLeast(1f) }

        Text(
            text = "Slide to Mark Paid",
            color = Color(0xFF0F172A),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.Center)
        )

        Box(
            modifier = Modifier
                .offset { IntOffset(dragPx.roundToInt(), 0) }
                .size(thumbSize)
                .clip(CircleShape)
                .background(CredMint)
                .pointerInput(maxOffsetPx) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, delta ->
                            dragPx = (dragPx + delta).coerceIn(0f, maxOffsetPx)
                        },
                        onDragEnd = {
                            if (dragPx >= maxOffsetPx * 0.65f) {
                                onConfirmed()
                            }
                            dragPx = 0f
                        },
                        onDragCancel = { dragPx = 0f }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Slide to mark paid",
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

private fun formatDayOrdinal(day: Int): String = when {
    day in 11..13 -> "${day}th"
    day % 10 == 1 -> "${day}st"
    day % 10 == 2 -> "${day}nd"
    day % 10 == 3 -> "${day}rd"
    else -> "${day}th"
}

@Composable
private fun AddEmiSheetContent(
    onDismiss: () -> Unit,
    onSave: (name: String, type: String, amountPaise: Long, dueDay: Int) -> Unit
) {
    var selectedType by remember { mutableStateOf("Person") }
    var name by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var dueDayText by remember { mutableStateOf("15") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("New EMI / Reminder", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF111318))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFFF3F4F6))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Person", "App EMI", "Bill").forEach { t ->
                val active = selectedType == t
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) Color(0xFF0B1F44) else Color.Transparent)
                        .clickable { selectedType = t }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = t,
                        color = if (active) Color.White else Color(0xFF4B5563),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        val sheetColors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color(0xFF0F172A),
            unfocusedTextColor = Color(0xFF0F172A),
            focusedBorderColor = CredMint,
            unfocusedBorderColor = Color(0xFFCBD5E1),
            focusedLabelColor = CredMint,
            unfocusedLabelColor = Color(0xFF64748B),
            cursorColor = CredMint
        )

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name (e.g. Rahul, Bajaj EMI, Rent)") },
            singleLine = true,
            colors = sheetColors,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text("Amount (₹)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                colors = sheetColors,
                modifier = Modifier.weight(1.3f)
            )
            OutlinedTextField(
                value = dueDayText,
                onValueChange = { if (it.length <= 2) dueDayText = it },
                label = { Text("Due Day (1-31)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                colors = sheetColors,
                modifier = Modifier.weight(0.7f)
            )
        }

        Text(
            text = "Reminds automatically 1 day before & on due day",
            fontSize = 11.sp,
            color = Color(0xFF6B7280),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    val amt = amountText.toDoubleOrNull() ?: 0.0
                    val day = (dueDayText.toIntOrNull() ?: 15).coerceIn(1, 31)
                    if (name.isNotBlank() && amt > 0.0) {
                        onSave(name.trim(), selectedType, (amt * 100.0).roundToLong(), day)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                modifier = Modifier.weight(1f)
            ) {
                Text("Save Reminder", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

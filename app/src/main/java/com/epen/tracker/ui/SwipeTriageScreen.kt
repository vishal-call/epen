package com.epen.tracker.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epen.tracker.data.db.CategoryEntity
import com.epen.tracker.data.db.PayeeRuleEntity
import com.epen.tracker.data.db.TransactionEntity
import com.epen.tracker.pipeline.ChipRanker
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Combined Review & Saved Payees screen:
 * - Top: Uncategorized payments stacked card deck (swipe or 1-tap).
 * - Bottom: Auto-learned Saved Payees list.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SwipeTriageScreen(
    pendingTransactions: List<TransactionEntity>,
    categories: List<CategoryEntity>,
    rules: List<PayeeRuleEntity>,
    inr: NumberFormat,
    onConfirmCategory: (TransactionEntity, CategoryEntity, Boolean) -> Unit,
    onMarkSelfTransfer: (TransactionEntity) -> Unit,
    onToggleAutoSkip: (String, Boolean) -> Unit,
    onDeleteRule: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val dateFmt = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()) }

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
                Column {
                    Text("Review", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Tag unsorted payments & manage saved payees", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                }
                if (pendingTransactions.isNotEmpty()) {
                    Surface(color = Color(0xFF2563EB).copy(alpha = 0.28f), border = BorderStroke(1.dp, Color(0xFF60A5FA).copy(alpha = 0.5f)), shape = RoundedCornerShape(999.dp)) {
                        Text(
                            text = "${pendingTransactions.size} left",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        if (pendingTransactions.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF0FDF4)),
                    border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("All Caught Up ✓", color = Color(0xFF14532D), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("No uncategorized payments waiting.", color = Color(0xFF166534), fontSize = 12.sp)
                    }
                }
            }
        } else {
            item {
                val current = pendingTransactions.first()
                val ranked = remember(current.id, categories) {
                    ChipRanker.rankTop5(
                        categories = categories,
                        amountPaise = current.amountPaise,
                        timestampMillis = current.timestampMillis,
                        hintCategoryId = current.categoryId
                    )
                }
                val topCategory = ranked.firstOrNull()
                val similarCount = remember(current.id, pendingTransactions) {
                    pendingTransactions.count { other ->
                        other.id != current.id && (
                            (current.normalizedPayee != null && other.normalizedPayee == current.normalizedPayee) ||
                                (current.rawPayee != null && other.rawPayee.equals(current.rawPayee, ignoreCase = true))
                            )
                    }
                }
                var applySimilar by remember(current.id) { mutableStateOf(true) }
                val offsetX = remember(current.id) { Animatable(0f) }
                val scope = rememberCoroutineScope()

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                            .clip(RoundedCornerShape(24.dp))
                            .background(
                                Brush.linearGradient(listOf(Color(0xFF0B1F44), Color(0xFF172554)))
                            )
                            .pointerInput(current.id, applySimilar) {
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        scope.launch {
                                            when {
                                                offsetX.value > 220f && topCategory != null -> {
                                                    onConfirmCategory(current, topCategory, applySimilar)
                                                    offsetX.snapTo(0f)
                                                }
                                                offsetX.value < -220f -> {
                                                    onMarkSelfTransfer(current)
                                                    offsetX.snapTo(0f)
                                                }
                                                else -> offsetX.animateTo(0f)
                                            }
                                        }
                                    },
                                    onHorizontalDrag = { _, dragAmount ->
                                        scope.launch { offsetX.snapTo(offsetX.value + dragAmount) }
                                    }
                                )
                            }
                            .padding(20.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = listOfNotNull(
                                        current.sourceApp,
                                        current.bankAccountLast4?.let { "XX$it" }
                                    ).joinToString(" • "),
                                    color = Color(0xFF93C5FD),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = dateFmt.format(Date(current.timestampMillis)),
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp
                                )
                            }
                            Text(
                                text = inr.format(current.amountPaise / 100.0),
                                color = Color.White,
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = current.rawPayee ?: current.vpa ?: "Unknown Payee",
                                color = Color(0xFFF3F4F6),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ranked.forEachIndexed { idx, cat ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(
                                                if (idx == 0) CredMint
                                                else Color.White.copy(alpha = 0.14f)
                                            )
                                            .clickable { onConfirmCategory(current, cat, applySimilar) }
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = cat.name,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                            if (similarCount > 0) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = 0.10f))
                                        .clickable { applySimilar = !applySimilar }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (applySimilar) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = Color(0xFF4ADE80),
                                            modifier = Modifier.padding(end = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = if (applySimilar) {
                                            "✓ Also tag $similarCount similar pending from this payee"
                                        } else {
                                            "Apply to $similarCount similar pending (tap to enable)"
                                        },
                                        color = Color(0xFF93C5FD),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { onMarkSelfTransfer(current) },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("← Self-Transfer", color = Color.White, fontSize = 12.sp)
                        }
                        if (topCategory != null) {
                            Button(
                                onClick = { onConfirmCategory(current, topCategory, applySimilar) },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CredMint),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Tag ${topCategory.name} →", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // Saved Payees section (moved from old Rules tab)
        item {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Saved Payees (${rules.size})", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("Auto-tag silently", color = Color(0xFFCBD5E1), fontSize = 12.sp)
            }
        }

        items(rules, key = { it.normalizedKey }) { rule ->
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
                        Text(rule.displayName, color = Color(0xFF0F172A), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${rule.defaultCategoryId} • ${rule.hitCount} hits", color = CredMutedText, fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = rule.autoSkipPopup,
                            onCheckedChange = { onToggleAutoSkip(rule.normalizedKey, it) }
                        )
                        IconButton(onClick = { onDeleteRule(rule.normalizedKey) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFF6B7280))
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(104.dp)) }
    }
}

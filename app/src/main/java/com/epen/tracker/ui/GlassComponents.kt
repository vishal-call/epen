package com.epen.tracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val CredObsidianBg = Color(0xFF040814)
val CredCharcoalCard = Color(0xFFFFFFFF)
val CredBorder = Color(0xFFE2E8F0)
val CredMint = Color(0xFF2563EB)
val CredMutedText = Color(0xFF64748B)

val EpenScreenBgBrush = Brush.verticalGradient(
    listOf(Color(0xFF2563EB), Color(0xFF102A63), Color(0xFF070F24), Color(0xFF040814))
)

@Composable
fun GlassContainer(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    highlightBlue: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val bgColor = if (highlightBlue) Color(0xFFF8FAFF) else Color.White
    val borderColor = if (highlightBlue) Color(0xFF93C5FD) else CredBorder

    Box(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape),
        content = content
    )
}

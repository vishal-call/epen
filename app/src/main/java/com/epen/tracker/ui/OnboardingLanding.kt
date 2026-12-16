package com.epen.tracker.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epen.tracker.R
import kotlin.math.roundToInt

@Composable
fun OnboardingLandingScreen(
    onComplete: (userName: String) -> Unit
) {
    var flippedToName by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf("") }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    val flipRotation by animateFloatAsState(
        targetValue = if (flippedToName) 0f else -95f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 240f),
        label = "card3dFlipIn"
    )
    val cardScale by animateFloatAsState(
        targetValue = if (flippedToName) 1f else 0.88f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 240f),
        label = "cardScale"
    )
    val density = LocalDensity.current.density

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050811))
    ) {
        // Clear HD Hero Artwork Background (Floating Card + Hand)
        Image(
            painter = painterResource(id = R.drawable.landing_hero_bg),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clickable(enabled = !flippedToName) { flippedToName = true }
        )

        // Subtle bottom gradient scrim so white/amber editorial text pops crisply
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0xFF050811).copy(alpha = 0.45f),
                        0.22f to Color.Transparent,
                        0.58f to Color.Transparent,
                        0.82f to Color(0xFF050811).copy(alpha = 0.85f),
                        1.0f to Color(0xFF050811).copy(alpha = 0.96f)
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Brand Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "EPEN",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.sp,
                        lineHeight = 19.sp
                    )
                    Text(
                        text = "TRACKER",
                        color = Color(0xFFF59E0B),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.2.sp
                    )
                }
                Surface(
                    color = Color.White.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = Color(0xFF93C5FD),
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "100% OFFLINE",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp
                        )
                    }
                }
            }

            // Center Stage: Keeps HD floating card + hand clear on load, flips 3D into Name Card when tapped/swiped
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = flippedToName,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                rotationY = flipRotation
                                scaleX = cardScale
                                scaleY = cardScale
                                cameraDistance = 14f * density
                            }
                            .clip(RoundedCornerShape(26.dp))
                            .background(Color.White.copy(alpha = 0.96f))
                            .border(1.5.dp, Color(0xFF93C5FD), RoundedCornerShape(26.dp))
                            .padding(20.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "PERSONALIZE EPEN",
                                        color = CredMint,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.8.sp
                                    )
                                    Text(
                                        text = if (nameInput.isBlank()) "What's your name?" else "Welcome, ${nameInput.trim()}",
                                        color = Color(0xFF0F172A),
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                                Text(
                                    text = "✕",
                                    color = Color(0xFF64748B),
                                    fontSize = 17.sp,
                                    modifier = Modifier
                                        .clickable { flippedToName = false }
                                        .padding(4.dp)
                                )
                            }

                            OutlinedTextField(
                                value = nameInput,
                                onValueChange = { if (it.length <= 28) nameInput = it },
                                label = { Text("Your Name") },
                                placeholder = { Text("e.g. Vishal") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Words,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        val clean = nameInput.trim()
                                        if (clean.isNotEmpty()) onComplete(clean)
                                    }
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color(0xFF0F172A),
                                    unfocusedTextColor = Color(0xFF0F172A),
                                    focusedBorderColor = CredMint,
                                    unfocusedBorderColor = Color(0xFFCBD5E1),
                                    focusedLabelColor = CredMint,
                                    unfocusedLabelColor = Color(0xFF64748B),
                                    cursorColor = CredMint
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Button(
                                onClick = {
                                    val clean = nameInput.trim().ifBlank { "Friend" }
                                    onComplete(clean)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = CredMint),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                            ) {
                                Text(
                                    text = if (nameInput.isBlank()) "Continue as Friend →" else "Enter Epen →",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Block: Bold Stacked Headline + Swipe/Tap Pill CTA
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy((-4).dp)) {
                    Text(
                        text = "BEYOND",
                        color = Color.White,
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-1).sp,
                        lineHeight = 42.sp
                    )
                    Text(
                        text = "MANUAL",
                        color = Color(0xFFF59E0B),
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-1).sp,
                        lineHeight = 42.sp
                    )
                    Text(
                        text = "EXPENSES",
                        color = Color.White,
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-1).sp,
                        lineHeight = 42.sp
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .offset { IntOffset(dragOffset.roundToInt(), 0) }
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (flippedToName) Color.White else CredMint)
                            .pointerInput(flippedToName) {
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { _, delta ->
                                        dragOffset = (dragOffset + delta).coerceIn(0f, 120f)
                                    },
                                    onDragEnd = {
                                        if (dragOffset > 50f) {
                                            if (!flippedToName) flippedToName = true
                                            else onComplete(nameInput.trim().ifBlank { "Friend" })
                                        }
                                        dragOffset = 0f
                                    },
                                    onDragCancel = { dragOffset = 0f }
                                )
                            }
                            .clickable {
                                if (!flippedToName) flippedToName = true
                                else onComplete(nameInput.trim().ifBlank { "Friend" })
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (!flippedToName) "Swipe or Tap to Start" else "Open Dashboard",
                            color = if (flippedToName) Color(0xFF0F172A) else Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0B1221))
                            .border(1.5.dp, Color(0xFF60A5FA), CircleShape)
                            .clickable {
                                if (!flippedToName) flippedToName = true
                                else onComplete(nameInput.trim().ifBlank { "Friend" })
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (flippedToName) Icons.AutoMirrored.Filled.ArrowForward else Icons.Default.ArrowOutward,
                            contentDescription = "Continue",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

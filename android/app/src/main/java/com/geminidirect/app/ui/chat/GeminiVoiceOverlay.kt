package com.geminidirect.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geminidirect.app.ui.theme.GeminiSparkleColors
import com.geminidirect.app.ui.theme.GeminiSparkleIcon
import com.geminidirect.app.ui.theme.LocalGeminiColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 仿官方 Gemini 手机版底部极光声波语音输入层：
 * - 底部流动蓝紫粉极光光晕
 * - 随真实麦克风音量实时跳动的 21 段渐变声波
 * - 实时计时 + 一键切换「转文字 / 语音直发」
 */
@Composable
fun GeminiVoiceOverlay(
    visible: Boolean,
    isRecording: Boolean,
    isTranscribing: Boolean,
    amplitude: Float,
    durationSec: Int,
    activeVoiceMode: String,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    onSwitchMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val geminiColors = LocalGeminiColors.current
    val smoothAmp by animateFloatAsState(
        targetValue = if (isRecording) amplitude.coerceIn(0.05f, 1f) else 0.15f,
        animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing),
        label = "voice_amp"
    )

    val infinite = rememberInfiniteTransition(label = "voice_aurora")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    val glowBreath by infinite.animateFloat(
        initialValue = 0.78f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_breath"
    )

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(180)),
        modifier = modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (isRecording) onCancel() }
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                    color = geminiColors.composerBackground,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        // Flowing Gemini Aurora glow rising from bottom edge
                        Canvas(modifier = Modifier.matchParentSize()) {
                            val w = size.width
                            val h = size.height
                            val shift = (sin(phase.toDouble()).toFloat() * 0.14f) * w

                            // Soft bottom radial aurora bloom
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color(0xFF4285F4).copy(alpha = (0.28f + smoothAmp * 0.18f) * glowBreath),
                                        Color(0xFF9B72CB).copy(alpha = (0.18f + smoothAmp * 0.12f) * glowBreath),
                                        Color(0xFFD96570).copy(alpha = 0.08f * glowBreath),
                                        Color.Transparent
                                    ),
                                    center = Offset(w * 0.5f + shift, h * 1.05f),
                                    radius = w * (0.78f + smoothAmp * 0.16f)
                                )
                            )

                            // Luminous top gradient edge line (signature Gemini sheet rim)
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color(0xFF1BA1E3).copy(alpha = 0.65f),
                                        Color(0xFF4285F4).copy(alpha = 0.85f),
                                        Color(0xFF8B6CE8).copy(alpha = 0.85f),
                                        Color(0xFFD96570).copy(alpha = 0.65f),
                                        Color.Transparent
                                    )
                                ),
                                topLeft = Offset(0f, 0f),
                                size = Size(w, 2.5.dp.toPx())
                            )
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 24.dp, vertical = 22.dp)
                        ) {
                            // Top status row: Sparkle + Listening / Transcribing + Mode Pill
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    GeminiSparkleIcon(size = 24.dp, animated = true)
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = if (isTranscribing) "正在理解你的语音…" else "正在聆听…",
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (isRecording) {
                                            val mm = durationSec / 60
                                            val ss = durationSec % 60
                                            Text(
                                                text = "%02d:%02d · %s".format(
                                                    mm,
                                                    ss,
                                                    if (activeVoiceMode == "direct_audio") "说完自动发给 Gemini" else "说完转文字填入输入框"
                                                ),
                                                fontSize = 12.sp,
                                                color = geminiColors.mutedText
                                            )
                                        }
                                    }
                                }

                                if (isRecording) {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = geminiColors.userBubbleBackground,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable(onClick = onSwitchMode)
                                    ) {
                                        Text(
                                            text = if (activeVoiceMode == "direct_audio") "语音直发" else "转文字",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(28.dp))

                            // Live Gemini Aurora Waveform (21 symmetrical bouncing gradient bars)
                            if (isTranscribing) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.height(74.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = MaterialTheme.colorScheme.primary,
                                        strokeWidth = 3.dp,
                                        modifier = Modifier.size(38.dp)
                                    )
                                }
                            } else {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(74.dp)
                                        .padding(horizontal = 12.dp)
                                ) {
                                    val barCount = 21
                                    val centerIdx = (barCount - 1) / 2f
                                    val barWidth = 4.5.dp.toPx()
                                    val gap = (size.width - barCount * barWidth) / (barCount - 1).coerceAtLeast(1)
                                    val maxH = size.height * 0.92f
                                    val minH = 8.dp.toPx()
                                    val gradientBrush = Brush.horizontalGradient(GeminiSparkleColors)

                                    for (i in 0 until barCount) {
                                        val distFromCenter = abs(i - centerIdx) / centerIdx // 0 at center, 1 at edge
                                        val envelope = (1f - distFromCenter * 0.68f).coerceAtLeast(0.22f)
                                        val wave = (sin(phase + i * 0.55f) * 0.5f + 0.5f)
                                        val energy = (0.18f + smoothAmp * 0.82f) * envelope * (0.45f + 0.55f * wave)
                                        val h = (minH + (maxH - minH) * energy).coerceIn(minH, maxH)
                                        val x = i * (barWidth + gap)
                                        val y = (size.height - h) / 2f

                                        drawRoundRect(
                                            brush = gradientBrush,
                                            topLeft = Offset(x, y),
                                            size = Size(barWidth, h),
                                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(26.dp))

                            // Bottom Gemini-style Circular Controls Trio
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Cancel Button
                                Surface(
                                    shape = CircleShape,
                                    color = geminiColors.userBubbleBackground,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = isRecording, onClick = onCancel)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "取消",
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }

                                // Hero Center Gemini Glowing Orb (Finish / Send)
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.size(96.dp)
                                ) {
                                    if (isRecording) {
                                        Canvas(modifier = Modifier.matchParentSize()) {
                                            val r1 = size.minDimension * (0.38f + smoothAmp * 0.11f)
                                            val r2 = size.minDimension * (0.43f + smoothAmp * 0.08f)
                                            drawCircle(
                                                brush = Brush.linearGradient(GeminiSparkleColors),
                                                radius = r2,
                                                alpha = 0.16f
                                            )
                                            drawCircle(
                                                brush = Brush.linearGradient(GeminiSparkleColors),
                                                radius = r1,
                                                alpha = 0.28f
                                            )
                                        }
                                    }
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(66.dp)
                                            .clip(CircleShape)
                                            .background(Brush.linearGradient(GeminiSparkleColors))
                                            .clickable(enabled = isRecording, onClick = onFinish)
                                    ) {
                                        Icon(
                                            imageVector = if (activeVoiceMode == "direct_audio") {
                                                Icons.AutoMirrored.Rounded.Send
                                            } else {
                                                Icons.Rounded.Check
                                            },
                                            contentDescription = "完成说话",
                                            tint = Color.White,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                }

                                // Switch Mode Button (Transcribe <-> Direct Audio)
                                Surface(
                                    shape = CircleShape,
                                    color = geminiColors.userBubbleBackground,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = isRecording, onClick = onSwitchMode)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (activeVoiceMode == "direct_audio") {
                                                Icons.Rounded.Keyboard
                                            } else {
                                                Icons.Rounded.GraphicEq
                                            },
                                            contentDescription = "切换语音模式",
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
    }
}

package com.geminidirect.app.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 官方 Gemini 标志性四角内凹星芒图标（支持思考/流式生成时的柔和旋转呼吸动效）
 */
@Composable
fun GeminiSparkleIcon(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    animated: Boolean = false
) {
    val rotation: Float
    val pulse: Float
    if (animated) {
        val transition = rememberInfiniteTransition(label = "gemini_sparkle")
        val rot by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "sparkle_rot"
        )
        val sc by transition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Reverse
            ),
            label = "sparkle_scale"
        )
        rotation = rot
        pulse = sc
    } else {
        rotation = 0f
        pulse = 1f
    }

    Canvas(
        modifier = modifier
            .size(size)
            .rotate(rotation)
            .scale(pulse)
    ) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.46f
        val ctrl = r * 0.52f

        val path = Path().apply {
            moveTo(cx, cy - r)
            cubicTo(cx, cy - r + ctrl, cx + r - ctrl, cy, cx + r, cy)
            cubicTo(cx + r - ctrl, cy, cx, cy + r - ctrl, cx, cy + r)
            cubicTo(cx, cy + r - ctrl, cx - r + ctrl, cy, cx - r, cy)
            cubicTo(cx - r + ctrl, cy, cx, cy - r + ctrl, cx, cy - r)
            close()
        }

        drawPath(
            path = path,
            brush = Brush.linearGradient(
                colors = GeminiSparkleColors,
                start = Offset(cx - r, cy - r),
                end = Offset(cx + r, cy + r)
            )
        )
    }
}

/**
 * 仿官方 Gemini 右上角 Google 四色环头像按钮
 */
@Composable
fun GoogleRingAvatar(
    initial: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ringColors = listOf(
        Color(0xFF4285F4),
        Color(0xFFEA4335),
        Color(0xFFFBBC05),
        Color(0xFF34A853),
        Color(0xFF4285F4)
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Canvas(modifier = Modifier.matchParentSize().padding(1.5.dp)) {
            drawCircle(
                brush = Brush.sweepGradient(ringColors),
                style = Stroke(width = 2.2.dp.toPx())
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(27.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer)
        ) {
            Text(
                text = initial.ifBlank { "G" }.take(1).uppercase(),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

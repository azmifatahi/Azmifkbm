package com.hidbridge.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Opaque surfaces keep text contrast consistent over every tab's background. */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(16.dp),
        content = content
    )
}

/** A small textile-inspired diamond and Nile wave, decorative rather than text. */
@Composable
fun SudanMotif(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val center = h * 0.48f
        val step = w / 6f
        for (i in 0..5) {
            val x = step * (i + 0.5f)
            val r = h * (if (i % 2 == 0) 0.15f else 0.09f)
            val path = Path().apply {
                moveTo(x, center - r); lineTo(x + r, center)
                lineTo(x, center + r); lineTo(x - r, center); close()
            }
            val color = when (i % 3) { 0 -> colors.primary; 1 -> colors.secondary; else -> colors.tertiary }
            drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
        }
        val wave = Path().apply {
            moveTo(0f, h * 0.82f)
            cubicTo(w * 0.18f, h * 0.62f, w * 0.28f, h * 0.95f, w * 0.48f, h * 0.82f)
            cubicTo(w * 0.68f, h * 0.62f, w * 0.78f, h * 0.95f, w, h * 0.82f)
        }
        drawPath(wave, colors.primary, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(colors.error, radius = h * 0.05f, center = Offset(w * 0.93f, h * 0.18f))
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String, icon: ImageVector) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(24.dp)) }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SudanMotif(modifier = Modifier.width(70.dp).height(34.dp))
    }
}

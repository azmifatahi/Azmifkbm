package com.hidbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Glassmorphism card: translucent surface, soft border and rounded corners.
 * Blur is faked with alpha (works on every API level, no render-node cost).
 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    dark: Boolean = MaterialTheme.colorScheme.background.luminanceCompat() < 0.5f,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (dark) Color(0x66141B33) else Color(0xCCFFFFFF)
            )
            .border(
                width = 1.dp,
                color = if (dark) Color(0x22FFFFFF) else Color(0x334F8CFF),
                shape = shape
            )
            .padding(16.dp),
        content = content
    )
}

private fun Color.luminanceCompat(): Float =
    (0.299f * red + 0.587f * green + 0.114f * blue)

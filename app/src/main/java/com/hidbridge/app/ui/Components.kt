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
import com.hidbridge.app.ui.theme.GlassBorderDark
import com.hidbridge.app.ui.theme.GlassBorderLight
import com.hidbridge.app.ui.theme.GlassDark
import com.hidbridge.app.ui.theme.GlassLight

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
            // ~90% opacity so text stays readable over the gradient in BOTH
            // themes (the old dark glass was only40% — text disappeared).
            .background(if (dark) GlassDark else GlassLight)
            .border(
                width = 1.dp,
                color = if (dark) GlassBorderDark else GlassBorderLight,
                shape = shape
            )
            .padding(16.dp),
        content = content
    )
}

private fun Color.luminanceCompat(): Float =
    (0.299f * red + 0.587f * green + 0.114f * blue)

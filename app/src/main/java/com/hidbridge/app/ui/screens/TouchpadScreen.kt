// awaitEachGesture / pointer helpers were experimental in older foundations.
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.hidbridge.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hidbridge.app.MainViewModel
import com.hidbridge.app.hid.HidDescriptor
import com.hidbridge.app.transport.TransportState
import com.hidbridge.app.ui.GlassPanel
import kotlin.math.abs
import kotlin.math.max
import androidx.compose.ui.res.stringResource
import com.hidbridge.app.R

/**
 * Large touchpad surface:
 *  - one-finger drag    → relative mouse movement (sensitivity slider below)
 *  - one-finger tap     → left click
 *  - two-finger tap     → right click
 *  - two-finger drag    → vertical scroll wheel
 *  - dedicated L/R buttons with haptic feedback
 */
@Composable
fun TouchpadScreen(vm: MainViewModel) {
    val sensitivity by vm.mouseSensitivity.collectAsStateWithLifecycle()
    val connection by vm.connectionState.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val connected = connection == TransportState.CONNECTED

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassPanel(cornerRadius = 20.dp) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Mouse, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.tp_01), fontWeight = FontWeight.Bold)
                }
                Text(
                    if (connected) stringResource(R.string.tp_02) else stringResource(R.string.status_disconnected),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (connected) MaterialTheme.colorScheme.secondary
                    else MaterialTheme.colorScheme.error
                )
            }
        }

        // ---------------- gesture surface ----------------
        val padShape = RoundedCornerShape(28.dp)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(padShape)
                .background(
                    if (MaterialTheme.colorScheme.background.red < 0.5f)
                        MaterialTheme.colorScheme.surface
                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                )
                .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), padShape)
                .pointerInput(connected, sensitivity) {
                    if (!connected) return@pointerInput
                    val viewConfig = this.viewConfiguration
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startId = down.id
                        val startTime = down.uptimeMillis
                        var lastPos: Offset = down.position
                        var origin: Offset = down.position
                        var maxPointers = 1
                        var moved = false
                        var scrollMode = false
                        var lastScrollY = down.position.y

                        var lastCount = 1
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break // all fingers lifted

                            maxPointers = max(maxPointers, pressed.size)
                            val primary = event.changes.firstOrNull { it.id == startId }
                                ?: pressed.first()

                            // A finger was added/removed — re-anchor so we do
                            // not emit a huge phantom delta.
                            if (pressed.size != lastCount) {
                                lastCount = pressed.size
                                lastPos = primary.position
                                lastScrollY = primary.position.y
                                continue
                            }

                            val delta = primary.position - lastPos

                            if (!moved &&
                                (primary.position - origin).getDistance() > viewConfig.touchSlop
                            ) {
                                moved = true
                                origin = primary.position
                                lastScrollY = primary.position.y
                            }

                            if (moved) {
                                if (maxPointers >= 2) {
                                    // Two-finger vertical drag → scroll wheel
                                    val dy = primary.position.y - lastScrollY
                                    lastScrollY = primary.position.y
                                    if (abs(dy) >= 6f) {
                                        val steps = (dy / 12f).toInt().coerceIn(-3, 3)
                                        if (steps != 0 && connected) {
                                            // wheel: positive dy (finger down) scrolls down
                                            vm.wheel(steps * -1)
                                        }
                                    }
                                    scrollMode = true
                                } else if (connected) {
                                    // One-finger drag → relative pointer motion
                                    val dx = delta.x * sensitivity
                                    val dy = delta.y * sensitivity
                                    if (abs(dx) >= 0.5f || abs(dy) >= 0.5f) {
                                        vm.moveMouse(dx, dy)
                                    }
                                }
                                primary.consume()
                                lastPos = primary.position
                            }
                        }

                        // Gesture finished (all up) → tap detection
                        val duration = eventTimeSafe(startTime)
                        if (!moved && duration < 400 && connected) {
                            if (maxPointers >= 2) {
                                haptics.performHapticFeedback(
                                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                                )
                                vm.clickMouse(HidDescriptor.MOUSE_RIGHT)
                            } else {
                                haptics.performHapticFeedback(
                                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
                                )
                                vm.clickMouse(HidDescriptor.MOUSE_LEFT)
                            }
                        }
                        if (scrollMode) { /* nothing to reset — state is local */ }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.TouchApp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.tp_04),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ---------------- sensitivity ----------------
        GlassPanel(cornerRadius = 20.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(stringResource(R.string.touch_speed), style = MaterialTheme.typography.labelMedium)
                    Text(
                        "${sensitivity.format(1)}×",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = sensitivity,
                    onValueChange = { vm.setMouseSensitivity(it) },
                    valueRange = 0.2f..3.0f
                )
            }
        }

        // ---------------- click buttons ----------------
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            ClickButton(
                label = stringResource(R.string.touch_left),
                modifier = Modifier.weight(1f),
                enabled = connected,
                onClick = {
                    haptics.performHapticFeedback(
                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
                    )
                    vm.clickMouse(HidDescriptor.MOUSE_LEFT)
                }
            )
            ClickButton(
                label = stringResource(R.string.touch_right),
                modifier = Modifier.weight(1f),
                enabled = connected,
                onClick = {
                    haptics.performHapticFeedback(
                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                    )
                    vm.clickMouse(HidDescriptor.MOUSE_RIGHT)
                }
            )
        }
    }
}

@Composable
private fun ClickButton(label: String, modifier: Modifier = Modifier, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(58.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .border(
                1.dp,
                if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                RoundedCornerShape(18.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    }
}

/** Milliseconds since [start] — PointerEvent uptime is monotonic. */
private fun eventTimeSafe(start: Long): Long =
    android.os.SystemClock.uptimeMillis() - start

private fun Float.format(digits: Int): String = "%.${digits}f".format(this)

package com.hidbridge.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hidbridge.app.MainViewModel
import com.hidbridge.app.transport.ConnectionMode
import com.hidbridge.app.hid.HidDescriptor
import com.hidbridge.app.hid.HidKeymapTranslator
import com.hidbridge.app.transport.TransportState
import com.hidbridge.app.ui.GlassPanel
import com.hidbridge.app.ui.ScreenHeader
import com.hidbridge.app.wifi.AndroidTvRemoteClient
import androidx.compose.ui.res.stringResource
import com.hidbridge.app.R

/**
 * Comprehensive TV remote: circular D-pad with a centre OK, plus Back / Home /
 * Menu, volume up-down / mute and play-pause. Everything is routed through the
 * active transport — Bluetooth HID sends keyboard arrows + consumer-control
 * bits; Wi-Fi mode speaks Android TV Remote keycodes.
 */
@Composable
fun TvRemoteScreen(vm: MainViewModel) {
    val connection by vm.connectionState.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val connected = connection == TransportState.CONNECTED
    val wifiMode = mode == ConnectionMode.WIFI

    fun tap(block: () -> Unit) {
        haptics.performHapticFeedback(
            androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
        )
        if (connected) block()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ScreenHeader(stringResource(R.string.nav_remote), stringResource(R.string.remote_subtitle), Icons.Default.SettingsRemote)

        GlassPanel(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.MenuBook, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.tv_01), fontWeight = FontWeight.Bold)
                }
                Text(
                    if (connected) stringResource(R.string.tv_02) else stringResource(R.string.status_disconnected),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (connected) MaterialTheme.colorScheme.secondary
                    else MaterialTheme.colorScheme.error
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        // ---------------- circular D-pad ----------------
        Box(
            modifier = Modifier
                .size(280.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            // Up
            DPadButton(
                icon = Icons.Default.KeyboardArrowUp,
                contentDescription = stringResource(R.string.tv_04),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp)
            ) { tap { vm.pressKeyStroke(HidKeymapTranslator.Special.UP) } }

            // Down
            DPadButton(
                icon = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(R.string.tv_05),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp)
            ) { tap { vm.pressKeyStroke(HidKeymapTranslator.Special.DOWN) } }

            // Left
            DPadButton(
                icon = Icons.Default.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.tv_06),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 18.dp)
            ) { tap { vm.pressKeyStroke(HidKeymapTranslator.Special.LEFT) } }

            // Right
            DPadButton(
                icon = Icons.Default.KeyboardArrowRight,
                contentDescription = stringResource(R.string.tv_07),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 18.dp)
            ) { tap { vm.pressKeyStroke(HidKeymapTranslator.Special.RIGHT) } }

            // OK (centre)
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    .pointerInput(connected) {
                        detectTapGestures(onTap = {
                            tap { vm.pressKeyStroke(HidKeymapTranslator.Special.ENTER) }
                        })
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "OK",
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = MaterialTheme.typography.titleLarge
                )
            }
        }

        // ---------------- quick controls ----------------
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteButton(stringResource(R.string.remote_back), Icons.AutoMirrored.Filled.ArrowBack) {
                tap { vm.pressKeyStroke(HidKeymapTranslator.Special.ESC) }
            }
            RemoteButton(stringResource(R.string.remote_home), Icons.Default.Home) {
                tap { vm.pressKeyStroke(HidKeymapTranslator.Special.HOME) }
            }
            RemoteButton(stringResource(R.string.remote_menu), Icons.Default.Menu) {
                tap { vm.pressKeyStroke(HidKeymapTranslator.Special.MENU) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteButton(stringResource(R.string.remote_vol_up), Icons.Default.VolumeUp) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.VOLUME_UP) }
            }
            RemoteButton(stringResource(R.string.remote_mute), Icons.Default.VolumeOff) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.MUTE) }
            }
            RemoteButton(stringResource(R.string.remote_vol_down), Icons.Default.VolumeDown) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.VOLUME_DOWN) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteButton(stringResource(R.string.tv_14), Icons.Default.PlayArrow) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.PLAY_PAUSE) }
            }
            RemoteButton(stringResource(R.string.tv_15), Icons.Default.Pause) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.STOP) }
            }
            RemoteButton(stringResource(R.string.tv_16), Icons.Default.SkipNext) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.NEXT_TRACK) }
            }
            RemoteButton(stringResource(R.string.tv_17), Icons.Default.SkipPrevious) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.PREV_TRACK) }
            }
        }

        // ---------------- channel / picture ----------------
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteButton(stringResource(R.string.tv_18), Icons.Default.Add, enabled = connected) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.CHANNEL_UP) }
            }
            RemoteButton(stringResource(R.string.tv_19), Icons.Default.Remove, enabled = connected) {
                tap { vm.sendConsumerBit(HidDescriptor.Consumer.CHANNEL_DOWN) }
            }
            RemoteButton(
                stringResource(R.string.tv_20), Icons.Default.Input,
                enabled = connected
            ) { tap { vm.pressTvKey(AndroidTvRemoteClient.Key.TV_INPUT) } }
            RemoteButton(
                stringResource(R.string.tv_21), Icons.Default.List,
                enabled = connected && wifiMode
            ) { tap { vm.pressTvKey(AndroidTvRemoteClient.Key.GUIDE) } }
            RemoteButton(
                stringResource(R.string.tv_22), Icons.Default.Info,
                enabled = connected
            ) { tap { vm.pressTvKey(AndroidTvRemoteClient.Key.INFO) } }
        }

        // ---------------- power / settings ----------------
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteButton(
                stringResource(R.string.tv_23), Icons.Default.PowerSettingsNew,
                enabled = connected
            ) { tap { vm.pressTvKey(AndroidTvRemoteClient.Key.POWER) } }
            RemoteButton(
                stringResource(R.string.tv_24), Icons.Default.Settings,
                enabled = connected
            ) { tap { vm.pressTvKey(AndroidTvRemoteClient.Key.SETTINGS) } }
        }

        if (connected && !wifiMode) {
            Text(
                stringResource(R.string.tv_25),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (!connected) {
            Text(
                stringResource(R.string.tv_26),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun DPadButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(34.dp)
        )
    }
}

@Composable
private fun RemoteButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

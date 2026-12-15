@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.hidbridge.app.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hidbridge.app.MainViewModel
import com.hidbridge.app.R
import com.hidbridge.app.transport.ConnectionMode
import com.hidbridge.app.transport.DeviceKind
import com.hidbridge.app.transport.TransportState
import com.hidbridge.app.transport.TransportTarget
import com.hidbridge.app.ui.GlassPanel
import com.hidbridge.app.ui.ScreenHeader
import com.hidbridge.app.wifi.AndroidTvRemoteClient

@Composable
fun ConnectionHubScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val mode by vm.mode.collectAsStateWithLifecycle()
    val state by vm.connectionState.collectAsStateWithLifecycle()
    val status by vm.statusMessage.collectAsStateWithLifecycle()
    val btState by vm.bluetooth.state.collectAsStateWithLifecycle()
    val wifiState by vm.wifi.state.collectAsStateWithLifecycle()
    val btDevices by vm.bluetooth.discoveredDevices.collectAsStateWithLifecycle()
    val btBonded by vm.bluetooth.bondedDevices.collectAsStateWithLifecycle()
    val tvDevices by vm.wifi.discovery.devices.collectAsStateWithLifecycle()
    val isScanning by vm.wifi.discovery.isDiscovering.collectAsStateWithLifecycle()
    val pairingState by vm.wifi.pairingState.collectAsStateWithLifecycle()
    val update by vm.updateState.collectAsStateWithLifecycle()
    val current by vm.currentTarget.collectAsStateWithLifecycle()
    val bridgeRunning by vm.wifi.bridge.isRunning.collectAsStateWithLifecycle()

    var showPairingDialog by remember { mutableStateOf(false) }
    var pairingAnswered by remember { mutableStateOf(false) }
    LaunchedEffect(pairingState) {
        if (pairingState == AndroidTvRemoteClient.SessionState.WAITING_CODE) {
            if (!pairingAnswered) showPairingDialog = true
        } else {
            pairingAnswered = false
            showPairingDialog = false
        }
    }

    val enableBtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.discover() }
    val discoverableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    var permissionAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.all { it }) permissionAction?.invoke()
        permissionAction = null
    }

    fun withBluetoothPermissions(action: () -> Unit) {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val missing = needed.filter { context.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) action() else {
            permissionAction = action
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    fun scanBluetooth() {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null && !adapter.isEnabled) {
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else vm.discover()
        } catch (_: SecurityException) { vm.discover() }
    }

    fun startScan() {
        when (mode) {
            ConnectionMode.BLUETOOTH -> withBluetoothPermissions { scanBluetooth() }
            ConnectionMode.WIFI -> vm.discover()
        }
    }

    val devices: List<TransportTarget> = when (mode) {
        ConnectionMode.BLUETOOTH -> (btBonded + btDevices).distinctBy { it.id }
        ConnectionMode.WIFI -> tvDevices.map {
            TransportTarget(id = it.host + it.port, name = it.serviceName, kind = DeviceKind.TV, host = it.host, port = it.port)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)
    ) {
        item { ScreenHeader(stringResource(R.string.nav_connection), stringResource(R.string.hub_subtitle), Icons.Default.Bluetooth) }
        item {
            GlassPanel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusBadge(state)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
                        current?.let { Text(stringResource(R.string.cn_01, it.name), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    IconButton(onClick = { startScan() }) { Icon(Icons.Default.Search, stringResource(R.string.cn_02), tint = MaterialTheme.colorScheme.primary) }
                }
            }
        }
        item {
            GlassPanel(cornerRadius = 20.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = mode == ConnectionMode.BLUETOOTH,
                            onClick = { vm.setMode(ConnectionMode.BLUETOOTH) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            icon = { Icon(Icons.Default.Bluetooth, null, Modifier.size(18.dp)) }
                        ) { Text(stringResource(R.string.mode_bluetooth)) }
                        SegmentedButton(
                            selected = mode == ConnectionMode.WIFI,
                            onClick = { vm.setMode(ConnectionMode.WIFI) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            icon = { Icon(Icons.Default.Wifi, null, Modifier.size(18.dp)) }
                        ) { Text(stringResource(R.string.mode_wifi)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                        SessionPill(stringResource(R.string.mode_bluetooth), btState, Modifier.weight(1f))
                        SessionPill(stringResource(R.string.mode_wifi), wifiState, Modifier.weight(1f))
                    }
                    Text(stringResource(R.string.session_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { startScan() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(if (state == TransportState.SCANNING || isScanning && mode == ConnectionMode.WIFI) stringResource(R.string.cn_11) else stringResource(R.string.cn_12))
                }
                if (mode == ConnectionMode.BLUETOOTH) {
                    OutlinedButton(onClick = {
                        withBluetoothPermissions {
                            scanBluetooth()
                            vm.pairingMode()
                            discoverableLauncher.launch(vm.bluetooth.createDiscoverableIntent())
                        }
                    }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.cn_13), maxLines = 1) }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { vm.disconnect() },
                    enabled = current != null || state == TransportState.CONNECTED || state == TransportState.CONNECTING || state == TransportState.ERROR,
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.btn_disconnect)) }
                Button(
                    onClick = { (context as? android.app.Activity)?.finishAffinity() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
                ) { Text(stringResource(R.string.cn_04)) }
            }
        }
        update.available?.let { info ->
            item {
                GlassPanel(cornerRadius = 20.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.cn_05, info.version), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                        if (info.notes.isNotBlank()) Text(info.notes.take(220), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val dl = update.downloading
                            Button(onClick = { vm.downloadUpdate() }, enabled = dl == null) {
                                Text(if (dl != null) stringResource(R.string.cn_06, dl) else stringResource(R.string.update_now))
                            }
                            TextButton(onClick = { vm.dismissUpdate() }) { Text(stringResource(R.string.update_later)) }
                        }
                        update.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
        if (mode == ConnectionMode.WIFI && bridgeRunning) {
            item {
                GlassPanel(cornerRadius = 20.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.cn_14), fontWeight = FontWeight.Bold)
                        Text(vm.wifi.bridge.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.cn_15), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Text(if (mode == ConnectionMode.BLUETOOTH) stringResource(R.string.cn_16) else stringResource(R.string.cn_17), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground) }
        if (devices.isEmpty()) {
            item {
                GlassPanel(modifier = Modifier.fillMaxWidth()) {
                    Text(if (mode == ConnectionMode.BLUETOOTH) stringResource(R.string.cn_18) else stringResource(R.string.cn_19), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(devices, key = { it.id }) { target ->
            DeviceRow(target, current?.id == target.id && state == TransportState.CONNECTED) { vm.connect(target) }
        }
        if (mode == ConnectionMode.WIFI) {
            item {
                OutlinedButton(onClick = { vm.connectLaptopWithoutBluetooth() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.LaptopMac, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.cn_20))
                }
            }
        }
    }

    if (showPairingDialog) {
        PairingCodeDialog(
            onConfirm = { code -> pairingAnswered = true; vm.submitPairingCode(code); showPairingDialog = false },
            onCancel = { pairingAnswered = true; vm.cancelPairing(); showPairingDialog = false }
        )
    }
}

@Composable
private fun SessionPill(label: String, state: TransportState, modifier: Modifier = Modifier) {
    val connected = state == TransportState.CONNECTED
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(if (connected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, tint = if (connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun StatusBadge(state: TransportState) {
    val (color, icon, label) = when (state) {
        TransportState.CONNECTED -> Triple(MaterialTheme.colorScheme.secondary, Icons.Default.CheckCircle, stringResource(R.string.status_connected))
        TransportState.CONNECTING -> Triple(MaterialTheme.colorScheme.primary, Icons.Default.Search, stringResource(R.string.status_connecting))
        TransportState.SCANNING -> Triple(MaterialTheme.colorScheme.primary, Icons.Default.Search, stringResource(R.string.status_scanning))
        TransportState.ERROR -> Triple(MaterialTheme.colorScheme.error, Icons.Default.Error, stringResource(R.string.cn_23))
        TransportState.DISCONNECTED -> Triple(MaterialTheme.colorScheme.onSurfaceVariant, Icons.Default.RadioButtonUnchecked, stringResource(R.string.status_disconnected))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state == TransportState.SCANNING || state == TransportState.CONNECTING) CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = color)
        else Icon(icon, label, tint = color, modifier = Modifier.size(18.dp))
        Text(label, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DeviceRow(target: TransportTarget, connected: Boolean, onConnect: () -> Unit) {
    GlassPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(when (target.kind) { DeviceKind.TV -> Icons.Default.Tv; DeviceKind.LAPTOP -> Icons.Default.LaptopMac; DeviceKind.UNKNOWN -> Icons.Default.PhoneAndroid }, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(target.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(target.address ?: target.host ?: target.id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (connected) Icon(Icons.Default.CheckCircle, stringResource(R.string.status_connected), tint = MaterialTheme.colorScheme.secondary)
            else TextButton(onClick = onConnect) { Text(stringResource(R.string.btn_connect)) }
        }
    }
}

@Composable
private fun PairingCodeDialog(onConfirm: (String) -> Unit, onCancel: () -> Unit) {
    var code by remember { mutableStateOf("") }
    androidx.compose.ui.window.Dialog(onDismissRequest = onCancel) {
        GlassPanel {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.cn_26), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.cn_27), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = code, onValueChange = { if (it.length <= 6) code = it.uppercase() }, singleLine = true, label = { Text(stringResource(R.string.cn_28)) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.cn_29)) }
                    Button(onClick = { if (code.length == 6) onConfirm(code) }, enabled = code.length == 6) { Text(stringResource(R.string.btn_connect)) }
                }
            }
        }
    }
}

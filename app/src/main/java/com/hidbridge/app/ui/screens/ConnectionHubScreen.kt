// SegmentedButton APIs were experimental in some Material3 versions — the
// opt-in is harmless when the artifact marks them stable.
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hidbridge.app.MainViewModel
import com.hidbridge.app.transport.DeviceKind
import com.hidbridge.app.transport.TransportState
import com.hidbridge.app.transport.TransportTarget
import com.hidbridge.app.ui.GlassPanel
import androidx.compose.ui.res.stringResource
import com.hidbridge.app.R

@Composable
fun ConnectionHubScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val mode by vm.mode.collectAsStateWithLifecycle()
    val state by vm.connectionState.collectAsStateWithLifecycle()
    val status by vm.statusMessage.collectAsStateWithLifecycle()
    val btDevices by vm.bluetooth.discoveredDevices.collectAsStateWithLifecycle()
    val btBonded by vm.bluetooth.bondedDevices.collectAsStateWithLifecycle()
    val tvDevices by vm.wifi.discovery.devices.collectAsStateWithLifecycle()
    val isScanning by vm.wifi.discovery.isDiscovering.collectAsStateWithLifecycle()
    val pairingState by vm.wifi.pairingState.collectAsStateWithLifecycle()
    val update by vm.updateState.collectAsStateWithLifecycle()
    val current by vm.currentTarget.collectAsStateWithLifecycle()

    var showPairingDialog by remember { mutableStateOf(false) }
    // Latched once the user answers the prompt: WAITING_CODE stays set until
    // the secret round-trip finishes, so without this latch the dialog would
    // re-open mid-handshake — and a stray cancel there kills a pairing that
    // was actually succeeding.
    var pairingAnswered by remember { mutableStateOf(false) }

    // Bluetooth enable / discoverable launchers --------------------------------
    val enableBtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { vm.discover() }

    val discoverableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { /* device is now visible — hosts can connect to us */ }

    // Local-function declaration order matters in Kotlin: the launcher callback
    // closes over this var, which is assigned immediately afterwards.
    var proceedBtScan: () -> Unit = {}

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) proceedBtScan()
    }

    proceedBtScan = {
        // Permissions are in place — make sure the radio is on, then scan.
        // SecurityException is swallowed: discover() reports its own status.
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null && !adapter.isEnabled) {
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                vm.discover()
            }
        } catch (e: SecurityException) {
            vm.discover()
        }
    }

    fun ensurePermissionsThenScan() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ).filter {
                context.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION).filter {
                context.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        }
        if (needed.isEmpty()) {
            proceedBtScan()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    fun startScan() {
        when (mode) {
            MainViewModel.Mode.BLUETOOTH -> ensurePermissionsThenScan()
            MainViewModel.Mode.WIFI -> vm.discover()
        }
    }

    // Auto-show the PIN dialog while the TV handshake waits for the code
    if (pairingState == com.hidbridge.app.wifi.AndroidTvRemoteClient.SessionState.WAITING_CODE) {
        if (!pairingAnswered) showPairingDialog = true
    } else {
        pairingAnswered = false
        showPairingDialog = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---------------- status header ----------------
        GlassPanel {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatusBadge(state)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2
                    )
                    current?.let {
                        Text(
                            text = stringResource(R.string.cn_01, it.name),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = { startScan() }) {
                    Icon(Icons.Default.Search, contentDescription = stringResource(R.string.cn_02))
                }
            }
        }

        // ---------------- session controls: disconnect / exit ----------------
        GlassPanel(cornerRadius = 20.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { vm.disconnect() },
                    enabled = state == TransportState.CONNECTED ||
                        state == TransportState.CONNECTING,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.btn_disconnect))
                }
                Button(
                    onClick = {
                        vm.disconnect()
                        (context as? android.app.Activity)?.finishAffinity()
                    },
                    modifier = Modifier.weight(1f),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.cn_04))
                }
            }
        }

        // ---------------- update banner ----------------
        update.available?.let { info ->
            GlassPanel(cornerRadius = 20.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.cn_05, info.version),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (info.notes.isNotBlank()) {
                        Text(
                            text = info.notes.take(220),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 4
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val dl = update.downloading
                        Button(
                            onClick = { vm.downloadUpdate() },
                            enabled = dl == null
                        ) {
                            if (dl != null) {
                                Text(stringResource(R.string.cn_06, dl))
                            } else {
                                Text(stringResource(R.string.update_now))
                            }
                        }
                        TextButton(onClick = { vm.dismissUpdate() }) {
                            Text(stringResource(R.string.update_later))
                        }
                    }
                    update.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // ---------------- mode toggle ----------------
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = mode == MainViewModel.Mode.BLUETOOTH,
                onClick = { vm.setMode(MainViewModel.Mode.BLUETOOTH) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                icon = { Icon(Icons.Default.Bluetooth, null, Modifier.size(18.dp)) }
            ) { Text(stringResource(R.string.mode_bluetooth)) }
            SegmentedButton(
                selected = mode == MainViewModel.Mode.WIFI,
                onClick = { vm.setMode(MainViewModel.Mode.WIFI) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                icon = { Icon(Icons.Default.Wifi, null, Modifier.size(18.dp)) }
            ) { Text(stringResource(R.string.mode_wifi)) }
        }

        // ---------------- actions ----------------
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { startScan() }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (state == TransportState.SCANNING || isScanning) stringResource(R.string.cn_11) else stringResource(R.string.cn_12))
            }
            if (mode == MainViewModel.Mode.BLUETOOTH) {
                OutlinedButton(
                    onClick = {
                        try {
                            ensurePermissionsThenScan()
                            discoverableLauncher.launch(
                                vm.bluetooth.createDiscoverableIntent()
                            )
                        } catch (e: SecurityException) {
                            // Missing BLUETOOTH_ADVERTISE — ask for it first.
                            permissionLauncher.launch(
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                                    arrayOf(
                                        Manifest.permission.BLUETOOTH_ADVERTISE,
                                        Manifest.permission.BLUETOOTH_CONNECT
                                    )
                                else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.cn_13), maxLines = 1)
                }
            }
        }

        val bridgeRunning by vm.wifi.bridge.isRunning.collectAsStateWithLifecycle()
        if (mode == MainViewModel.Mode.WIFI && bridgeRunning) {
            GlassPanel(cornerRadius = 20.dp) {
                Column {
                    Text(stringResource(R.string.cn_14), fontWeight = FontWeight.Bold)
                    Text(
                        vm.wifi.bridge.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        stringResource(R.string.cn_15),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // ---------------- device list ----------------
        Text(
            text = if (mode == MainViewModel.Mode.BLUETOOTH) stringResource(R.string.cn_16) else stringResource(R.string.cn_17),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )

        val devices: List<TransportTarget> = when (mode) {
            MainViewModel.Mode.BLUETOOTH -> (btBonded + btDevices).distinctBy { it.id }
            MainViewModel.Mode.WIFI -> tvDevices.map {
                TransportTarget(
                    id = it.host + it.port,
                    name = it.serviceName,
                    kind = DeviceKind.TV,
                    host = it.host,
                    port = it.port
                )
            }
        }

        if (devices.isEmpty()) {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (mode == MainViewModel.Mode.BLUETOOTH)
                        stringResource(R.string.cn_18)
                    else
                        stringResource(R.string.cn_19),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(devices, key = { it.id }) { target ->
                DeviceRow(
                    target = target,
                    connected = current?.id == target.id && state == TransportState.CONNECTED,
                    onConnect = { vm.connect(target) }
                )
            }
            if (mode == MainViewModel.Mode.WIFI) {
                item {
                    OutlinedButton(
                        onClick = { vm.connectLaptopWithoutBluetooth() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.LaptopMac, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.cn_20))
                    }
                }
            }
        }
    }

    // ---------------- pairing PIN dialog ----------------
    if (showPairingDialog) {
        PairingCodeDialog(
            onConfirm = { code ->
                pairingAnswered = true
                vm.submitPairingCode(code)
                showPairingDialog = false
            },
            onCancel = {
                pairingAnswered = true
                vm.cancelPairing()
                showPairingDialog = false
            }
        )
    }
}

@Composable
private fun StatusBadge(state: TransportState) {
    val (color, icon, label) = when (state) {
        TransportState.CONNECTED ->
            Triple(MaterialTheme.colorScheme.secondary, Icons.Default.CheckCircle, stringResource(R.string.status_connected))
        TransportState.SCANNING, TransportState.CONNECTING ->
            Triple(MaterialTheme.colorScheme.primary, Icons.Default.Search, stringResource(R.string.status_scanning))
        TransportState.ERROR ->
            Triple(MaterialTheme.colorScheme.error, Icons.Default.Error, stringResource(R.string.cn_23))
        TransportState.DISCONNECTED ->
            Triple(MaterialTheme.colorScheme.onSurfaceVariant, Icons.Default.Error, stringResource(R.string.status_disconnected))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state == TransportState.SCANNING || state == TransportState.CONNECTING) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        } else {
            Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(18.dp))
        }
        Text(label, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DeviceRow(target: TransportTarget, connected: Boolean, onConnect: () -> Unit) {
    GlassPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                imageVector = when (target.kind) {
                    DeviceKind.TV -> Icons.Default.Tv
                    DeviceKind.LAPTOP -> Icons.Default.LaptopMac
                    DeviceKind.UNKNOWN -> Icons.Default.PhoneAndroid
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(target.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text(
                    target.address ?: target.host ?: target.id,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (connected) {
                Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.secondary)
            } else {
                TextButton(onClick = onConnect) { Text(stringResource(R.string.btn_connect)) }
            }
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
                Text(
                    stringResource(R.string.cn_27),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { if (it.length <= 6) code = it.uppercase() },
                    singleLine = true,
                    label = { Text(stringResource(R.string.cn_28)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.cn_29)) }
                    Button(
                        onClick = { if (code.length == 6) onConfirm(code) },
                        enabled = code.length == 6
                    ) { Text(stringResource(R.string.btn_connect)) }
                }
            }
        }
    }
}

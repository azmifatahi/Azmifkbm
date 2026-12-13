package com.hidbridge.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hidbridge.app.ui.screens.ConnectionHubScreen
import com.hidbridge.app.ui.screens.IrRemoteScreen
import com.hidbridge.app.ui.screens.KeyboardScreen
import com.hidbridge.app.ui.screens.SnippetsScreen
import com.hidbridge.app.ui.screens.TouchpadScreen
import com.hidbridge.app.ui.screens.TvRemoteScreen
import com.hidbridge.app.ui.theme.HidBridgeContent
import com.hidbridge.app.ui.theme.backgroundBrush

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Runtime permissions: Bluetooth (12+) / location (≤11) for discovery,
        // notifications for the update prompt.
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
            .launch(needed.toTypedArray())

        setContent {
            HidBridgeContent {
                val vm: MainViewModel = viewModel()
                AppRoot(vm)
            }
        }
    }
}

private data class Destination(
    val label: String,
    val icon: ImageVector,
    val content: @Composable (MainViewModel) -> Unit
)

private val destinations = listOf(
    Destination("الاتصال", Icons.Default.Bluetooth) { vm -> ConnectionHubScreen(vm) },
    Destination("الكيبورد", Icons.Default.Keyboard) { vm -> KeyboardScreen(vm) },
    Destination("اللمس", Icons.Default.Mouse) { vm -> TouchpadScreen(vm) },
    Destination("الريموت", Icons.Default.SettingsRemote) { vm -> TvRemoteScreen(vm) },
    Destination("أشعة", Icons.Default.Lightbulb) { vm -> IrRemoteScreen(vm) },
    Destination("الاختصارات", Icons.Default.TextSnippet) { vm -> SnippetsScreen(vm) }
)

@Composable
private fun AppRoot(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val toast by vm.toast.collectAsStateWithLifecycle()
    val update by vm.updateState.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf(0) }

    // One-shot toast messages (import/export errors, update availability…)
    LaunchedEffect(toast) {
        val message = toast ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        vm.consumeToast()
    }

    // Automatic update check on every launch — when GitHub has a newer
    // release the dialog pops up by itself, on ANY tab, and the update
    // downloads + installs straight from the app.
    LaunchedEffect(Unit) { vm.checkForUpdates() }

    // Returning from Settings (the "install unknown apps" permission screen)
    // or any other interruption: continue a pending install automatically.
    LifecycleResumeEffect(Unit) {
        vm.onAppResumed()
        onPauseOrDispose { }
    }

    update.available?.let { info ->
        AlertDialog(
            onDismissRequest = { vm.dismissUpdate() },
            title = { Text("يتوفر تحديث جديد — ${info.version}") },
            text = {
                Column {
                    Text(
                        "نزّله وثبّته مباشرة من هنا. نفس التوقيع تماماً، " +
                            "التثبيت يتم فوق النسخة الحالية بدون فقدان بياناتك."
                    )
                    Text(
                        "قد يطلب النظام أولاً السماح بتثبيت التطبيقات من هذا " +
                            "التطبيق — اسمح ثم يُتابَع التثبيت تلقائياً.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    update.downloading?.let { pct ->
                        Text(
                            "جاري التحميل… $pct%",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    update.error?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { vm.downloadUpdate() },
                    enabled = update.downloading == null
                ) {
                    Text(if (update.downloading != null) "جاري التحميل…" else "تحديث الآن")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.openUpdateInBrowser() }) {
                        Text("تنزيل من المتصفح")
                    }
                    TextButton(onClick = { vm.dismissUpdate() }) { Text("لاحقاً") }
                }
            }
        )
    }

    val dark = isSystemInDarkTheme()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush(dark, selected))
    ) {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar {
                    destinations.forEachIndexed { index, dest ->
                        NavigationBarItem(
                            selected = selected == index,
                            onClick = { selected = index },
                            icon = {
                                Icon(dest.icon, contentDescription = dest.label, modifier = Modifier.size(22.dp))
                            },
                            label = { Text(dest.label) }
                        )
                    }
                }
            }
        ) { padding ->
            Box(modifier = Modifier.padding(padding)) {
                // Keep the Connection Hub alive while other tabs are shown so
                // discovery results and the bridge keep running.
                val current = destinations[selected]
                current.content(vm)
            }
        }
    }
}

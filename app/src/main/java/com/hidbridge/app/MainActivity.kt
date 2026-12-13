package com.hidbridge.app

import android.Manifest
import android.content.Context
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
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hidbridge.app.ui.screens.ConnectionHubScreen
import com.hidbridge.app.ui.screens.KeyboardScreen
import com.hidbridge.app.ui.screens.SettingsScreen
import com.hidbridge.app.ui.screens.SnippetsScreen
import com.hidbridge.app.ui.screens.TouchpadScreen
import com.hidbridge.app.ui.screens.TvRemoteScreen
import com.hidbridge.app.ui.theme.HidBridgeContent
import com.hidbridge.app.ui.theme.backgroundBrush
import androidx.compose.ui.res.stringResource

class MainActivity : ComponentActivity() {

    /**
     * In-app language override (Settings → Language). The default keeps the
     * phone's own locale, so the app is Arabic on an Arabic phone and
     * English on an English one — automatically.
     *
     * IMPORTANT: this runs BEFORE super.attachBaseContext, so the Activity's
     * own ContextWrapper is not attached yet — every service (including
     * SharedPreferences) must be reached through [newBase], never through
     * `this`, or every launch dies with an NPE before the UI appears.
     */
    override fun attachBaseContext(newBase: Context) {
        val lang = try {
            newBase.getSharedPreferences("hidbridge_settings", Context.MODE_PRIVATE)
                .getString("app_lang", "") ?: ""
        } catch (e: Exception) {
            "" // never let language lookup block startup
        }
        super.attachBaseContext(if (lang.isEmpty()) newBase else localizedBase(newBase, lang))
    }

    private fun localizedBase(base: Context, lang: String): Context = try {
        val locale = java.util.Locale(lang)
        val config = android.content.res.Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        base.createConfigurationContext(config)
    } catch (e: Exception) {
        base
    }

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
    @androidx.annotation.StringRes val labelRes: Int,
    val icon: ImageVector,
    val content: @Composable (MainViewModel) -> Unit
)

private val destinations = listOf(
    Destination(R.string.nav_connection, Icons.Default.Bluetooth) { vm -> ConnectionHubScreen(vm) },
    Destination(R.string.nav_keyboard, Icons.Default.Keyboard) { vm -> KeyboardScreen(vm) },
    Destination(R.string.nav_touchpad, Icons.Default.Mouse) { vm -> TouchpadScreen(vm) },
    Destination(R.string.nav_remote, Icons.Default.SettingsRemote) { vm -> TvRemoteScreen(vm) },
    Destination(R.string.nav_snippets, Icons.Default.TextSnippet) { vm -> SnippetsScreen(vm) },
    Destination(R.string.nav_settings, Icons.Default.Settings) { vm -> SettingsScreen(vm) }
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
            title = { Text(stringResource(R.string.ma_06, info.version)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.ma_07) +
                            stringResource(R.string.ma_08)
                    )
                    Text(
                        stringResource(R.string.ma_09) +
                            stringResource(R.string.ma_10),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    update.downloading?.let { pct ->
                        Text(
                            stringResource(R.string.ma_11, pct),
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
                    Text(if (update.downloading != null) stringResource(R.string.update_downloading) else stringResource(R.string.update_now))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.openUpdateInBrowser() }) {
                        Text(stringResource(R.string.ma_14))
                    }
                    TextButton(onClick = { vm.dismissUpdate() }) { Text(stringResource(R.string.update_later)) }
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
                                Icon(
                                    dest.icon,
                                    contentDescription = stringResource(dest.labelRes),
                                    modifier = Modifier.size(22.dp)
                                )
                            },
                            label = {
                                // One line, always: six tabs on a narrow
                                // screen wrapped the longer labels (e.g.
                                // "الاختصارات") onto two rows.
                                Text(
                                    text = stringResource(dest.labelRes),
                                    maxLines = 1,
                                    softWrap = false,
                                    fontSize = 10.sp,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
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

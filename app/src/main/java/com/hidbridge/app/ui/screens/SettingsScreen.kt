package com.hidbridge.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hidbridge.app.BuildConfig
import com.hidbridge.app.MainViewModel
import com.hidbridge.app.R
import com.hidbridge.app.ui.GlassPanel
import com.hidbridge.app.ui.ScreenHeader

/**
 * Settings: provider/about info + the in-app language switch
 * (system default / العربية / English). The choice is stored in
 * `hidbridge_settings` and applied through MainActivity.attachBaseContext.
 */
@Composable
fun SettingsScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("hidbridge_settings", Context.MODE_PRIVATE)
    }
    var lang by remember { mutableStateOf(prefs.getString("app_lang", "") ?: "") }
    var theme by remember { mutableStateOf(prefs.getString("app_theme", "system") ?: "system") }

    fun applyLang(value: String) {
        if (lang == value) return
        prefs.edit().putString("app_lang", value).apply()
        lang = value
        (context as? Activity)?.recreate()
    }

    fun applyTheme(value: String) {
        if (theme == value) return
        prefs.edit().putString("app_theme", value).apply()
        theme = value
        (context as? Activity)?.recreate()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader(stringResource(R.string.nav_settings), stringResource(R.string.settings_subtitle), Icons.Default.Settings)

        // ---------------- about / provider ----------------
        GlassPanel {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.settings_about),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                InfoRow(
                    label = stringResource(R.string.settings_provider),
                    value = stringResource(R.string.settings_provider_value)
                )
                InfoRow(
                    label = stringResource(R.string.settings_version),
                    value = BuildConfig.VERSION_NAME
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.settings_source) + ":",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://github.com/azmifatahi/Azmifkbm")
                                )
                            )
                        } catch (_: Exception) {
                        }
                    }) {
                        Text("GitHub")
                    }
                }
                TextButton(onClick = { vm.checkForUpdates() }) { Text(stringResource(R.string.settings_check_update)) }
                Text(
                    stringResource(R.string.settings_github_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        GlassPanel {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                LangRow(stringResource(R.string.settings_theme_system), theme == "system") { applyTheme("system") }
                LangRow(stringResource(R.string.settings_theme_light), theme == "light") { applyTheme("light") }
                LangRow(stringResource(R.string.settings_theme_dark), theme == "dark") { applyTheme("dark") }
                Text(stringResource(R.string.settings_theme_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // ---------------- language ----------------
        GlassPanel {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.settings_language),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                LangRow(
                    label = stringResource(R.string.settings_lang_system),
                    selected = lang.isEmpty()
                ) { applyLang("") }
                LangRow(
                    label = stringResource(R.string.settings_lang_ar),
                    selected = lang == "ar"
                ) { applyLang("ar") }
                LangRow(
                    label = stringResource(R.string.settings_lang_en),
                    selected = lang == "en"
                ) { applyLang("en") }
                Text(
                    stringResource(R.string.settings_lang_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            label + ":",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "  " + value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun LangRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

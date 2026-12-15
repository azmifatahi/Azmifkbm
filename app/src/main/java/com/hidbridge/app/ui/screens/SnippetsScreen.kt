package com.hidbridge.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.hidbridge.app.data.SnippetEntity
import com.hidbridge.app.ui.GlassPanel
import com.hidbridge.app.ui.ScreenHeader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.res.stringResource
import com.hidbridge.app.R

/**
 * Full snippet manager: search, add, edit, delete plus JSON backup
 * export/import through the system file picker (SAF).
 */
@Composable
fun SnippetsScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val snippets by vm.searchedSnippets.collectAsStateWithLifecycle()
    val query by vm.snippetQuery.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<SnippetEntity?>(null) }
    var showDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            vm.exportSnippets { json ->
                try {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(json.toByteArray(Charsets.UTF_8))
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importSnippets(uri) { }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader(stringResource(R.string.nav_snippets), stringResource(R.string.snippets_subtitle), Icons.Default.TextSnippet)

        GlassPanel(cornerRadius = 20.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.snippets_title), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                    Button(onClick = { editing = null; showDialog = true }) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.sn_02))
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { vm.setSnippetQuery(it) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    placeholder = { Text(stringResource(R.string.snippets_search)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { exportLauncher.launch("hidbridge-snippets.json") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.FileUpload, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.sn_04))
                    }
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.FileDownload, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.sn_05))
                    }
                }
            }
        }

        if (snippets.isEmpty()) {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (query.isBlank()) stringResource(R.string.snippets_empty)
                    else stringResource(R.string.sn_07),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(snippets, key = { it.id }) { snippet ->
                SnippetRow(
                    snippet = snippet,
                    onEdit = { editing = snippet; showDialog = true },
                    onDelete = { vm.deleteSnippet(snippet) }
                )
            }
        }
    }

    if (showDialog) {
        SnippetDialog(
            existing = editing,
            onSave = { trigger, expansion ->
                vm.saveSnippet(trigger, expansion)
                showDialog = false
            },
            onDismiss = { showDialog = false }
        )
    }
}

@Composable
private fun SnippetRow(snippet: SnippetEntity, onEdit: () -> Unit, onDelete: () -> Unit) {
    GlassPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TriggerBadge(snippet.trigger)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    snippet.expansion.take(80) + if (snippet.expansion.length > 80) "…" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2
                )
                Text(
                    stringResource(R.string.sn_08, snippet.useCount) +
                        SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date(snippet.updatedAt)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, stringResource(R.string.sn_09), Modifier.size(20.dp))
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete, stringResource(R.string.snippets_delete), Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/** Small rounded trigger badge showing the shortcut itself. */
@Composable
private fun TriggerBadge(text: String) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .size(46.dp)
            .background(
                MaterialTheme.colorScheme.primaryContainer,
                RoundedCornerShape(12.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontWeight = FontWeight.ExtraBold,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1
        )
    }
}

@Composable
private fun SnippetDialog(
    existing: SnippetEntity?,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var trigger by remember { mutableStateOf(existing?.trigger ?: "") }
    var expansion by remember { mutableStateOf(existing?.expansion ?: "") }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassPanel {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (existing == null) stringResource(R.string.snippets_add) else stringResource(R.string.sn_12),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
                OutlinedTextField(
                    value = trigger,
                    onValueChange = { if (it.length <= 3) trigger = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.snippets_trigger)) },
                    supportingText = { Text("${trigger.length}/3") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = expansion,
                    onValueChange = { expansion = it },
                    label = { Text(stringResource(R.string.sn_14)) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.sn_15)) }
                    Button(
                        onClick = { onSave(trigger.trim(), expansion) },
                        enabled = trigger.isNotBlank() && expansion.isNotBlank()
                    ) { Text(stringResource(R.string.snippets_save)) }
                }
            }
        }
    }
}

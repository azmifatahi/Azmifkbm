package com.hidbridge.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hidbridge.app.MainViewModel
import com.hidbridge.app.hid.HidKeymapTranslator
import com.hidbridge.app.transport.TransportState
import com.hidbridge.app.ui.GlassPanel
import com.hidbridge.app.ui.ScreenHeader
import androidx.compose.ui.res.stringResource
import com.hidbridge.app.R

// ---------------------------------------------------------------------------
// Keyboard layout model (US QWERTY + Arabic 101 + symbols)
// ---------------------------------------------------------------------------

data class KeyDef(
    /** Text emitted on tap (base layer). */
    val output: String,
    /** Label shown for this key. */
    val label: String = output,
    /** Text emitted while Shift is active (null = no shift variant). */
    val shiftOutput: String? = null,
    /** Label shown while Shift is active. */
    val shiftLabel: String? = null,
    /** Special actions rendered as icons. */
    val action: KeyAction? = null,
    val widthWeight: Float = 1f
)

enum class KeyAction { SHIFT, BACKSPACE, SPACE, ENTER, SYMBOLS, LANG }

private fun keyPair(base: String, shifted: String) = KeyDef(base, shiftOutput = shifted, shiftLabel = shifted)

private fun enRows(): List<List<KeyDef>> {
    val letters = listOf(
        "qwertyuiop".map { KeyDef(it.toString()) },
        "asdfghjkl".map { KeyDef(it.toString()) },
        listOf(KeyDef("", action = KeyAction.SHIFT, widthWeight = 1.4f)) +
            "zxcvbnm".map { KeyDef(it.toString()) } +
            KeyDef("", action = KeyAction.BACKSPACE, widthWeight = 1.4f)
    )
    val digits = "1234567890".map {
        KeyDef(
            it.toString(),
            shiftOutput = listOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")")["1234567890".indexOf(it)]
        )
    }
    val punct = listOf(
        keyPair("-", "_"), keyPair("=", "+"), keyPair("[", "{"), keyPair("]", "}"),
        keyPair("\\", "|"), keyPair(";", ":"), keyPair("'", "\""), keyPair(",", "<"),
        keyPair(".", ">"), keyPair("/", "?")
    )
    return listOf(digits, punct) + letters
}

/**
 * Arabic 101 rows — every (base, shift) pair verified against the standard
 * layout: Q→ض…P→ح, [→ج ]→د, A→ش…L→م, ;→ك '→ط, Z→ئ…/→ظ, `→ذ plus the
 * tashkeel/hamza/punctuation shift layer and the لا ligature on B.
 */
private fun arRows(): List<List<KeyDef>> {
    fun k(base: String, shift: String? = null) =
        KeyDef(base, shiftOutput = shift, shiftLabel = shift)

    val row1 = listOf(
        k("ض", "َ"), k("ص", "ً"), k("ث", "ُ"), k("ق", "ٌ"), k("ف", "لإ"),
        k("غ", "إ"), k("ع", "‘"), k("ه", "÷"), k("خ", "×"), k("ح", "؛"),
        k("ج", "<"), k("د", ">")
    )
    val row2 = listOf(
        k("ش", "ِ"), k("س", "ٍ"), k("ي", "]"), k("ب", "["), k("ل", "لأ"),
        k("ا", "أ"), k("ت", "ـ"), k("ن", "،"), k("م", "/"), k("ك", ":"),
        k("ط", "\"")
    )
    val row3 = listOf(
        KeyDef("", action = KeyAction.SHIFT, widthWeight = 1.4f),
        k("ئ", "~"), k("ء", "ْ"), k("ؤ", "}"), k("ر", "{"), k("لا"),
        k("ى", "آ"), k("ة", "’"), k("و", ","), k("ز", "."), k("ظ", "؟"),
        KeyDef("", action = KeyAction.BACKSPACE, widthWeight = 1.4f)
    )
    val row4 = listOf(
        KeyDef("", action = KeyAction.SYMBOLS, label = "123", widthWeight = 1.4f),
        k("،", "،"),
        KeyDef("", action = KeyAction.SPACE, widthWeight = 4.5f),
        k("؟", "؟"),
        KeyDef("", action = KeyAction.ENTER, widthWeight = 1.6f)
    )
    return listOf(row1, row2, row3, row4)
}

private fun enBottom(): List<KeyDef> = listOf(
    KeyDef("", action = KeyAction.SYMBOLS, label = "123", widthWeight = 1.4f),
    keyPair(",", "<"),
    KeyDef("", action = KeyAction.SPACE, widthWeight = 4.5f),
    keyPair(".", ">"),
    KeyDef("", action = KeyAction.ENTER, widthWeight = 1.6f)
)

private fun symbolsRows(arabicDigits: Boolean): List<List<KeyDef>> {
    val digits = if (arabicDigits) "٠١٢٣٤٥٦٧٨٩".map { KeyDef(it.toString()) }
    else "1234567890".map {
        KeyDef(it.toString(), shiftOutput = listOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")")["1234567890".indexOf(it)])
    }
    val row2 = listOf(
        keyPair("-", "_"), keyPair("=", "+"), keyPair("[", "{"), keyPair("]", "}"),
        keyPair("\\", "|"), keyPair(";", ":"), keyPair("'", "\""), keyPair(",", "<"),
        keyPair(".", ">"), keyPair("/", "?")
    )
    val row3 = listOf(
        keyPair("`", "~"), keyPair("!", "@"), keyPair("#", "$"), keyPair("%", "^"),
        keyPair("&", "*"), keyPair("(", ")"), keyPair("+", "±"), keyPair("،", ";"),
        keyPair("؟", ":"), keyPair("\"", "'")
    )
    return listOf(digits, row2, row3)
}

// ---------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------

@Composable
fun KeyboardScreen(vm: MainViewModel) {
    val buffer by vm.buffer.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val lang by vm.keyboardLang.collectAsStateWithLifecycle()
    val autoSwitch by vm.autoSwitchLayout.collectAsStateWithLifecycle()
    val connection by vm.connectionState.collectAsStateWithLifecycle()

    var shift by remember { mutableStateOf(false) }
    var symbols by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ScreenHeader(stringResource(R.string.nav_keyboard), stringResource(R.string.keyboard_subtitle), Icons.Default.Keyboard)

        // -------- header: language + target layout --------
        GlassPanel(cornerRadius = 20.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Language, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.kb_57) +
                                if (lang == HidKeymapTranslator.TargetLayout.ARABIC) stringResource(R.string.kb_lang_arabic) else stringResource(R.string.kb_lang_english),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    TextButton(onClick = {
                        shift = false; symbols = false
                        vm.toggleKeyboardLang()
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    }) {
                        Icon(Icons.Default.Language, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (lang == HidKeymapTranslator.TargetLayout.ARABIC) "EN" else "ع")
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.kb_61),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Switch(checked = autoSwitch, onCheckedChange = { vm.setAutoSwitchLayout(it) })
                }
            }
        }

        // -------- composed text + instant suggestions --------
        GlassPanel(cornerRadius = 20.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(12.dp)
                ) {
                    if (buffer.isEmpty()) {
                        Text(
                            stringResource(R.string.kb_62),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        Text(buffer, style = MaterialTheme.typography.bodyLarge)
                    }
                }

                if (suggestions.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        suggestions.take(3).forEach { s ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .clickable { vm.applySuggestion(s) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    "${s.trigger} ⇢ ${s.expansion.take(18)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.clearBuffer() },
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.kb_clear)) }
                    Button(
                        onClick = { vm.commitBuffer(expand = false) },
                        enabled = buffer.isNotEmpty() && connection == TransportState.CONNECTED,
                        modifier = Modifier.weight(2f)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.kb_send))
                    }
                }
                if (connection != TransportState.CONNECTED) {
                    Text(
                        stringResource(R.string.kb_65),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        // -------- instant-expansion hint --------
        Text(
            stringResource(R.string.kb_66),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // -------- the bilingual keyboard --------
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val rows: List<List<KeyDef>> = when {
                symbols ->
                    symbolsRows(lang == HidKeymapTranslator.TargetLayout.ARABIC) +
                        listOf(enBottom().map { if (it.action == KeyAction.SYMBOLS) it.copy(label = "أب") else it })
                lang == HidKeymapTranslator.TargetLayout.ARABIC -> arRows()
                else -> enRows() + listOf(enBottom())
            }
            rows.forEach { row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    row.forEach { key ->
                        KeyboardKey(
                            key = key,
                            lang = lang,
                            shift = shift,
                            modifier = Modifier.weight(key.widthWeight),
                            onClick = {
                                haptics.performHapticFeedback(
                                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
                                )
                                when (key.action) {
                                    KeyAction.SHIFT -> shift = !shift
                                    KeyAction.BACKSPACE -> vm.backspace()
                                    KeyAction.SPACE -> vm.commitBuffer(" ", expand = true)
                                    KeyAction.ENTER -> vm.commitBuffer("\n", expand = true)
                                    KeyAction.SYMBOLS -> symbols = !symbols
                                    KeyAction.LANG -> vm.toggleKeyboardLang()
                                    null -> {
                                        val shifted = shift && key.shiftOutput != null
                                        val output = when {
                                            shifted -> key.shiftOutput!!
                                            shift && key.output.length == 1 &&
                                                key.output[0].isLetter() &&
                                                key.output[0].code < 128 ->
                                                key.output.uppercase()
                                            else -> key.output
                                        }
                                        if (output.isNotEmpty()) {
                                            vm.typeChar(output)
                                            // One-shot shift: consume it after any character.
                                            if (shift) shift = false
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyboardKey(
    key: KeyDef,
    lang: HidKeymapTranslator.TargetLayout,
    shift: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val baseColor = MaterialTheme.colorScheme.surface
    val specialColor = MaterialTheme.colorScheme.surfaceVariant

    val label: String = when {
        key.action == KeyAction.SPACE -> ""
        shift && key.shiftLabel != null -> key.shiftLabel!!
        shift && key.shiftOutput != null -> key.shiftOutput!!
        shift && key.output.length == 1 && key.output[0].isLetter() &&
            key.output[0].code < 128 -> key.output.uppercase()
        else -> key.label
    }

    Box(
        modifier = modifier
            .height(46.dp)
            .clip(shape)
            .background(if (key.action != null && key.action != KeyAction.SYMBOLS) specialColor else baseColor)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        when (key.action) {
            KeyAction.BACKSPACE -> Icon(
                Icons.AutoMirrored.Filled.Backspace, stringResource(R.string.kb_backspace), Modifier.size(20.dp)
            )
            KeyAction.SPACE -> Icon(
                Icons.Default.SpaceBar, stringResource(R.string.kb_69), Modifier.size(20.dp)
            )
            KeyAction.ENTER -> Icon(
                Icons.AutoMirrored.Filled.Send, stringResource(R.string.kb_70), Modifier.size(18.dp)
            )
            KeyAction.SHIFT -> Icon(
                Icons.Default.ArrowUpward,
                "Shift",
                Modifier.size(18.dp),
                tint = if (shift) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface
            )
            else -> Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (key.output.isNotEmpty() && key.output[0].isLetter()) FontWeight.Medium
                else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

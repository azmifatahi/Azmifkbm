package com.hidbridge.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hidbridge.app.MainViewModel
import com.hidbridge.app.ir.IrBrands
import com.hidbridge.app.ir.IrKey
import com.hidbridge.app.ui.GlassPanel

/**
 * Offline IR remote — brand tables captured from real remotes (Flipper-IRDB
 * + vetted open-source sets). Needs a phone with an IR blaster; no network,
 * no Wi-Fi, no Bluetooth.
 */
@Composable
fun IrRemoteScreen(vm: MainViewModel) {
    val available by vm.irAvailable.collectAsStateWithLifecycle()
    val brandIndex by vm.irBrandIndex.collectAsStateWithLifecycle()
    val message by vm.irMessage.collectAsStateWithLifecycle()
    val sweeping by vm.irSweepRunning.collectAsStateWithLifecycle()
    val brand = IrBrands.ALL[brandIndex]

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---------------- header ----------------
        GlassPanel {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "ريموت الأشعة (IR) — بدون نت أو بلوتوث",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (available) {
                    Text(
                        "جاهز · ${vm.irCarrierInfo} · وجّه الهاتف نحو الجهاز",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        "هذا الهاتف بدون مستشعر أشعة IR — الإرسال غير ممكن هنا " +
                            "(معظم هواتف شياومي/هواوي/سامسونج القديمة تملكه).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        // ---------------- brand picker ----------------
        GlassPanel {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "اختر ماركة التلفاز (${IrBrands.ALL.size} ماركة)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IrBrands.ALL.forEachIndexed { index, item ->
                        FilterChip(
                            selected = index == brandIndex,
                            onClick = { vm.selectIrBrand(index) },
                            label = { Text(item.name, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        }

        // ---------------- the remote ----------------
        GlassPanel(cornerRadius = 24.dp) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // power / source / mute
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    IrButton(
                        label = IrKey.POWER.label,
                        enabled = available && IrKey.POWER in brand.signals,
                        destructive = true
                    ) { vm.sendIrKey(IrKey.POWER) }
                    IrButton(
                        label = IrKey.SOURCE.label,
                        enabled = available && IrKey.SOURCE in brand.signals
                    ) { vm.sendIrKey(IrKey.SOURCE) }
                    IrButton(
                        label = IrKey.MUTE.label,
                        enabled = available && IrKey.MUTE in brand.signals
                    ) { vm.sendIrKey(IrKey.MUTE) }
                }

                // navigation pad + rockers
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IrButton(
                            label = "▲",
                            enabled = available && IrKey.UP in brand.signals,
                            modifier = Modifier.size(52.dp)
                        ) { vm.sendIrKey(IrKey.UP) }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IrButton(
                                label = "◀",
                                enabled = available && IrKey.LEFT in brand.signals,
                                modifier = Modifier.size(52.dp)
                            ) { vm.sendIrKey(IrKey.LEFT) }
                            IrButton(
                                label = IrKey.OK.label,
                                enabled = available && IrKey.OK in brand.signals,
                                modifier = Modifier.size(52.dp)
                            ) { vm.sendIrKey(IrKey.OK) }
                            IrButton(
                                label = "▶",
                                enabled = available && IrKey.RIGHT in brand.signals,
                                modifier = Modifier.size(52.dp)
                            ) { vm.sendIrKey(IrKey.RIGHT) }
                        }
                        IrButton(
                            label = "▼",
                            enabled = available && IrKey.DOWN in brand.signals,
                            modifier = Modifier.size(52.dp)
                        ) { vm.sendIrKey(IrKey.DOWN) }
                    }

                    // volume rocker
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IrButton(
                            label = IrKey.VOL_UP.label,
                            enabled = available && IrKey.VOL_UP in brand.signals,
                            modifier = Modifier.width(72.dp)
                        ) { vm.sendIrKey(IrKey.VOL_UP) }
                        Spacer(Modifier.height(6.dp))
                        IrButton(
                            label = IrKey.VOL_DOWN.label,
                            enabled = available && IrKey.VOL_DOWN in brand.signals,
                            modifier = Modifier.width(72.dp)
                        ) { vm.sendIrKey(IrKey.VOL_DOWN) }
                    }

                    // channel rocker
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IrButton(
                            label = IrKey.CH_UP.label,
                            enabled = available && IrKey.CH_UP in brand.signals,
                            modifier = Modifier.width(72.dp)
                        ) { vm.sendIrKey(IrKey.CH_UP) }
                        Spacer(Modifier.height(6.dp))
                        IrButton(
                            label = IrKey.CH_DOWN.label,
                            enabled = available && IrKey.CH_DOWN in brand.signals,
                            modifier = Modifier.width(72.dp)
                        ) { vm.sendIrKey(IrKey.CH_DOWN) }
                    }
                }

                // digits
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        listOf(IrKey.DIGIT1, IrKey.DIGIT2, IrKey.DIGIT3),
                        listOf(IrKey.DIGIT4, IrKey.DIGIT5, IrKey.DIGIT6),
                        listOf(IrKey.DIGIT7, IrKey.DIGIT8, IrKey.DIGIT9),
                        listOf(IrKey.MENU, IrKey.DIGIT0, IrKey.BACK),
                    ).forEach { rowKeys ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowKeys.forEach { key ->
                                IrButton(
                                    label = key.label,
                                    enabled = available && key in brand.signals,
                                    modifier = Modifier.width(64.dp)
                                ) { vm.sendIrKey(key) }
                            }
                        }
                    }
                }

                // home
                IrButton(
                    label = IrKey.HOME.label,
                    enabled = available && IrKey.HOME in brand.signals
                ) { vm.sendIrKey(IrKey.HOME) }
            }
        }

        // ---------------- auto test (sweep) ----------------
        GlassPanel(cornerRadius = 20.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.toggleIrSweep() },
                    enabled = available,
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (sweeping) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    }
                ) {
                    Text(if (sweeping) "إيقاف الاختبار التلقائي" else "اختبار تلقائي — ابحث عن كود الطاقة")
                }
                Text(
                    "ما تعرف ماركة تلفازك؟ اضغط الاختبار ووجّه الهاتف نحو التلفاز — " +
                        "يمر على كل أكواد الطاقة المعروفة واحدة واحدة، والتلفاز يردّ لحظة " +
                        "الوصول الكود الصحيح. أوقف الاختبار عند أول استجابة.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun IrButton(
    label: String,
    enabled: Boolean,
    destructive: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = if (modifier == Modifier) RoundedCornerShape(14.dp) else CircleShape
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.then(Modifier.size(width = 64.dp, height = 44.dp).let { Modifier }),
        shape = RoundedCornerShape(14.dp),
        colors = if (destructive) {
            ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
        } else {
            ButtonDefaults.outlinedButtonColors()
        }
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

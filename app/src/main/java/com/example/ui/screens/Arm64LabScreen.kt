package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.Arm64CheckItem
import com.example.data.model.Arm64Report
import com.example.data.model.CheckStatus
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.AmberCaution
import com.example.ui.theme.AmethystPulse
import com.example.ui.theme.ArcaneAzure
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CrispIce
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.SlateDim

@Composable
fun Arm64LabScreen(
    report: Arm64Report,
    onRunDiagnostics: () -> Unit
) {
    val context = LocalContext.current
    val t = report.telemetry

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(12.dp))
            TelemetryCard(borderColor = AmethystPulse.copy(alpha = 0.45f)) {
                SectionHeader(
                    title = "ARM64 Feasibility Harness",
                    subtitle = "Device-only diagnostics — reports real capabilities without fake server emulation.",
                    trailing = {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = AmethystPulse)
                    }
                )
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricBox(
                        label = "DEVICE",
                        value = t.displayDeviceName,
                        sub = "Android ${t.androidVersion} (API ${t.sdkInt})",
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        label = "PRIMARY ABI",
                        value = t.primaryAbi.ifBlank { "—" },
                        sub = "${t.cpuCores} CPU cores",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricBox(
                        label = "FREE RAM",
                        value = "${t.ramAvailableMb} MB",
                        sub = "of ${t.ramTotalMb} MB total",
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        label = "FREE STORAGE",
                        value = "${t.storageFreeMb / 1024} GB",
                        sub = "${t.storageFreeMb} MB available",
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onRunDiagnostics,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("run_arm64_scan_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_run_diagnostics))
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                try {
                                    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(fallback)
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Open system Settings → Apps → Battery to disable optimization.", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("battery_settings_button")
                    ) {
                        Icon(Icons.Filled.BatteryChargingFull, contentDescription = "Battery settings", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        items(report.checks, key = { it.id }) { check ->
            CheckCard(
                item = check,
                onOpenPackage = { pkg -> launchAppPackage(context, pkg) }
            )
        }

        item {
            TelemetryCard(borderColor = ArcaneAzure.copy(alpha = 0.35f)) {
                Text(
                    text = "Terraria 1.4.6 ARM64 Findings Summary",
                    style = MaterialTheme.typography.titleMedium,
                    color = CrispIce
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "• Official Linux dedicated server is x86_64 (.NET/Mono) — native ARM64 Android APK execution is blocked by architecture and W^X / Play DCL policy.\n" +
                        "• All Android phones (ARM64, ARMv7, or x86_64; 3 GB–16 GB+ RAM) can run this coordinator app and acquire the host lock unrestricted.\n" +
                        "• External Termux + proot-distro (Debian) + Box64 testing must verify memory pressure and 1.4.6 GameNetworkingSockets crossplay libs on actual phones.\n" +
                        "• No server uptime or multiplayer player counts are fabricated inside this app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSteel
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun MetricBox(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = ObsidianElevated,
        border = BorderStroke(1.dp, ObsidianBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = SlateDim)
            Spacer(modifier = Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, color = CrispIce, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MutedSteel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CheckCard(
    item: Arm64CheckItem,
    onOpenPackage: (String) -> Unit
) {
    val color = when (item.status) {
        CheckStatus.VERIFIED -> EmeraldVerified
        CheckStatus.INFO -> ArcaneAzure
        CheckStatus.HARDWARE_TEST_REQUIRED -> AmberCaution
        CheckStatus.MISSING -> MutedSteel
        CheckStatus.OS_RESTRICTED -> CoralAlert
    }
    val icon = when (item.status) {
        CheckStatus.VERIFIED -> Icons.Filled.CheckCircle
        CheckStatus.INFO -> Icons.Filled.Info
        CheckStatus.HARDWARE_TEST_REQUIRED, CheckStatus.OS_RESTRICTED -> Icons.Filled.WarningAmber
        CheckStatus.MISSING -> Icons.Filled.Info
    }

    TelemetryCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                color = CrispIce,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            StatusPill(text = item.status.label, color = color, icon = icon)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = item.summary,
            style = MaterialTheme.typography.labelMedium,
            color = color
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = item.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MutedSteel
        )
        if (item.actionPackage != null && item.status != CheckStatus.MISSING) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = { onOpenPackage(item.actionPackage) },
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.height(48.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Open App")
            }
        }
    }
}

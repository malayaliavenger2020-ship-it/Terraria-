package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.NetworkEndpoint
import com.example.data.model.ProbeResult
import com.example.data.model.SharedWorld
import com.example.data.model.TransportType
import com.example.data.model.WorldSize
import com.example.diagnostics.DeviceTelemetryCollector
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.AbyssalSlate
import com.example.ui.theme.ArcaneAzure
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CoralContainer
import com.example.ui.theme.CrispIce
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.SlateDim
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetworkSettingsScreen(
    currentUid: String,
    selectedWorld: SharedWorld?,
    endpoints: List<NetworkEndpoint>,
    selectedEndpointId: String?,
    manualHost: String,
    manualPort: String,
    probeResult: ProbeResult?,
    isProbing: Boolean,
    onRefreshEndpoints: () -> Unit,
    onSelectEndpoint: (String) -> Unit,
    onManualEndpointChange: (String, String) -> Unit,
    onProbeEndpoint: (String, Int) -> Unit,
    onSaveWorldSettings: (Long, Long, WorldSize) -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    var retentionSlider by remember(selectedWorld?.id, selectedWorld?.retentionLimit) {
        mutableFloatStateOf((selectedWorld?.retentionLimit ?: 5L).toFloat())
    }
    var idleSlider by remember(selectedWorld?.id, selectedWorld?.idleTimeoutSeconds) {
        mutableFloatStateOf((selectedWorld?.idleTimeoutSeconds ?: 180L).toFloat())
    }

    val activeProbeHost = manualHost.trim().ifBlank {
        endpoints.firstOrNull { it.id == selectedEndpointId }?.address
            ?: endpoints.firstOrNull()?.address
            ?: ""
    }
    val activeProbePort = manualPort.trim().toIntOrNull()?.coerceIn(1, 65535) ?: 7777

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Multi-transport discovery card
        TelemetryCard(borderColor = ArcaneAzure.copy(alpha = 0.4f)) {
            SectionHeader(
                title = "Multiplayer Networking",
                subtitle = "Tailscale is optional — use LAN, Mobile Hotspot, Tailscale, ZeroTier, or manual IP:Port.",
                trailing = {
                    IconButton(
                        onClick = onRefreshEndpoints,
                        modifier = Modifier.testTag("refresh_network_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh network interfaces", tint = ArcaneAzure)
                    }
                }
            )
            Spacer(modifier = Modifier.height(10.dp))

            if (endpoints.isEmpty()) {
                Text(
                    text = "No active non-loopback network interfaces detected. Connect to Wi-Fi, turn on a mobile hotspot, or enable an optional mesh VPN.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSteel
                )
            } else {
                endpoints.forEachIndexed { idx, ep ->
                    if (idx > 0) Spacer(modifier = Modifier.height(8.dp))
                    val selected = ep.id == selectedEndpointId || (selectedEndpointId == null && idx == 0)
                    Surface(
                        onClick = { onSelectEndpoint(ep.id) },
                        shape = RoundedCornerShape(14.dp),
                        color = ObsidianElevated,
                        border = BorderStroke(1.dp, if (selected) ArcaneAzure else ObsidianBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selected, onClick = { onSelectEndpoint(ep.id) })
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${ep.address}:${ep.port}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = CrispIce
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    StatusPill(
                                        text = ep.transportType.label,
                                        color = if (ep.transportType == TransportType.MESH_VPN) EmeraldVerified else ArcaneAzure,
                                        icon = if (ep.transportType == TransportType.MESH_VPN) Icons.Filled.VpnLock else Icons.Filled.Lan
                                    )
                                }
                                Text(ep.detail, style = MaterialTheme.typography.labelSmall, color = MutedSteel)
                            }
                            IconButton(
                                onClick = { copyToClipboard(context, "Endpoint", "${ep.address}:${ep.port}") }
                            ) {
                                Icon(
                                    Icons.Filled.ContentCopy,
                                    contentDescription = stringResource(R.string.action_copy_endpoint),
                                    tint = MutedSteel,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("Manual Endpoint Override (optional)", style = MaterialTheme.typography.labelSmall, color = SlateDim)
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = manualHost,
                    onValueChange = { onManualEndpointChange(it, manualPort) },
                    label = { Text("IPv4 / Host") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(2f)
                        .testTag("manual_host_input")
                )
                OutlinedTextField(
                    value = manualPort,
                    onValueChange = { onManualEndpointChange(manualHost, it.filter { c -> c.isDigit() }.take(5)) },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { onProbeEndpoint(activeProbeHost, activeProbePort) },
                enabled = activeProbeHost.isNotBlank() && !isProbing,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("probe_port_button")
            ) {
                if (isProbing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = AbyssalSlate,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Probing $activeProbeHost:$activeProbePort…")
                } else {
                    Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_probe_port))
                }
            }

            if (probeResult != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = if (probeResult.reachable) EmeraldContainer else CoralContainer,
                    border = BorderStroke(
                        1.dp,
                        if (probeResult.reachable) EmeraldVerified.copy(alpha = 0.5f) else CoralAlert.copy(alpha = 0.5f)
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (probeResult.reachable) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = if (probeResult.reachable) EmeraldVerified else CoralAlert,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${probeResult.endpoint} — ${probeResult.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = CrispIce
                        )
                    }
                }
            }
        }

        // Optional VPN shortcut row
        TelemetryCard {
            Text("Optional Mesh VPN Helpers", style = MaterialTheme.typography.titleSmall, color = CrispIce)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "For remote play across mobile data (CGNAT), install either free Tailscale or ZeroTier and tap below.",
                style = MaterialTheme.typography.bodySmall,
                color = MutedSteel
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { launchAppPackage(context, DeviceTelemetryCollector.PKG_TAILSCALE) },
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Tailscale")
                }
                OutlinedButton(
                    onClick = { launchAppPackage(context, DeviceTelemetryCollector.PKG_ZEROTIER) },
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("ZeroTier")
                }
            }
        }

        // World retention & idle timeout settings
        if (selectedWorld != null) {
            val isWorldOwner = selectedWorld.ownerUid == currentUid
            TelemetryCard {
                Text("Backup & Safety Policy", style = MaterialTheme.typography.titleSmall, color = CrispIce)
                if (!isWorldOwner) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Only the world owner can edit room policy settings.",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateDim
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Backup retention limit: ${retentionSlider.roundToInt()} versions (helps stay inside 1 GiB free tier)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSteel
                )
                Slider(
                    value = retentionSlider,
                    onValueChange = { retentionSlider = it },
                    enabled = isWorldOwner,
                    valueRange = 2f..10f,
                    steps = 7
                )
                Text(
                    "Idle disconnect countdown: ${idleSlider.roundToInt()}s",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSteel
                )
                Slider(
                    value = idleSlider,
                    onValueChange = { idleSlider = it },
                    enabled = isWorldOwner,
                    valueRange = 60f..600f,
                    steps = 8
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorldSize.entries.forEach { ws ->
                        FilterChip(
                            selected = selectedWorld.parsedSize == ws,
                            enabled = isWorldOwner,
                            onClick = {
                                onSaveWorldSettings(
                                    retentionSlider.roundToInt().toLong(),
                                    idleSlider.roundToInt().toLong(),
                                    ws
                                )
                            },
                            label = { Text(ws.label) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        onSaveWorldSettings(
                            retentionSlider.roundToInt().toLong(),
                            idleSlider.roundToInt().toLong(),
                            selectedWorld.parsedSize
                        )
                    },
                    enabled = isWorldOwner,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_world_settings_button")
                ) {
                    Text(if (isWorldOwner) "Save Policy" else "Owner Only")
                }
            }
        }

        // Sign out card
        OutlinedButton(
            onClick = onSignOut,
            border = BorderStroke(1.dp, CoralAlert.copy(alpha = 0.5f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralAlert),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("sign_out_button")
        ) {
            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.action_sign_out))
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

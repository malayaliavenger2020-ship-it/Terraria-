package com.example.ui.screens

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
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.HostLock
import com.example.data.model.SharedWorld
import com.example.data.model.VersionStatus
import com.example.data.model.WorldVersion
import com.example.data.storage.WorldChunkEngine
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
fun VersionsVaultScreen(
    currentUid: String,
    selectedWorld: SharedWorld?,
    versions: List<WorldVersion>,
    hostLock: HostLock?,
    nowTickMs: Long,
    isBusy: Boolean,
    hasMoreVersions: Boolean,
    formatRelativeTime: (Long?) -> String,
    onImportNewVersion: () -> Unit,
    onExportVersion: (WorldVersion) -> Unit,
    onRestoreVersion: (WorldVersion) -> Unit,
    onPruneBackups: () -> Unit,
    onLoadMoreVersions: () -> Unit
) {
    val activeLock = hostLock != null && hostLock.locked && !hostLock.expiredAt(nowTickMs)
    val totalCompressedBytes = versions.sumOf { it.compressedSizeBytes }
    val isOwner = selectedWorld?.ownerUid == currentUid
    val hasPrunableVersions = selectedWorld != null && versions
        .filter { it.id != selectedWorld.activeVersionId && it.parsedStatus != VersionStatus.UPLOADING }
        .drop((selectedWorld.retentionLimit.toInt() - 1).coerceAtLeast(0))
        .any { isOwner || it.uploadedByUid == currentUid }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(12.dp))
            TelemetryCard(borderColor = AmethystPulse.copy(alpha = 0.4f)) {
                SectionHeader(
                    title = "Version History & Backup Vault",
                    subtitle = if (selectedWorld != null) {
                        "Keeping up to ${selectedWorld.retentionLimit} committed snapshots in free chunked Firestore."
                    } else {
                        "Create or join a shared world first."
                    },
                    trailing = {
                        Icon(Icons.Filled.History, contentDescription = null, tint = AmethystPulse)
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("CLOUD FOOTPRINT", style = MaterialTheme.typography.labelSmall, color = SlateDim)
                        Text(
                            text = WorldChunkEngine.formatBytes(totalCompressedBytes),
                            style = MaterialTheme.typography.titleLarge,
                            color = CrispIce
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("SNAPSHOTS", style = MaterialTheme.typography.labelSmall, color = SlateDim)
                        Text(
                            text = "${versions.size} total",
                            style = MaterialTheme.typography.titleLarge,
                            color = EmeraldVerified
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onImportNewVersion,
                        enabled = selectedWorld != null && !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("vault_import_button")
                    ) {
                        Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_import_world))
                    }
                    OutlinedButton(
                        onClick = onPruneBackups,
                        enabled = selectedWorld != null && !isBusy && hasPrunableVersions,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("vault_prune_button")
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Prune Old")
                    }
                }
                if (activeLock) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Rollbacks are disabled while ${hostLock?.hostName} holds the active host lock.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberCaution
                    )
                }
            }
        }

        if (versions.isEmpty()) {
            item {
                TelemetryCard {
                    Text(
                        text = "No cloud snapshots uploaded yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = CrispIce
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Import your Terraria Mobile 1.4.6 .wld file via the Android picker. It will be Gzip-compressed, split into 500 KB chunks, and SHA-256 verified before commit.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel
                    )
                }
            }
        } else {
            items(versions, key = { it.id }) { ver ->
                val isActive = selectedWorld?.activeVersionId == ver.id
                val statusColor = when (ver.parsedStatus) {
                    VersionStatus.COMMITTED -> if (isActive) EmeraldVerified else ArcaneAzure
                    VersionStatus.UPLOADING -> AmberCaution
                    VersionStatus.CORRUPTED -> CoralAlert
                    VersionStatus.ARCHIVED -> SlateDim
                }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (isActive) ObsidianElevated else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isActive) EmeraldVerified.copy(alpha = 0.5f) else ObsidianBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "v${ver.versionNumber}",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = CrispIce
                                )
                                if (isActive) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    StatusPill(
                                        text = "ACTIVE",
                                        color = EmeraldVerified,
                                        icon = Icons.Filled.Verified
                                    )
                                }
                            }
                            StatusPill(text = ver.parsedStatus.label, color = statusColor)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${ver.uploadedByDevice}  •  ${formatRelativeTime(ver.committedAt?.toDate()?.time ?: ver.createdAt?.toDate()?.time)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSteel
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Raw ${WorldChunkEngine.formatBytes(ver.rawSizeBytes)} → Gzip ${WorldChunkEngine.formatBytes(ver.compressedSizeBytes)} (${ver.chunkCount} chunks) • ${WorldChunkEngine.shortHash(ver.rawSha256)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateDim
                        )
                        if (ver.notes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = ver.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = CrispIce.copy(alpha = 0.8f)
                            )
                        }
                        if (ver.parsedStatus == VersionStatus.COMMITTED) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onExportVersion(ver) },
                                    enabled = !isBusy,
                                    border = BorderStroke(1.dp, ArcaneAzure.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("export_version_${ver.versionNumber}")
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_export_world))
                                }
                                val canRestore = isOwner || ver.uploadedByUid == currentUid
                                if (!isActive && canRestore) {
                                    Button(
                                        onClick = { onRestoreVersion(ver) },
                                        enabled = !isBusy && !activeLock,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("restore_version_${ver.versionNumber}")
                                    ) {
                                        Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Restore")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (hasMoreVersions) {
            item {
                OutlinedButton(
                    onClick = onLoadMoreVersions,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("load_more_versions_button")
                ) {
                    Text("Load Older Snapshots")
                }
            }
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}

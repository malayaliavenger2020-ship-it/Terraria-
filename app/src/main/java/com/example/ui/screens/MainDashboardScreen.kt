package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.CachedWorldEntity
import com.example.data.local.PendingTransferEntity
import com.example.data.model.CloudSyncStatus
import com.example.data.model.ConnectionState
import com.example.data.model.HostLock
import com.example.data.model.SharedWorld
import com.example.data.model.TransferProgress
import com.example.data.model.UiState
import com.example.data.model.WorldMember
import com.example.data.model.WorldSize
import com.example.data.storage.WorldChunkEngine
import com.example.diagnostics.DeviceTelemetryCollector
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.AbyssalSlate
import com.example.ui.theme.AmberCaution
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmethystPulse
import com.example.ui.theme.ArcaneAzure
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CoralContainer
import com.example.ui.theme.CrispIce
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SlateDim

@Composable
fun MainDashboardScreen(
    currentUid: String,
    worldsState: UiState<List<SharedWorld>>,
    selectedWorld: SharedWorld?,
    hostLock: HostLock?,
    members: List<WorldMember>,
    pendingTransfer: PendingTransferEntity?,
    cachedWorld: CachedWorldEntity?,
    syncStatus: CloudSyncStatus,
    progress: TransferProgress,
    nowTickMs: Long,
    idleCountdownSec: Int?,
    isBusy: Boolean,
    showShutdownGate: Boolean,
    bannerMessage: String?,
    formatRelativeTime: (Long?) -> String,
    onDismissBanner: () -> Unit,
    onSelectWorld: (String) -> Unit,
    onCreateWorld: (String, WorldSize, String) -> Unit,
    onJoinWorld: (String) -> Unit,
    onImportWorld: () -> Unit,
    onImportAfterShutdown: () -> Unit,
    onResumeUpload: () -> Unit,
    onStartHosting: () -> Unit,
    onOpenShutdownGate: () -> Unit,
    onDismissShutdownGate: () -> Unit,
    onReleaseWithoutUpload: () -> Unit,
    onForceReleaseExpiredLock: () -> Unit,
    onJoinFriendProbe: (String, Int) -> Unit,
    onOpenArm64Lab: () -> Unit,
    onOpenNetworkTab: () -> Unit
) {
    val context = LocalContext.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var showWorldSwitcher by remember { mutableStateOf(false) }
    var showForceReleaseConfirm by remember { mutableStateOf(false) }

    val amIHost = hostLock != null && hostLock.locked && hostLock.hostUid == currentUid
    val lockExpired = hostLock?.expiredAt(nowTickMs) ?: true
    val isPartnerHosting = hostLock != null && hostLock.locked && hostLock.hostUid != currentUid && !lockExpired
    val isStaleForeignLock = hostLock != null && hostLock.locked && hostLock.hostUid != currentUid && lockExpired

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Banner toast/alert
        AnimatedVisibility(visible = bannerMessage != null) {
            Surface(
                color = ObsidianElevated,
                border = BorderStroke(1.dp, ArcaneAzure.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = bannerMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = CrispIce,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismissBanner) {
                        Text("OK", color = ArcaneAzure)
                    }
                }
            }
        }

        // Handle Loading / Error / Empty states
        when (worldsState) {
            is UiState.Loading -> {
                TelemetryCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = ArcaneAzure,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Connecting to Firestore world rooms…", color = MutedSteel)
                    }
                }
            }
            is UiState.Error -> {
                TelemetryCard(
                    containerColor = CoralContainer,
                    borderColor = CoralAlert.copy(alpha = 0.5f)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = CoralAlert)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(worldsState.message, color = CoralAlert, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            is UiState.Success -> {
                if (worldsState.data.isEmpty() || selectedWorld == null) {
                    EmptyWorldCard(
                        onCreateClick = { showCreateDialog = true },
                        onJoinClick = { showJoinDialog = true }
                    )
                } else {
                    // 1. SHARED WORLD HERO CARD
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                    ) {
                        Image(
                            painter = painterResource(R.drawable.img_hero_cavern_1797624688670),
                            contentDescription = "Shared world banner",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .matchParentSize()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            AbyssalSlate.copy(alpha = 0.55f),
                                            AbyssalSlate.copy(alpha = 0.90f),
                                            ObsidianSurface.copy(alpha = 0.98f)
                                        )
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatusPill(
                                    text = "SHARED WORLD  •  ${selectedWorld.terrariaVersion}",
                                    color = ArcaneAzure,
                                    icon = Icons.Filled.Dns
                                )
                                Box {
                                    Row {
                                        IconButton(
                                            onClick = { showWorldSwitcher = true },
                                            modifier = Modifier.testTag("switch_world_button")
                                        ) {
                                            Icon(
                                                Icons.Filled.FolderOpen,
                                                contentDescription = "Switch world",
                                                tint = CrispIce,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { showCreateDialog = true },
                                            modifier = Modifier.testTag("create_world_button")
                                        ) {
                                            Icon(
                                                Icons.Filled.Add,
                                                contentDescription = "Create world",
                                                tint = CrispIce,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showWorldSwitcher,
                                        onDismissRequest = { showWorldSwitcher = false }
                                    ) {
                                        worldsState.data.forEach { w ->
                                            DropdownMenuItem(
                                                text = { Text("${w.name} (${w.inviteCode})") },
                                                onClick = {
                                                    onSelectWorld(w.id)
                                                    showWorldSwitcher = false
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Join via invite code…") },
                                            onClick = {
                                                showWorldSwitcher = false
                                                showJoinDialog = true
                                            }
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = selectedWorld.name,
                                style = MaterialTheme.typography.headlineLarge,
                                color = CrispIce,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = ObsidianElevated.copy(alpha = 0.85f),
                                    border = BorderStroke(1.dp, ObsidianBorder)
                                ) {
                                    Text(
                                        text = "${selectedWorld.parsedSize.label}  •  v${selectedWorld.activeVersionNumber}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = CrispIce,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = ObsidianElevated.copy(alpha = 0.85f),
                                    border = BorderStroke(1.dp, ObsidianBorder),
                                    onClick = {
                                        copyToClipboard(context, "Invite Code", selectedWorld.inviteCode)
                                    },
                                    modifier = Modifier.testTag("copy_invite_code_chip")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = selectedWorld.inviteCode,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = AmethystPulse
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            Icons.Filled.ContentCopy,
                                            contentDescription = "Copy invite code",
                                            tint = AmethystPulse,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Interrupted upload crash-recovery banner
                    if (pendingTransfer != null) {
                        TelemetryCard(
                            containerColor = AmberContainer,
                            borderColor = AmberCaution.copy(alpha = 0.6f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.WarningAmber,
                                    contentDescription = null,
                                    tint = AmberCaution,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Interrupted Upload Detected (v${pendingTransfer.versionNumber})",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = AmberCaution
                                    )
                                    Text(
                                        text = "${pendingTransfer.completedChunkSet().size}/${pendingTransfer.totalChunks} chunks saved locally — resume skips verified slices.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CrispIce.copy(alpha = 0.9f)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = onResumeUpload,
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AmberCaution,
                                    contentColor = AbyssalSlate
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("resume_upload_button")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.action_resume_upload))
                            }
                        }
                    }

                    // 2 & 3. PRIMARY ACTIONS: START HOSTING + JOIN FRIEND
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                if (amIHost) onOpenShutdownGate() else onStartHosting()
                            },
                            enabled = !isBusy && !isPartnerHosting,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (amIHost) CoralAlert else ArcaneAzure,
                                contentColor = AbyssalSlate
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .testTag("start_hosting_button")
                        ) {
                            if (isBusy && !progress.active) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = AbyssalSlate,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    if (amIHost) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (amIHost) stringResource(R.string.action_stop_and_save)
                                    else stringResource(R.string.action_start_hosting),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (isPartnerHosting && hostLock != null) {
                                    if (hostLock.endpointHost.isNotBlank()) {
                                        copyToClipboard(
                                            context,
                                            "Terraria Host",
                                            "${hostLock.endpointHost}:${hostLock.endpointPort}"
                                        )
                                        onJoinFriendProbe(hostLock.endpointHost, hostLock.endpointPort.toInt())
                                    } else {
                                        onOpenNetworkTab()
                                    }
                                } else {
                                    onOpenNetworkTab()
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isPartnerHosting) EmeraldVerified else ObsidianBorder
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .testTag("join_friend_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                tint = if (isPartnerHosting) EmeraldVerified else CrispIce,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_join_friend),
                                color = if (isPartnerHosting) EmeraldVerified else CrispIce,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }

                    // Active transfer progress bar
                    AnimatedVisibility(visible = progress.active) {
                        TelemetryCard(borderColor = ArcaneAzure.copy(alpha = 0.5f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = progress.phaseLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ArcaneAzure
                                )
                                Text(
                                    text = "${progress.completedChunks}/${progress.totalChunks}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CrispIce
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { progress.fraction },
                                color = ArcaneAzure,
                                trackColor = ObsidianElevated,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "${WorldChunkEngine.formatBytes(progress.bytesProcessed)} / ${WorldChunkEngine.formatBytes(progress.totalBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSteel
                            )
                        }
                    }

                    // 4 & 5. CLOUD SAVE STATUS + LAST SAVED (2-column bento)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val statusColor = when (syncStatus) {
                            CloudSyncStatus.SYNCED -> EmeraldVerified
                            CloudSyncStatus.DOWNLOADING, CloudSyncStatus.UPLOADING, CloudSyncStatus.VERIFYING -> ArcaneAzure
                            CloudSyncStatus.INTERRUPTED -> AmberCaution
                            CloudSyncStatus.ERROR -> CoralAlert
                            CloudSyncStatus.NO_WORLD_FILE -> MutedSteel
                        }
                        TelemetryCard(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "CLOUD SAVE STATUS",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateDim
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    when (syncStatus) {
                                        CloudSyncStatus.SYNCED -> Icons.Filled.CloudDone
                                        CloudSyncStatus.UPLOADING -> Icons.Filled.CloudUpload
                                        else -> Icons.Filled.CloudSync
                                    },
                                    contentDescription = null,
                                    tint = statusColor,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = syncStatus.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = statusColor,
                                    maxLines = 2
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "SHA-256: ${WorldChunkEngine.shortHash(selectedWorld.activeRawSha256)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSteel
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            TextButton(
                                onClick = onImportWorld,
                                enabled = !isBusy,
                                modifier = Modifier.testTag("import_world_button")
                            ) {
                                Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.action_import_world))
                            }
                        }

                        TelemetryCard(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "LAST SAVED",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateDim
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Schedule,
                                    contentDescription = null,
                                    tint = AmethystPulse,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = formatRelativeTime(selectedWorld.lastSavedAt?.toDate()?.time),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = CrispIce
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Raw: ${WorldChunkEngine.formatBytes(selectedWorld.activeRawSizeBytes ?: 0L)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSteel
                            )
                            Text(
                                text = "Gzip: ${WorldChunkEngine.formatBytes(selectedWorld.activeCompressedSizeBytes ?: 0L)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSteel
                            )
                            Text(
                                text = selectedWorld.lastSavedByDevice ?: "No saves yet",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (cachedWorld != null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Local cache: v${cachedWorld.versionNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldVerified
                                )
                            }
                        }
                    }

                    // 6. CURRENT HOST CARD
                    TelemetryCard(
                        borderColor = when {
                            amIHost -> ArcaneAzure.copy(alpha = 0.6f)
                            isPartnerHosting -> EmeraldVerified.copy(alpha = 0.6f)
                            isStaleForeignLock -> AmberCaution.copy(alpha = 0.6f)
                            else -> ObsidianBorder
                        }
                    ) {
                        val leaseLeftSec = hostLock?.expiresAt?.toDate()?.time
                            ?.let { ((it - nowTickMs) / 1000L).coerceAtLeast(0L) } ?: 0L
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "CURRENT HOST",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateDim
                            )
                            StatusPill(
                                text = when {
                                    amIHost -> "YOU HOLD LOCK"
                                    isPartnerHosting -> "PARTNER HOSTING"
                                    isStaleForeignLock -> "LEASE EXPIRED"
                                    else -> "UNLOCKED"
                                },
                                color = when {
                                    amIHost -> ArcaneAzure
                                    isPartnerHosting -> EmeraldVerified
                                    isStaleForeignLock -> AmberCaution
                                    else -> MutedSteel
                                },
                                icon = if (hostLock?.locked == true) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                pulsing = amIHost || isPartnerHosting
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        if (hostLock != null && hostLock.locked) {
                            Text(
                                text = hostLock.hostName.ifBlank { "Active Host" },
                                style = MaterialTheme.typography.titleLarge,
                                color = CrispIce
                            )
                            Text(
                                text = "${hostLock.hostDevice}  •  Token #${hostLock.fencingToken}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSteel
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = if (hostLock.endpointHost.isNotBlank()) {
                                        "${hostLock.endpointHost}:${hostLock.endpointPort} (${hostLock.transportType})"
                                    } else {
                                        "Endpoint not selected — configure in Network"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ArcaneAzure,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!lockExpired) {
                                    Text(
                                        text = "TTL ${leaseLeftSec}s",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldVerified
                                    )
                                }
                            }
                            if (idleCountdownSec != null && amIHost) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Idle auto-save gate in ${idleCountdownSec}s (no partner connected)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AmberCaution
                                )
                            }
                            if (isStaleForeignLock) {
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = { showForceReleaseConfirm = true },
                                    border = BorderStroke(1.dp, AmberCaution),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("release_expired_lock_button")
                                ) {
                                    Text("Release Expired Lease", color = AmberCaution)
                                }
                            }
                        } else {
                            Text(
                                text = "No Active Host",
                                style = MaterialTheme.typography.titleLarge,
                                color = CrispIce
                            )
                            Text(
                                text = "Any Android phone can tap Start Hosting to acquire the atomic lock.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSteel
                            )
                        }
                    }

                    // Honest ARM64 Reality Notice Chip
                    Surface(
                        onClick = onOpenArm64Lab,
                        shape = RoundedCornerShape(16.dp),
                        color = ObsidianElevated,
                        border = BorderStroke(1.dp, AmethystPulse.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("open_arm64_notice_card")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Memory,
                                contentDescription = null,
                                tint = AmethystPulse,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "ARM64 Feasibility Lab — Live Telemetry Active",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = CrispIce
                                )
                                Text(
                                    text = "No fake server simulation. Tap to inspect ABI, RAM, Termux/Box64 status & 1.4.6 checklist.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedSteel
                                )
                            }
                        }
                    }

                    // 7. CONNECTED PLAYERS CARD
                    TelemetryCard {
                        SectionHeader(
                            title = "Connected Players",
                            subtitle = "${members.size} member(s) synced in this room",
                            trailing = {
                                Icon(
                                    Icons.Filled.Group,
                                    contentDescription = null,
                                    tint = ArcaneAzure,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        if (members.isEmpty()) {
                            Text(
                                text = "Share invite code ${selectedWorld.inviteCode} so your friend can join.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSteel
                            )
                        } else {
                            members.forEachIndexed { idx, member ->
                                if (idx > 0) Spacer(modifier = Modifier.height(8.dp))
                                MemberRow(
                                    member = member,
                                    isMe = member.uid == currentUid,
                                    lastSeenLabel = formatRelativeTime(member.lastSeenAt?.toDate()?.time)
                                )
                            }
                        }
                    }

                    // Quick Launch Terraria helper
                    OutlinedButton(
                        onClick = { launchTerraria(context) },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("launch_terraria_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_launch_terraria))
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateWorldDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, size, version ->
                onCreateWorld(name, size, version)
                showCreateDialog = false
            }
        )
    }

    if (showJoinDialog) {
        JoinWorldDialog(
            onDismiss = { showJoinDialog = false },
            onJoin = { code ->
                onJoinWorld(code)
                showJoinDialog = false
            }
        )
    }

    if (showShutdownGate) {
        AlertDialog(
            onDismissRequest = onDismissShutdownGate,
            title = { Text("Safe Shutdown Save Gate") },
            text = {
                Text(
                    "Before releasing the host lock, select your latest saved Terraria .wld file via the Android picker to verify SHA-256 and commit a new cloud backup. " +
                        "Never upload an unsaved world while a server is running."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDismissShutdownGate()
                        onImportAfterShutdown()
                    },
                    modifier = Modifier.testTag("shutdown_upload_button")
                ) {
                    Text("Pick .wld, Upload & Release")
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = onReleaseWithoutUpload,
                        modifier = Modifier.testTag("shutdown_release_only_button")
                    ) {
                        Text("Release Only", color = AmberCaution)
                    }
                    TextButton(onClick = onDismissShutdownGate) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    if (showForceReleaseConfirm) {
        AlertDialog(
            onDismissRequest = { showForceReleaseConfirm = false },
            title = { Text("Release Expired Host Lock?") },
            text = {
                Text(
                    "The previous host heartbeat has expired. Releasing allows any player's phone to acquire a new lease with an incremented fencing token."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showForceReleaseConfirm = false
                        onForceReleaseExpiredLock()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AmberCaution, contentColor = AbyssalSlate)
                ) {
                    Text("Release Lock")
                }
            },
            dismissButton = {
                TextButton(onClick = { showForceReleaseConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun EmptyWorldCard(
    onCreateClick: () -> Unit,
    onJoinClick: () -> Unit
) {
    TelemetryCard(borderColor = ArcaneAzure.copy(alpha = 0.35f)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(ArcaneAzure.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Dns,
                    contentDescription = null,
                    tint = ArcaneAzure,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.empty_worlds_title),
                style = MaterialTheme.typography.headlineSmall,
                color = CrispIce
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.empty_worlds_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSteel
            )
            Spacer(modifier = Modifier.height(18.dp))
            Button(
                onClick = onCreateClick,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("empty_create_world_button")
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create Shared World")
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onJoinClick,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("empty_join_world_button")
            ) {
                Text("Join with Invite Code")
            }
        }
    }
}

@Composable
private fun MemberRow(
    member: WorldMember,
    isMe: Boolean,
    lastSeenLabel: String
) {
    val stateColor = when (member.parsedState) {
        ConnectionState.HOSTING -> ArcaneAzure
        ConnectionState.JOINED -> EmeraldVerified
        ConnectionState.ONLINE -> EmeraldVerified.copy(alpha = 0.8f)
        ConnectionState.DISCONNECTED -> AmberCaution
        ConnectionState.OFFLINE -> SlateDim
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ObsidianElevated,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(stateColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = member.displayName.take(1).uppercase().ifBlank { "P" },
                    style = MaterialTheme.typography.titleMedium,
                    color = stateColor
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isMe) "${member.displayName} (You)" else member.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = CrispIce,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${member.deviceModel} • ${member.ramAvailableMb}/${member.ramTotalMb} MB • ${member.abi}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSteel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Seen $lastSeenLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateDim
                )
            }
            StatusPill(
                text = member.parsedState.label,
                color = stateColor,
                pulsing = member.parsedState == ConnectionState.HOSTING || member.parsedState == ConnectionState.JOINED
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateWorldDialog(
    onDismiss: () -> Unit,
    onCreate: (String, WorldSize, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var version by remember { mutableStateOf("1.4.6") }
    var size by remember { mutableStateOf(WorldSize.SMALL) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Shared World") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text("World name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_name_input")
                )
                OutlinedTextField(
                    value = version,
                    onValueChange = { version = it.take(16) },
                    label = { Text("Terraria version") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("World size (any phone can host):", style = MaterialTheme.typography.bodySmall, color = MutedSteel)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorldSize.entries.forEach { ws ->
                        FilterChip(
                            selected = size == ws,
                            onClick = { size = ws },
                            label = { Text(ws.label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name, size, version) },
                enabled = name.trim().length >= 2,
                modifier = Modifier.testTag("confirm_create_world_button")
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun JoinWorldDialog(
    onDismiss: () -> Unit,
    onJoin: (String) -> Unit
) {
    var code by remember { mutableStateOf("") }
    val valid = code.trim().uppercase().matches(Regex("^[A-Z0-9]{6,12}$"))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join Shared World") },
        text = {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().take(12) },
                label = { Text("8-character invite code") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("invite_code_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onJoin(code) },
                enabled = valid,
                modifier = Modifier.testTag("confirm_join_world_button")
            ) {
                Text("Join")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}

fun launchAppPackage(context: Context, pkg: String) {
    val launch = context.packageManager.getLaunchIntentForPackage(pkg)
    if (launch == null) {
        Toast.makeText(context, "App is not installed on this device.", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
    } catch (_: Exception) {
        Toast.makeText(context, "Unable to launch app on this device.", Toast.LENGTH_SHORT).show()
    }
}

fun launchTerraria(context: Context) {
    launchAppPackage(context, DeviceTelemetryCollector.PKG_TERRARIA)
}

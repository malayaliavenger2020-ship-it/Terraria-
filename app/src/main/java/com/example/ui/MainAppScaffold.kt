package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.firestore.WorldRepository
import com.example.data.model.UiState
import com.example.data.model.WorldVersion
import com.example.ui.auth.signOut
import com.example.ui.screens.Arm64LabScreen
import com.example.ui.screens.MainDashboardScreen
import com.example.ui.screens.NetworkSettingsScreen
import com.example.ui.screens.VersionsVaultScreen
import com.example.ui.theme.AbyssalSlate
import com.example.ui.theme.ArcaneAzure
import com.example.ui.theme.ArcaneAzureContainer
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.ObsidianSurface
import com.example.ui.viewmodel.WorldDashboardViewModel

enum class AppTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    DASHBOARD(R.string.nav_dashboard, Icons.Filled.Dashboard, Icons.Outlined.Dashboard, "tab_dashboard"),
    VERSIONS(R.string.nav_versions, Icons.Filled.History, Icons.Outlined.History, "tab_versions"),
    ARM64(R.string.nav_arm64, Icons.Filled.Memory, Icons.Outlined.Memory, "tab_arm64"),
    NETWORK(R.string.nav_network, Icons.Filled.Wifi, Icons.Outlined.Wifi, "tab_network")
}

@Composable
fun MainAppScaffold(currentUserId: String) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: WorldDashboardViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                WorldDashboardViewModel(
                    appContext = appContext,
                    repository = WorldRepository(appContext)
                )
            }
        }
    )

    var selectedTab by remember { mutableStateOf(AppTab.DASHBOARD) }
    var releaseAfterImport by remember { mutableStateOf(false) }
    var pendingExportVersion by remember { mutableStateOf<WorldVersion?>(null) }

    // Android 13+ notification permission flow for foreground service heartbeat
    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Gracefully continue; FGS works even if user declines */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Zero-permission SAF .wld file pickers (Play Policy compliant)
    val importWorldLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val release = releaseAfterImport
            releaseAfterImport = false
            viewModel.importWorldFile(
                uri = uri,
                notes = if (release) "Shutdown save gate upload" else "Manual .wld import",
                releaseLockAfter = release
            )
        } else {
            releaseAfterImport = false
        }
    }

    val exportWorldLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val ver = pendingExportVersion
        pendingExportVersion = null
        if (uri != null && ver != null) {
            viewModel.exportVersionToUri(ver, uri)
        }
    }

    val worldsState by viewModel.worldsState.collectAsStateWithLifecycle()
    val selectedWorldId by viewModel.selectedWorldId.collectAsStateWithLifecycle()
    val members by viewModel.membersState.collectAsStateWithLifecycle()
    val hostLock by viewModel.hostLockState.collectAsStateWithLifecycle()
    val versions by viewModel.versionsState.collectAsStateWithLifecycle()
    val hasMoreVersions by viewModel.hasMoreVersions.collectAsStateWithLifecycle()
    val pendingTransfer by viewModel.pendingTransferState.collectAsStateWithLifecycle()
    val cachedWorld by viewModel.cachedWorldState.collectAsStateWithLifecycle()
    val transferProgress by viewModel.transferProgress.collectAsStateWithLifecycle()
    val cloudSyncStatus by viewModel.cloudSyncStatus.collectAsStateWithLifecycle()
    val arm64Report by viewModel.arm64Report.collectAsStateWithLifecycle()
    val localEndpoints by viewModel.localEndpoints.collectAsStateWithLifecycle()
    val selectedEndpointId by viewModel.selectedEndpointId.collectAsStateWithLifecycle()
    val manualHost by viewModel.manualEndpointHost.collectAsStateWithLifecycle()
    val manualPort by viewModel.manualEndpointPort.collectAsStateWithLifecycle()
    val probeResult by viewModel.probeResult.collectAsStateWithLifecycle()
    val isProbing by viewModel.isProbing.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val nowTickMs by viewModel.nowTickMs.collectAsStateWithLifecycle()
    val idleCountdownSec by viewModel.idleCountdownSec.collectAsStateWithLifecycle()
    val showShutdownGate by viewModel.showShutdownGate.collectAsStateWithLifecycle()

    val selectedWorld = remember(worldsState, selectedWorldId) {
        (worldsState as? UiState.Success)?.data?.firstOrNull { it.id == selectedWorldId }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(AbyssalSlate)
    ) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = AbyssalSlate,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = ObsidianSurface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = selectedTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ArcaneAzure,
                                    selectedTextColor = ArcaneAzure,
                                    indicatorColor = ArcaneAzureContainer,
                                    unselectedIconColor = MutedSteel,
                                    unselectedTextColor = MutedSteel
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = ObsidianSurface) {
                        AppTab.entries.forEach { tab ->
                            val selected = selectedTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (selectedTab) {
                        AppTab.DASHBOARD -> MainDashboardScreen(
                            currentUid = currentUserId,
                            worldsState = worldsState,
                            selectedWorld = selectedWorld,
                            hostLock = hostLock,
                            members = members,
                            pendingTransfer = pendingTransfer,
                            cachedWorld = cachedWorld,
                            syncStatus = cloudSyncStatus,
                            progress = transferProgress,
                            nowTickMs = nowTickMs,
                            idleCountdownSec = idleCountdownSec,
                            isBusy = isBusy,
                            showShutdownGate = showShutdownGate,
                            bannerMessage = bannerMessage,
                            formatRelativeTime = viewModel::formatRelativeTime,
                            onDismissBanner = viewModel::clearBanner,
                            onSelectWorld = viewModel::selectWorld,
                            onCreateWorld = viewModel::createWorld,
                            onJoinWorld = viewModel::joinWorld,
                            onImportWorld = {
                                releaseAfterImport = false
                                importWorldLauncher.launch(arrayOf("*/*"))
                            },
                            onImportAfterShutdown = {
                                releaseAfterImport = true
                                importWorldLauncher.launch(arrayOf("*/*"))
                            },
                            onResumeUpload = viewModel::resumePendingUpload,
                            onStartHosting = viewModel::startHosting,
                            onOpenShutdownGate = viewModel::openShutdownGate,
                            onDismissShutdownGate = viewModel::dismissShutdownGate,
                            onReleaseWithoutUpload = viewModel::releaseHostWithoutUpload,
                            onForceReleaseExpiredLock = viewModel::forceReleaseExpiredLock,
                            onJoinFriendProbe = { host, port ->
                                viewModel.probeHostEndpoint(host, port)
                            },
                            onOpenArm64Lab = { selectedTab = AppTab.ARM64 },
                            onOpenNetworkTab = { selectedTab = AppTab.NETWORK }
                        )
                        AppTab.VERSIONS -> VersionsVaultScreen(
                            currentUid = currentUserId,
                            selectedWorld = selectedWorld,
                            versions = versions,
                            hostLock = hostLock,
                            nowTickMs = nowTickMs,
                            isBusy = isBusy,
                            hasMoreVersions = hasMoreVersions,
                            formatRelativeTime = viewModel::formatRelativeTime,
                            onImportNewVersion = {
                                releaseAfterImport = false
                                importWorldLauncher.launch(arrayOf("*/*"))
                            },
                            onExportVersion = { ver ->
                                pendingExportVersion = ver
                                val baseName = (selectedWorld?.name ?: "world").replace(Regex("[^a-zA-Z0-9_-]"), "_")
                                exportWorldLauncher.launch("${baseName}_v${ver.versionNumber}.wld")
                            },
                            onRestoreVersion = viewModel::restoreVersion,
                            onPruneBackups = viewModel::pruneOldBackups,
                            onLoadMoreVersions = viewModel::loadMoreVersions
                        )
                        AppTab.ARM64 -> Arm64LabScreen(
                            report = arm64Report,
                            onRunDiagnostics = viewModel::refreshDiagnostics
                        )
                        AppTab.NETWORK -> NetworkSettingsScreen(
                            currentUid = currentUserId,
                            selectedWorld = selectedWorld,
                            endpoints = localEndpoints,
                            selectedEndpointId = selectedEndpointId,
                            manualHost = manualHost,
                            manualPort = manualPort,
                            probeResult = probeResult,
                            isProbing = isProbing,
                            onRefreshEndpoints = viewModel::refreshDiagnostics,
                            onSelectEndpoint = viewModel::selectLocalEndpoint,
                            onManualEndpointChange = viewModel::updateManualEndpoint,
                            onProbeEndpoint = viewModel::probeHostEndpoint,
                            onSaveWorldSettings = viewModel::updateWorldSettings,
                            onSignOut = {
                                signOut(
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    beforeSignOut = { viewModel.prepareSignOutCleanup() }
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

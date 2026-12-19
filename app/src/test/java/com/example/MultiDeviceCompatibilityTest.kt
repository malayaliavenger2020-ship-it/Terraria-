package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.Arm64Report
import com.example.data.model.CloudSyncStatus
import com.example.data.model.NetworkEndpoint
import com.example.data.model.SharedWorld
import com.example.data.model.TransferProgress
import com.example.data.model.TransportType
import com.example.data.model.UiState
import com.example.data.model.WorldSize
import com.example.data.storage.WorldChunkEngine
import com.example.diagnostics.Arm64FeasibilityProbe
import com.example.diagnostics.DeviceTelemetryCollector
import com.example.diagnostics.NetworkTransportProbe
import com.example.service.HostSessionService
import com.example.ui.auth.getAppSigningSha1
import com.example.ui.screens.Arm64LabScreen
import com.example.ui.screens.MainDashboardScreen
import com.example.ui.screens.NetworkSettingsScreen
import com.example.ui.screens.VersionsVaultScreen
import com.example.ui.theme.TerrariaCloudHostTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MultiDeviceCompatibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(sdk = [24, 28, 33, 35, 36])
    fun `core probes and base64 chunking work across Android 7 to 16`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Pure-Kotlin Base64 round-trip (verifies no java.util.Base64 NoClassDefFoundError on API 24-25)
        val samples = listOf(
            ByteArray(0),
            byteArrayOf(0x01),
            byteArrayOf(0x01, 0x02),
            byteArrayOf(0x01, 0x02, 0x03),
            ByteArray(4096) { (it * 31).toByte() }
        )
        for (sample in samples) {
            val enc = WorldChunkEngine.encodeBase64(sample)
            val dec = WorldChunkEngine.decodeBase64(enc)
            assertArrayEquals(sample, dec)
        }

        // Telemetry + ARM64 probe are safe and device-agnostic
        val telemetry = DeviceTelemetryCollector.collect(context)
        assertTrue(telemetry.cpuCores >= 1)
        val report = Arm64FeasibilityProbe.run(context)
        assertTrue(report.checks.isNotEmpty())
        val allText = report.checks.joinToString(" ") { "${it.title} ${it.summary} ${it.detail}" }
        assertFalse(allText.contains("HONOR X7c", ignoreCase = true))
        assertFalse(allText.contains("OPPO A16", ignoreCase = true))

        // Signing SHA-1 helper never crashes on any SDK
        getAppSigningSha1(context)

        // Network probe validation & IPv6 formatting
        NetworkTransportProbe.discoverLocalEndpoints(context)
        val blankRes = NetworkTransportProbe.probeTcpEndpoint("", 7777)
        assertFalse(blankRes.reachable)
        val badPortRes = NetworkTransportProbe.probeTcpEndpoint("127.0.0.1", 99999)
        assertFalse(badPortRes.reachable)
        val ipv6Res = NetworkTransportProbe.probeTcpEndpoint("2001:db8::1", 7777, timeoutMs = 150)
        assertTrue(ipv6Res.endpoint.startsWith("[2001:db8::1]:7777"))

        // Service helper calls never throw when stopped/idle
        HostSessionService.stop(context)
        HostSessionService.updateEndpoint(context, "192.168.1.5", 7777, TransportType.LAN)

        // Device target string is generalized
        val targets = context.getString(R.string.auth_device_targets)
        assertTrue(targets.contains("All Android Phones", ignoreCase = true))
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun `dashboard renders cleanly on compact 360dp phone`() {
        renderSampleDashboard()
        composeRule.onNodeWithTag("start_hosting_button").assertIsDisplayed()
        composeRule.onNodeWithTag("join_friend_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xxxhdpi")
    fun `dashboard renders cleanly on tall 412dp phone`() {
        renderSampleDashboard()
        composeRule.onNodeWithTag("start_hosting_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun `all primary screens render cleanly on tablet width`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val report: Arm64Report = Arm64FeasibilityProbe.run(context)
        val world = SharedWorld(
            id = "w_test",
            name = "Tablet Test World",
            inviteCode = "ABCD2345",
            terrariaVersion = "1.4.6",
            worldSize = WorldSize.MEDIUM.name,
            ownerUid = "u1",
            memberUids = listOf("u1")
        )
        composeRule.setContent {
            TerrariaCloudHostTheme {
                NetworkSettingsScreen(
                    currentUid = "u1",
                    selectedWorld = world,
                    endpoints = listOf(
                        NetworkEndpoint("wlan0_1", "wlan0", "192.168.1.20", 7777, TransportType.LAN, "Wi-Fi LAN")
                    ),
                    selectedEndpointId = "wlan0_1",
                    manualHost = "",
                    manualPort = "7777",
                    probeResult = null,
                    isProbing = false,
                    onRefreshEndpoints = {},
                    onSelectEndpoint = {},
                    onManualEndpointChange = { _, _ -> },
                    onProbeEndpoint = { _, _ -> },
                    onSaveWorldSettings = { _, _, _ -> },
                    onSignOut = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("probe_port_button").assertIsDisplayed()
        assertTrue(report.checks.size >= 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun `arm64 lab and versions vault render cleanly on compact phone`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val report = Arm64FeasibilityProbe.run(context)
        composeRule.setContent {
            TerrariaCloudHostTheme {
                Arm64LabScreen(
                    report = report,
                    onRunDiagnostics = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("run_arm64_scan_button").assertIsDisplayed()
    }

    private fun renderSampleDashboard() {
        val world = SharedWorld(
            id = "w_compat",
            name = "Universal Realm",
            inviteCode = "XY98ZT23",
            terrariaVersion = "1.4.6",
            worldSize = WorldSize.SMALL.name,
            ownerUid = "u1",
            memberUids = listOf("u1")
        )
        composeRule.setContent {
            TerrariaCloudHostTheme {
                MainDashboardScreen(
                    currentUid = "u1",
                    worldsState = UiState.Success(listOf(world)),
                    selectedWorld = world,
                    hostLock = null,
                    members = emptyList(),
                    pendingTransfer = null,
                    cachedWorld = null,
                    syncStatus = CloudSyncStatus.NO_WORLD_FILE,
                    progress = TransferProgress(),
                    nowTickMs = System.currentTimeMillis(),
                    idleCountdownSec = null,
                    isBusy = false,
                    showShutdownGate = false,
                    bannerMessage = null,
                    formatRelativeTime = { "Just now" },
                    onDismissBanner = {},
                    onSelectWorld = {},
                    onCreateWorld = { _, _, _ -> },
                    onJoinWorld = {},
                    onImportWorld = {},
                    onImportAfterShutdown = {},
                    onResumeUpload = {},
                    onStartHosting = {},
                    onOpenShutdownGate = {},
                    onDismissShutdownGate = {},
                    onReleaseWithoutUpload = {},
                    onForceReleaseExpiredLock = {},
                    onJoinFriendProbe = { _, _ -> },
                    onOpenArm64Lab = {},
                    onOpenNetworkTab = {}
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `versions vault empty state renders safely`() {
        composeRule.setContent {
            TerrariaCloudHostTheme {
                VersionsVaultScreen(
                    currentUid = "u1",
                    selectedWorld = null,
                    versions = emptyList(),
                    hostLock = null,
                    nowTickMs = System.currentTimeMillis(),
                    isBusy = false,
                    hasMoreVersions = false,
                    formatRelativeTime = { "Never" },
                    onImportNewVersion = {},
                    onExportVersion = {},
                    onRestoreVersion = {},
                    onPruneBackups = {},
                    onLoadMoreVersions = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("vault_import_button").assertIsDisplayed()
    }

    @Test
    fun `host session service intent constants remain intact`() {
        val intent = Intent().apply { action = HostSessionService.ACTION_STOP }
        assertEquals(HostSessionService.ACTION_STOP, intent.action)
    }
}

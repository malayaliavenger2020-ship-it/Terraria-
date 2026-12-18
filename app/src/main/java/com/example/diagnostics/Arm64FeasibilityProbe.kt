package com.example.diagnostics

import android.content.Context
import com.example.data.model.Arm64CheckItem
import com.example.data.model.Arm64Report
import com.example.data.model.CheckStatus

object Arm64FeasibilityProbe {

    fun run(context: Context): Arm64Report {
        val t = DeviceTelemetryCollector.collect(context)
        val hasArm64 = t.supportedAbis.any { it.equals("arm64-v8a", ignoreCase = true) }
        val hasX86_64 = t.supportedAbis.any { it.equals("x86_64", ignoreCase = true) }

        val checks = listOf(
            Arm64CheckItem(
                id = "cpu_abi",
                title = "CPU Architecture (ABI)",
                status = if (hasArm64 || hasX86_64) CheckStatus.VERIFIED else CheckStatus.INFO,
                summary = "Primary: ${t.primaryAbi.ifBlank { "unknown" }} (${t.cpuCores} cores)",
                detail = buildString {
                    append("Supported ABIs: ${t.supportedAbis.joinToString(", ")}. ")
                    if (hasArm64 && !hasX86_64) {
                        append("Re-Logic's official Linux dedicated server is compiled for x86_64 and cannot execute directly on ARM64 without an x86_64 translation layer such as Box64/FEX inside PRoot.")
                    } else if (hasX86_64) {
                        append("x86_64 ABI detected (typical of emulators). Re-verify ARM64 behavior on HONOR X7c 5G and OPPO A16 hardware.")
                    }
                }
            ),
            Arm64CheckItem(
                id = "memory_headroom",
                title = "Memory & Storage Headroom",
                status = CheckStatus.INFO,
                summary = "${t.ramAvailableMb} MB free / ${t.ramTotalMb} MB RAM  •  ${t.storageFreeMb} MB storage",
                detail = "Both HONOR X7c 5G (8 GB RAM) and OPPO A16 (3–4 GB RAM) are permitted to host without restriction. Small worlds require less memory; playing Terraria Mobile while hosting simultaneously needs careful real-device profiling."
            ),
            Arm64CheckItem(
                id = "apk_dcl_policy",
                title = "In-APK Server Binary Execution",
                status = CheckStatus.OS_RESTRICTED,
                summary = "Blocked by Android W^X & Play DCL policy",
                detail = "Android 10+ enforces W^X preventing downloaded binaries in app data from executing directly, and Google Play forbids Dynamic Code Loading. This app intentionally does NOT fake an embedded dedicated server."
            ),
            Arm64CheckItem(
                id = "terraria_client",
                title = "Terraria Mobile 1.4.6 Client",
                status = if (t.terrariaInstalled) CheckStatus.VERIFIED else CheckStatus.MISSING,
                summary = if (t.terrariaInstalled) "Installed on this device" else "Package not detected",
                detail = "Terraria 1.4.6 introduced Crossplay Phase One. Clients join local sessions on the 'Local' tab or dedicated servers via IP:Port (default 7777). World file version must match 1.4.6.x.",
                actionPackage = DeviceTelemetryCollector.PKG_TERRARIA
            ),
            Arm64CheckItem(
                id = "termux_env",
                title = "Termux Userland (Optional Probe)",
                status = if (t.termuxInstalled) CheckStatus.HARDWARE_TEST_REQUIRED else CheckStatus.MISSING,
                summary = if (t.termuxInstalled) "Termux installed — manual Box64/PRoot check needed" else "Not installed",
                detail = "If experimenting with on-device x86_64 translation, Termux + proot-distro (Debian) + Box64 + official Terraria 1.4.6 server can be benchmarked independently. Verify GameNetworkingSockets crossplay libs on device.",
                actionPackage = DeviceTelemetryCollector.PKG_TERRARIA.takeIf { false } ?: DeviceTelemetryCollector.PKG_TERMUX
            ),
            Arm64CheckItem(
                id = "battery_survival",
                title = "OEM Background Survival",
                status = if (t.batteryOptimizationIgnored) CheckStatus.VERIFIED else CheckStatus.HARDWARE_TEST_REQUIRED,
                summary = if (t.batteryOptimizationIgnored) "Unrestricted battery enabled" else "Battery optimization active",
                detail = "MagicOS 8.0 (HONOR X7c 5G) and ColorOS 11/12 (OPPO A16) aggressively kill background services. Disabling optimization keeps the distributed host lock heartbeat alive while playing Terraria."
            ),
            Arm64CheckItem(
                id = "mesh_vpn",
                title = "Optional Mesh VPN Clients",
                status = if (t.tailscaleInstalled || t.zeroTierInstalled) CheckStatus.VERIFIED else CheckStatus.INFO,
                summary = when {
                    t.tailscaleInstalled && t.zeroTierInstalled -> "Tailscale & ZeroTier installed"
                    t.tailscaleInstalled -> "Tailscale installed (optional)"
                    t.zeroTierInstalled -> "ZeroTier installed (optional)"
                    else -> "None installed (LAN / Hotspot ready)"
                },
                detail = "Tailscale is optional. Play on the same Wi-Fi/Hotspot directly with zero VPN, or install Tailscale/ZeroTier for private remote multiplayer across carrier-grade NAT."
            ),
            Arm64CheckItem(
                id = "hw_verification",
                title = "Terraria 1.4.6 Hardware Validation",
                status = CheckStatus.HARDWARE_TEST_REQUIRED,
                summary = "Pending physical HONOR X7c 5G + OPPO A16 test",
                detail = "Required before claiming live game-server hosting: (1) lock race under dual taps, (2) .wld SAF round-trip inside Terraria Mobile 1.4.6, (3) TCP 7777 reachability, (4) Box64 tick rate & safe save shutdown."
            )
        )

        return Arm64Report(
            telemetry = t,
            checks = checks,
            scannedAtMs = System.currentTimeMillis()
        )
    }
}

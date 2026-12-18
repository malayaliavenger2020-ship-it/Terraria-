package com.example.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import com.example.data.model.DeviceTelemetry

object DeviceTelemetryCollector {
    const val PKG_TERRARIA = "com.and.games505.TerrariaPaid"
    const val PKG_TERMUX = "com.termux"
    const val PKG_TAILSCALE = "com.tailscale.ipn"
    const val PKG_ZEROTIER = "com.zerotier.one"

    fun collect(context: Context): DeviceTelemetry {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val freeStorageMb = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            (stat.availableBlocksLong * stat.blockSizeLong) / (1024L * 1024L)
        } catch (_: Exception) {
            0L
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBattery = try {
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        } catch (_: Exception) {
            false
        }

        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        return DeviceTelemetry(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            androidVersion = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            primaryAbi = abis.firstOrNull().orEmpty(),
            supportedAbis = abis,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            ramTotalMb = memInfo.totalMem / (1024L * 1024L),
            ramAvailableMb = memInfo.availMem / (1024L * 1024L),
            storageFreeMb = freeStorageMb,
            batteryOptimizationIgnored = ignoringBattery,
            termuxInstalled = isPackageInstalled(context, PKG_TERMUX),
            terrariaInstalled = isPackageInstalled(context, PKG_TERRARIA),
            tailscaleInstalled = isPackageInstalled(context, PKG_TAILSCALE),
            zeroTierInstalled = isPackageInstalled(context, PKG_ZEROTIER)
        )
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}

package com.example.data.model

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class CloudSyncStatus(val label: String) {
    NO_WORLD_FILE("No World Uploaded"),
    SYNCED("Synced & Verified"),
    DOWNLOADING("Downloading…"),
    UPLOADING("Uploading…"),
    VERIFYING("Verifying SHA-256…"),
    INTERRUPTED("Interrupted — Resume Ready"),
    ERROR("Sync Error")
}

data class TransferProgress(
    val active: Boolean = false,
    val phaseLabel: String = "",
    val completedChunks: Int = 0,
    val totalChunks: Int = 0,
    val bytesProcessed: Long = 0L,
    val totalBytes: Long = 0L
) {
    val fraction: Float
        get() = if (totalChunks <= 0) 0f else (completedChunks.toFloat() / totalChunks).coerceIn(0f, 1f)
}

enum class CheckStatus(val label: String) {
    VERIFIED("Verified"),
    INFO("Info"),
    HARDWARE_TEST_REQUIRED("Needs Device Test"),
    MISSING("Not Installed"),
    OS_RESTRICTED("OS Restricted")
}

data class Arm64CheckItem(
    val id: String,
    val title: String,
    val status: CheckStatus,
    val summary: String,
    val detail: String,
    val actionPackage: String? = null
)

data class DeviceTelemetry(
    val manufacturer: String = "",
    val model: String = "",
    val androidVersion: String = "",
    val sdkInt: Int = 0,
    val primaryAbi: String = "",
    val supportedAbis: List<String> = emptyList(),
    val cpuCores: Int = 0,
    val ramTotalMb: Long = 0L,
    val ramAvailableMb: Long = 0L,
    val storageFreeMb: Long = 0L,
    val batteryOptimizationIgnored: Boolean = false,
    val termuxInstalled: Boolean = false,
    val terrariaInstalled: Boolean = false,
    val tailscaleInstalled: Boolean = false,
    val zeroTierInstalled: Boolean = false
) {
    val displayDeviceName: String
        get() {
            val cleanModel = model.trim()
            val cleanMfg = manufacturer.trim()
            return when {
                cleanModel.isBlank() -> "Android Device"
                cleanModel.startsWith(cleanMfg, ignoreCase = true) -> cleanModel
                else -> "$cleanMfg $cleanModel"
            }.take(80)
        }
}

data class Arm64Report(
    val telemetry: DeviceTelemetry = DeviceTelemetry(),
    val checks: List<Arm64CheckItem> = emptyList(),
    val scannedAtMs: Long = 0L
)

data class NetworkEndpoint(
    val id: String,
    val interfaceName: String,
    val address: String,
    val port: Int = 7777,
    val transportType: TransportType,
    val detail: String
)

data class ProbeResult(
    val endpoint: String,
    val reachable: Boolean,
    val latencyMs: Long? = null,
    val message: String,
    val checkedAtMs: Long = 0L
)

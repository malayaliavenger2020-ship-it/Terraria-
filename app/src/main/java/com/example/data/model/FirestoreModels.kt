package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class WorldSize(val label: String, val tileDims: String) {
    SMALL("Small", "4,200 × 1,200"),
    MEDIUM("Medium", "6,400 × 1,800"),
    LARGE("Large", "8,400 × 2,400");

    companion object {
        fun fromRaw(raw: String?): WorldSize =
            entries.firstOrNull { it.name == raw } ?: SMALL
    }
}

enum class ConnectionState(val label: String) {
    ONLINE("Online"),
    HOSTING("Hosting"),
    JOINED("Joined"),
    DISCONNECTED("Disconnected"),
    OFFLINE("Offline");

    companion object {
        fun fromRaw(raw: String?): ConnectionState =
            entries.firstOrNull { it.name == raw } ?: OFFLINE
    }
}

enum class LockStatus {
    UNLOCKED,
    LOCKED;

    companion object {
        fun fromRaw(raw: String?): LockStatus =
            entries.firstOrNull { it.name == raw } ?: UNLOCKED
    }
}

enum class TransportType(val label: String) {
    NONE("None"),
    LAN("LAN / Hotspot"),
    MESH_VPN("Mesh VPN"),
    IPV6("IPv6"),
    MANUAL("Manual IP");

    companion object {
        fun fromRaw(raw: String?): TransportType =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

enum class VersionStatus(val label: String) {
    UPLOADING("Uploading"),
    COMMITTED("Verified"),
    CORRUPTED("Corrupted"),
    ARCHIVED("Archived");

    companion object {
        fun fromRaw(raw: String?): VersionStatus =
            entries.firstOrNull { it.name == raw } ?: UPLOADING
    }
}

@Keep
@IgnoreExtraProperties
data class SharedWorld(
    @DocumentId val id: String = "",
    val name: String = "",
    val inviteCode: String = "",
    val terrariaVersion: String = "1.4.6",
    val worldSize: String = WorldSize.SMALL.name,
    val ownerUid: String = "",
    val memberUids: List<String> = emptyList(),
    val activeVersionId: String? = null,
    val activeVersionNumber: Long = 0L,
    val activeRawSizeBytes: Long? = null,
    val activeCompressedSizeBytes: Long? = null,
    val activeRawSha256: String? = null,
    val retentionLimit: Long = 5L,
    val idleTimeoutSeconds: Long = 180L,
    val lastSavedByDevice: String? = null,
    @ServerTimestamp val lastSavedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedSize: WorldSize get() = WorldSize.fromRaw(worldSize)
}

@Keep
@IgnoreExtraProperties
data class InviteRecord(
    @DocumentId val id: String = "",
    val inviteCode: String = "",
    val worldId: String = "",
    val worldName: String = "",
    val ownerUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class WorldMember(
    @DocumentId val id: String = "",
    val uid: String = "",
    val displayName: String = "",
    val deviceModel: String = "",
    val ramTotalMb: Long = 0L,
    val ramAvailableMb: Long = 0L,
    val abi: String = "",
    val connectionState: String = ConnectionState.OFFLINE.name,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val lastSeenAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedState: ConnectionState get() = ConnectionState.fromRaw(connectionState)
}

@Keep
@IgnoreExtraProperties
data class HostLock(
    @DocumentId val id: String = "",
    val status: String = LockStatus.UNLOCKED.name,
    val hostUid: String = "",
    val hostName: String = "",
    val hostDevice: String = "",
    val leaseId: String = "",
    val fencingToken: Long = 0L,
    val endpointHost: String = "",
    val endpointPort: Long = 7777L,
    val transportType: String = TransportType.NONE.name,
    val connectedPlayerUids: List<String> = emptyList(),
    val memberUids: List<String> = emptyList(),
    val acquiredAt: Timestamp? = null,
    val heartbeatAt: Timestamp? = null,
    val expiresAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedStatus: LockStatus get() = LockStatus.fromRaw(status)
    val parsedTransport: TransportType get() = TransportType.fromRaw(transportType)
    val locked: Boolean get() = parsedStatus == LockStatus.LOCKED
    fun expiredAt(nowMs: Long): Boolean {
        val exp = expiresAt?.toDate()?.time ?: return true
        return nowMs > exp
    }
}

@Keep
@IgnoreExtraProperties
data class WorldVersion(
    @DocumentId val id: String = "",
    val versionNumber: Long = 0L,
    val status: String = VersionStatus.UPLOADING.name,
    val rawSizeBytes: Long = 0L,
    val compressedSizeBytes: Long = 0L,
    val chunkCount: Long = 0L,
    val chunkSizeBytes: Long = 512_000L,
    val rawSha256: String = "",
    val compressedSha256: String = "",
    val uploadedByUid: String = "",
    val uploadedByDevice: String = "",
    val parentVersionId: String = "",
    val fencingToken: Long = 0L,
    val notes: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    val committedAt: Timestamp? = null
) {
    val parsedStatus: VersionStatus get() = VersionStatus.fromRaw(status)
}

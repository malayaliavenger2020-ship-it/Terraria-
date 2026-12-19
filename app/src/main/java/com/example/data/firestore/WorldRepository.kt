package com.example.data.firestore

import android.content.Context
import com.example.R
import com.example.data.model.ConnectionState
import com.example.data.model.DeviceTelemetry
import com.example.data.model.HostLock
import com.example.data.model.LockStatus
import com.example.data.model.SharedWorld
import com.example.data.model.TransportType
import com.example.data.model.VersionStatus
import com.example.data.model.WorldMember
import com.example.data.model.WorldSize
import com.example.data.model.WorldVersion
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.WriteBatch
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom
import java.util.Date
import java.util.UUID

class HostLockConflictException(message: String) : IllegalStateException(message)

class WorldRepository(internal val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    companion object {
        const val LEASE_DURATION_MS = 90_000L
        const val HEARTBEAT_INTERVAL_MS = 25_000L
        const val MAX_WORLDS_LIMIT = 25L
        const val MAX_MEMBERS_LIMIT = 16L
        const val VERSIONS_PAGE_SIZE = 10L
        const val SYNC_VERSIONS_PAGE_SIZE = 50L
        const val MAX_BATCH_OPS = 450
        private const val INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    }

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Google Sign-In required before accessing Firestore.")

    private fun currentDisplayName(): String =
        (auth.currentUser?.displayName?.takeIf { it.isNotBlank() }
            ?: auth.currentUser?.email?.substringBefore("@")
            ?: "Terraria Player").take(80)

    private fun generateInviteCode(): String {
        val rnd = SecureRandom()
        return buildString {
            repeat(8) { append(INVITE_ALPHABET[rnd.nextInt(INVITE_ALPHABET.length)]) }
        }
    }

    private suspend fun commitChunked(operations: List<(WriteBatch) -> Unit>) {
        if (operations.isEmpty()) return
        for (chunk in operations.chunked(MAX_BATCH_OPS)) {
            val batch = db.batch()
            chunk.forEach { apply -> apply(batch) }
            batch.commit().await()
        }
    }

    fun observeMyWorlds(limit: Long = MAX_WORLDS_LIMIT): Flow<List<SharedWorld>> = flow {
        val uid = requireUserId()
        val path = "worlds"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", uid)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(limit.coerceIn(1L, MAX_WORLDS_LIMIT))
                .snapshots()
                .map { snap ->
                    snap.toObjects(SharedWorld::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMembers(worldId: String): Flow<List<WorldMember>> = flow {
        val uid = requireUserId()
        val path = "worlds/$worldId/members"
        emitAll(
            db.collection("worlds").document(worldId).collection("members")
                .whereArrayContains("memberUids", uid)
                .orderBy("lastSeenAt", Query.Direction.DESCENDING)
                .limit(MAX_MEMBERS_LIMIT)
                .snapshots()
                .map { snap ->
                    snap.toObjects(WorldMember::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeHostLock(worldId: String): Flow<HostLock?> = flow {
        val uid = requireUserId()
        val path = "worlds/$worldId/session/lock"
        emitAll(
            db.collection("worlds").document(worldId).collection("session").document("lock")
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(HostLock::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeVersions(
        worldId: String,
        limit: Long = VERSIONS_PAGE_SIZE
    ): Flow<List<WorldVersion>> = flow {
        val uid = requireUserId()
        val path = "worlds/$worldId/versions"
        emitAll(
            db.collection("worlds").document(worldId).collection("versions")
                .whereArrayContains("memberUids", uid)
                .orderBy("versionNumber", Query.Direction.DESCENDING)
                .limit(limit.coerceIn(1L, 100L))
                .snapshots()
                .map { snap ->
                    snap.toObjects(WorldVersion::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun getVersion(worldId: String, versionId: String): Result<WorldVersion?> {
        val path = "worlds/$worldId/versions/$versionId"
        return try {
            requireUserId()
            val snap = db.collection("worlds")
                .document(worldId)
                .collection("versions")
                .document(versionId)
                .get()
                .await()
            val ver = if (snap.exists()) {
                snap.toObject(WorldVersion::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            } else null
            Result.success(ver)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun createWorld(
        rawName: String,
        size: WorldSize,
        terrariaVersion: String,
        telemetry: DeviceTelemetry
    ): Result<SharedWorld> {
        val path = "worlds"
        return try {
            val uid = requireUserId()
            val cleanName = rawName.trim()
            require(cleanName.length in 2..60) { "World name must be 2 to 60 characters." }
            val cleanVersion = terrariaVersion.trim().ifBlank { "1.4.6" }.take(16)
            val worldId = "w_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val inviteCode = generateInviteCode()

            val worldRef = db.collection("worlds").document(worldId)
            val inviteRef = db.collection("invites").document(inviteCode)
            val memberRef = worldRef.collection("members").document(uid)
            val lockRef = worldRef.collection("session").document("lock")

            // Single atomic batch (validated via existsAfter/getAfter in firestore.rules)
            db.runBatch { batch ->
                batch.set(
                    worldRef,
                    mapOf(
                        "name" to cleanName,
                        "inviteCode" to inviteCode,
                        "terrariaVersion" to cleanVersion,
                        "worldSize" to size.name,
                        "ownerUid" to uid,
                        "memberUids" to listOf(uid),
                        "activeVersionNumber" to 0L,
                        "retentionLimit" to 5L,
                        "idleTimeoutSeconds" to 180L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.set(
                    inviteRef,
                    mapOf(
                        "inviteCode" to inviteCode,
                        "worldId" to worldId,
                        "worldName" to cleanName,
                        "ownerUid" to uid,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.set(
                    memberRef,
                    memberPayload(uid, listOf(uid), telemetry, ConnectionState.ONLINE)
                )
                batch.set(
                    lockRef,
                    mapOf(
                        "status" to LockStatus.UNLOCKED.name,
                        "hostUid" to "",
                        "hostName" to "",
                        "hostDevice" to "",
                        "leaseId" to "",
                        "fencingToken" to 0L,
                        "endpointHost" to "",
                        "endpointPort" to 7777L,
                        "transportType" to TransportType.NONE.name,
                        "connectedPlayerUids" to emptyList<String>(),
                        "memberUids" to listOf(uid),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }.await()

            Result.success(
                SharedWorld(
                    id = worldId,
                    name = cleanName,
                    inviteCode = inviteCode,
                    terrariaVersion = cleanVersion,
                    worldSize = size.name,
                    ownerUid = uid,
                    memberUids = listOf(uid)
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinWorldByInvite(
        rawCode: String,
        telemetry: DeviceTelemetry
    ): Result<String> {
        val code = rawCode.trim().uppercase()
        val path = "invites/$code"
        return try {
            val uid = requireUserId()
            require(code.matches(Regex("^[A-Z0-9]{6,12}$"))) {
                "Invite code must be 6–12 uppercase letters or digits."
            }
            val inviteSnap = db.collection("invites").document(code).get().await()
            require(inviteSnap.exists()) { "Invite code '$code' was not found." }
            val worldId = inviteSnap.data?.get("worldId") as? String
                ?: error("Invite record is incomplete.")

            val worldRef = db.collection("worlds").document(worldId)
            val (joinedFreshly, updatedMembers) = db.runTransaction { tx ->
                val worldSnap = tx.get(worldRef)
                val existing = (worldSnap.data?.get("memberUids") as? List<*>)
                    ?.filterIsInstance<String>()
                    ?: emptyList()
                val added = uid !in existing
                val next = if (added) existing + uid else existing
                if (added) {
                    tx.update(
                        worldRef,
                        mapOf(
                            "memberUids" to next,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                added to next
            }.await()

            // Batch member creation/refresh + lock memberUids sync together
            val memberRef = worldRef.collection("members").document(uid)
            val lockRef = worldRef.collection("session").document("lock")
            try {
                db.runBatch { batch ->
                    batch.set(memberRef, memberPayload(uid, updatedMembers, telemetry, ConnectionState.ONLINE))
                    batch.update(
                        lockRef,
                        mapOf(
                            "memberUids" to updatedMembers,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }.await()
            } catch (_: Exception) {
                // Fallback if lock doc is concurrently changing; still ensure own member record exists
                memberRef.set(memberPayload(uid, updatedMembers, telemetry, ConnectionState.ONLINE)).await()
            }

            if (joinedFreshly) {
                syncDenormalizedMemberUids(SharedWorld(id = worldId, memberUids = updatedMembers))
            }

            Result.success(worldId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    /**
     * Propagates updated world.memberUids to stale subcollection docs in chunked batches.
     * Avoids downloading chunk Base64 payloads by deriving deterministic chunk doc IDs ("0".."N-1").
     */
    suspend fun syncDenormalizedMemberUids(world: SharedWorld): Result<Unit> {
        val path = "worlds/${world.id}"
        return try {
            val uid = requireUserId()
            if (world.memberUids.size <= 1) {
                return Result.success(Unit)
            }
            val worldRef = db.collection("worlds").document(world.id)
            val ops = mutableListOf<(WriteBatch) -> Unit>()

            // 1. Check lock doc
            val lockRef = worldRef.collection("session").document("lock")
            val lockSnap = try {
                lockRef.get().await()
            } catch (_: FirebaseFirestoreException) {
                null
            }
            val lockMembers = (lockSnap?.data?.get("memberUids") as? List<*>)
                ?.filterIsInstance<String>() ?: emptyList()
            if (lockSnap != null && lockSnap.exists() && lockMembers != world.memberUids) {
                ops.add { batch ->
                    batch.update(
                        lockRef,
                        mapOf(
                            "memberUids" to world.memberUids,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }

            // 2. Check member docs (bounded at 16 by room cap)
            val memberSnap = worldRef.collection("members")
                .whereArrayContains("memberUids", uid)
                .limit(MAX_MEMBERS_LIMIT)
                .get()
                .await()
            for (doc in memberSnap.documents) {
                val cur = (doc.data?.get("memberUids") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                if (cur != world.memberUids) {
                    val ref = doc.reference
                    ops.add { batch ->
                        batch.update(
                            ref,
                            mapOf(
                                "memberUids" to world.memberUids,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }
            }

            // 3. Paginate versions and update stale manifests + deterministic chunk IDs (0 chunk reads)
            var lastVersionDoc: DocumentSnapshot? = null
            do {
                var query = worldRef.collection("versions")
                    .whereArrayContains("memberUids", uid)
                    .orderBy("versionNumber", Query.Direction.DESCENDING)
                    .limit(SYNC_VERSIONS_PAGE_SIZE)
                if (lastVersionDoc != null) {
                    query = query.startAfter(lastVersionDoc)
                }
                val versSnap = query.get().await()
                for (verDoc in versSnap.documents) {
                    val cur = (verDoc.data?.get("memberUids") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    if (cur != world.memberUids) {
                        val verRef: DocumentReference = verDoc.reference
                        ops.add { batch -> batch.update(verRef, "memberUids", world.memberUids) }

                        val status = verDoc.data?.get("status") as? String ?: ""
                        val chunkCount = (verDoc.data?.get("chunkCount") as? Number)?.toInt() ?: 0
                        if (status == VersionStatus.COMMITTED.name && chunkCount > 0) {
                            for (idx in 0 until chunkCount) {
                                val chunkRef = verRef.collection("chunks").document(idx.toString())
                                ops.add { batch -> batch.update(chunkRef, "memberUids", world.memberUids) }
                            }
                        }
                    }
                }
                lastVersionDoc = if (versSnap.size() >= SYNC_VERSIONS_PAGE_SIZE) versSnap.documents.lastOrNull() else null
            } while (lastVersionDoc != null)

            commitChunked(ops)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMyPresence(
        world: SharedWorld,
        telemetry: DeviceTelemetry,
        state: ConnectionState
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "worlds/${world.id}/members/$uid"
        return try {
            val memberRef = db.collection("worlds")
                .document(world.id)
                .collection("members")
                .document(uid)
            memberRef.set(memberPayload(uid, world.memberUids, telemetry, state)).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun acquireHostLock(
        world: SharedWorld,
        deviceModel: String,
        endpointHost: String,
        endpointPort: Int,
        transportType: TransportType,
        allowInitRetry: Boolean = true
    ): Result<HostLock> {
        val path = "worlds/${world.id}/session/lock"
        return try {
            val uid = requireUserId()
            val name = currentDisplayName()
            val leaseId = "lease_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val expiresAt = Timestamp(Date(System.currentTimeMillis() + LEASE_DURATION_MS))
            val worldRef = db.collection("worlds").document(world.id)
            val lockRef = worldRef.collection("session").document("lock")

            val acquired = db.runTransaction<HostLock?> { tx ->
                val worldSnap = tx.get(worldRef)
                val authoritativeMembers = (worldSnap.data?.get("memberUids") as? List<*>)
                    ?.filterIsInstance<String>()
                    ?.takeIf { it.isNotEmpty() }
                    ?: world.memberUids

                val snap = tx.get(lockRef)
                if (!snap.exists()) {
                    tx.set(
                        lockRef,
                        mapOf(
                            "status" to LockStatus.UNLOCKED.name,
                            "hostUid" to "",
                            "hostName" to "",
                            "hostDevice" to "",
                            "leaseId" to "",
                            "fencingToken" to 0L,
                            "endpointHost" to "",
                            "endpointPort" to 7777L,
                            "transportType" to TransportType.NONE.name,
                            "connectedPlayerUids" to emptyList<String>(),
                            "memberUids" to authoritativeMembers,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction null
                }

                val statusRaw = snap.data?.get("status") as? String ?: LockStatus.UNLOCKED.name
                val currentExp = snap.getTimestamp("expiresAt")
                val currentToken = (snap.data?.get("fencingToken") as? Number)?.toLong() ?: 0L
                val existingHostUid = snap.data?.get("hostUid") as? String ?: ""
                val existingHost = snap.data?.get("hostName") as? String ?: "another player"
                val existingLeaseId = snap.data?.get("leaseId") as? String ?: ""
                val existingPlayers = (snap.data?.get("connectedPlayerUids") as? List<*>)
                    ?.filterIsInstance<String>() ?: listOf(uid)
                val nowMs = System.currentTimeMillis()
                val isExpired = currentExp == null || currentExp.toDate().time < nowMs

                if (statusRaw == LockStatus.LOCKED.name && !isExpired) {
                    if (existingHostUid == uid) {
                        tx.update(
                            lockRef,
                            mapOf(
                                "endpointHost" to endpointHost.take(128),
                                "endpointPort" to endpointPort.coerceIn(1, 65535).toLong(),
                                "transportType" to transportType.name,
                                "connectedPlayerUids" to (existingPlayers.ifEmpty { listOf(uid) }).take(16),
                                "heartbeatAt" to FieldValue.serverTimestamp(),
                                "expiresAt" to expiresAt,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                        return@runTransaction HostLock(
                            id = "lock",
                            status = LockStatus.LOCKED.name,
                            hostUid = uid,
                            hostName = name,
                            hostDevice = deviceModel.take(80),
                            leaseId = existingLeaseId,
                            fencingToken = currentToken,
                            endpointHost = endpointHost.take(128),
                            endpointPort = endpointPort.toLong(),
                            transportType = transportType.name,
                            connectedPlayerUids = existingPlayers,
                            memberUids = authoritativeMembers,
                            expiresAt = expiresAt
                        )
                    }
                    throw HostLockConflictException(
                        "World is currently hosted by $existingHost. Join their session or wait for lock expiry."
                    )
                }

                val nextToken = currentToken + 1L
                tx.update(
                    lockRef,
                    mapOf(
                        "status" to LockStatus.LOCKED.name,
                        "hostUid" to uid,
                        "hostName" to name,
                        "hostDevice" to deviceModel.take(80),
                        "leaseId" to leaseId,
                        "fencingToken" to nextToken,
                        "endpointHost" to endpointHost.take(128),
                        "endpointPort" to endpointPort.coerceIn(1, 65535).toLong(),
                        "transportType" to transportType.name,
                        "connectedPlayerUids" to listOf(uid),
                        "memberUids" to authoritativeMembers,
                        "acquiredAt" to FieldValue.serverTimestamp(),
                        "heartbeatAt" to FieldValue.serverTimestamp(),
                        "expiresAt" to expiresAt,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                HostLock(
                    id = "lock",
                    status = LockStatus.LOCKED.name,
                    hostUid = uid,
                    hostName = name,
                    hostDevice = deviceModel.take(80),
                    leaseId = leaseId,
                    fencingToken = nextToken,
                    endpointHost = endpointHost.take(128),
                    endpointPort = endpointPort.toLong(),
                    transportType = transportType.name,
                    connectedPlayerUids = listOf(uid),
                    memberUids = authoritativeMembers,
                    expiresAt = expiresAt
                )
            }.await()

            if (acquired == null) {
                if (allowInitRetry) {
                    return acquireHostLock(
                        world = world,
                        deviceModel = deviceModel,
                        endpointHost = endpointHost,
                        endpointPort = endpointPort,
                        transportType = transportType,
                        allowInitRetry = false
                    )
                }
                return Result.failure(HostLockConflictException("Could not initialize session lock. Please try again."))
            }
            Result.success(acquired)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HostLockConflictException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun renewHostHeartbeat(
        worldId: String,
        endpointHost: String,
        endpointPort: Int,
        transportType: TransportType,
        connectedPlayerUids: List<String>
    ): Result<Unit> {
        val path = "worlds/$worldId/session/lock"
        return try {
            val uid = requireUserId()
            val expiresAt = Timestamp(Date(System.currentTimeMillis() + LEASE_DURATION_MS))
            db.collection("worlds").document(worldId).collection("session").document("lock")
                .update(
                    mapOf(
                        "endpointHost" to endpointHost.take(128),
                        "endpointPort" to endpointPort.coerceIn(1, 65535).toLong(),
                        "transportType" to transportType.name,
                        "connectedPlayerUids" to (connectedPlayerUids.ifEmpty { listOf(uid) }).take(16),
                        "heartbeatAt" to FieldValue.serverTimestamp(),
                        "expiresAt" to expiresAt,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun releaseHostLock(worldId: String): Result<Unit> {
        val path = "worlds/$worldId/session/lock"
        return try {
            requireUserId()
            db.collection("worlds").document(worldId).collection("session").document("lock")
                .update(
                    mapOf(
                        "status" to LockStatus.UNLOCKED.name,
                        "hostUid" to "",
                        "hostName" to "",
                        "hostDevice" to "",
                        "leaseId" to "",
                        "endpointHost" to "",
                        "endpointPort" to 7777L,
                        "transportType" to TransportType.NONE.name,
                        "connectedPlayerUids" to emptyList<String>(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun restoreVersionPointer(
        world: SharedWorld,
        version: WorldVersion,
        deviceModel: String
    ): Result<Unit> {
        val path = "worlds/${world.id}"
        return try {
            val uid = requireUserId()
            require(world.ownerUid == uid || version.uploadedByUid == uid) {
                "Only the world owner or the member who uploaded v${version.versionNumber} can restore it."
            }
            val lockSnap = db.collection("worlds").document(world.id)
                .collection("session").document("lock").get().await()
            val lockStatus = lockSnap.data?.get("status") as? String ?: LockStatus.UNLOCKED.name
            val exp = lockSnap.getTimestamp("expiresAt")
            val activeLock = lockStatus == LockStatus.LOCKED.name &&
                exp != null && exp.toDate().time > System.currentTimeMillis()
            require(!activeLock) { "Cannot restore a backup while someone holds the active host lock." }

            db.collection("worlds").document(world.id).update(
                mapOf(
                    "activeVersionId" to version.id,
                    "activeVersionNumber" to version.versionNumber,
                    "activeRawSizeBytes" to version.rawSizeBytes,
                    "activeCompressedSizeBytes" to version.compressedSizeBytes,
                    "activeRawSha256" to version.rawSha256,
                    "lastSavedByDevice" to deviceModel.take(80),
                    "lastSavedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateWorldSettings(
        world: SharedWorld,
        retentionLimit: Long,
        idleTimeoutSeconds: Long,
        worldSize: WorldSize
    ): Result<Unit> {
        val path = "worlds/${world.id}"
        return try {
            val uid = requireUserId()
            require(world.ownerUid == uid) { "Only the world owner can change room policy settings." }
            db.collection("worlds").document(world.id).update(
                mapOf(
                    "retentionLimit" to retentionLimit.coerceIn(2L, 10L),
                    "idleTimeoutSeconds" to idleTimeoutSeconds.coerceIn(60L, 3600L),
                    "worldSize" to worldSize.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private fun memberPayload(
        uid: String,
        memberUids: List<String>,
        telemetry: DeviceTelemetry,
        state: ConnectionState
    ): Map<String, Any> = mapOf(
        "uid" to uid,
        "displayName" to currentDisplayName(),
        "deviceModel" to telemetry.displayDeviceName,
        "ramTotalMb" to telemetry.ramTotalMb.coerceIn(0L, 262_144L),
        "ramAvailableMb" to telemetry.ramAvailableMb.coerceIn(0L, 262_144L),
        "abi" to telemetry.primaryAbi.ifBlank { "unknown" }.take(40),
        "connectionState" to state.name,
        "memberUids" to memberUids,
        "lastSeenAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

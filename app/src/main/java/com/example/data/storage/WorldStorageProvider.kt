package com.example.data.storage

import android.content.Context
import com.example.data.firestore.OperationType
import com.example.data.firestore.handleFirestoreError
import com.example.data.local.CachedWorldEntity
import com.example.data.local.PendingTransferEntity
import com.example.data.local.TransferDao
import com.example.data.model.SharedWorld
import com.example.data.model.TransferProgress
import com.example.data.model.VersionStatus
import com.example.data.model.WorldVersion
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.WriteBatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

interface WorldStorageProvider {
    suspend fun uploadWorldBytes(
        world: SharedWorld,
        rawBytes: ByteArray,
        deviceModel: String,
        fencingToken: Long,
        notes: String,
        onProgress: (TransferProgress) -> Unit
    ): Result<WorldVersion>

    suspend fun resumePendingUpload(
        world: SharedWorld,
        pending: PendingTransferEntity,
        deviceModel: String,
        onProgress: (TransferProgress) -> Unit
    ): Result<WorldVersion>

    suspend fun downloadAndVerifyVersion(
        world: SharedWorld,
        version: WorldVersion,
        onProgress: (TransferProgress) -> Unit
    ): Result<File>

    suspend fun pruneOldVersions(
        world: SharedWorld,
        versions: List<WorldVersion>,
        keepCount: Int
    ): Result<Int>
}

class FirestoreChunkStorageProvider(
    private val context: Context,
    private val db: FirebaseFirestore,
    private val transferDao: TransferDao
) : WorldStorageProvider {

    private val auth = Firebase.auth

    companion object {
        private const val CHUNK_CONCURRENCY = 4
        private const val MAX_BATCH_OPS = 450
    }

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Google Sign-In required for cloud world storage.")

    private fun worldsDir(): File = File(context.filesDir, "worlds").apply { mkdirs() }
    private fun stagingDir(): File = File(context.filesDir, "staging").apply { mkdirs() }

    private suspend fun fetchAuthoritativeMemberUids(world: SharedWorld): List<String> {
        val snap = db.collection("worlds").document(world.id).get().await()
        return (snap.data?.get("memberUids") as? List<*>)
            ?.filterIsInstance<String>()
            ?.takeIf { it.isNotEmpty() }
            ?: world.memberUids
    }

    private suspend fun commitChunked(operations: List<(WriteBatch) -> Unit>) {
        if (operations.isEmpty()) return
        for (chunk in operations.chunked(MAX_BATCH_OPS)) {
            val batch = db.batch()
            chunk.forEach { apply -> apply(batch) }
            batch.commit().await()
        }
    }

    override suspend fun uploadWorldBytes(
        world: SharedWorld,
        rawBytes: ByteArray,
        deviceModel: String,
        fencingToken: Long,
        notes: String,
        onProgress: (TransferProgress) -> Unit
    ): Result<WorldVersion> = withContext(Dispatchers.IO) {
        val docPath = "worlds/${world.id}/versions"
        try {
            val uid = requireUserId()
            onProgress(TransferProgress(active = true, phaseLabel = "Compressing & hashing .wld…"))
            val memberUids = fetchAuthoritativeMemberUids(world)
            val bundle = WorldChunkEngine.prepareWorldBundle(rawBytes)
            val versionId = "v${world.activeVersionNumber + 1}_${UUID.randomUUID().toString().take(8)}"
            val nextVersionNumber = world.activeVersionNumber + 1L

            val stagedRaw = File(stagingDir(), "$versionId.wld")
            val stagedCompressed = File(stagingDir(), "$versionId.wld.gz")
            WorldChunkEngine.writeAtomic(stagedRaw, rawBytes)
            WorldChunkEngine.writeAtomic(stagedCompressed, bundle.compressedBytes)

            val pending = PendingTransferEntity(
                versionId = versionId,
                worldId = world.id,
                direction = "UPLOAD",
                versionNumber = nextVersionNumber,
                localRawFilePath = stagedRaw.absolutePath,
                localCompressedFilePath = stagedCompressed.absolutePath,
                rawSizeBytes = bundle.rawSizeBytes,
                compressedSizeBytes = bundle.compressedSizeBytes,
                rawSha256 = bundle.rawSha256,
                compressedSha256 = bundle.compressedSha256,
                totalChunks = bundle.chunkCount,
                completedChunksCsv = "",
                fencingToken = fencingToken,
                notes = notes.take(200),
                parentVersionId = world.activeVersionId.orEmpty(),
                updatedAtMs = System.currentTimeMillis()
            )
            transferDao.upsertPending(pending)

            val versionRef = db.collection("worlds")
                .document(world.id)
                .collection("versions")
                .document(versionId)

            val manifestPayload = mapOf(
                "versionNumber" to nextVersionNumber,
                "status" to VersionStatus.UPLOADING.name,
                "rawSizeBytes" to bundle.rawSizeBytes,
                "compressedSizeBytes" to bundle.compressedSizeBytes,
                "chunkCount" to bundle.chunkCount.toLong(),
                "chunkSizeBytes" to bundle.chunkSizeBytes.toLong(),
                "rawSha256" to bundle.rawSha256,
                "compressedSha256" to bundle.compressedSha256,
                "uploadedByUid" to uid,
                "uploadedByDevice" to deviceModel.take(80),
                "parentVersionId" to world.activeVersionId.orEmpty(),
                "fencingToken" to fencingToken,
                "notes" to notes.take(200),
                "memberUids" to memberUids,
                "createdAt" to FieldValue.serverTimestamp()
            )
            versionRef.set(manifestPayload).await()

            uploadRemainingChunks(
                world = world,
                memberUids = memberUids,
                pending = pending,
                compressedBytes = bundle.compressedBytes,
                alreadyDone = emptySet(),
                uid = uid,
                deviceModel = deviceModel,
                onProgress = onProgress
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun resumePendingUpload(
        world: SharedWorld,
        pending: PendingTransferEntity,
        deviceModel: String,
        onProgress: (TransferProgress) -> Unit
    ): Result<WorldVersion> = withContext(Dispatchers.IO) {
        val docPath = "worlds/${world.id}/versions/${pending.versionId}"
        try {
            val uid = requireUserId()
            val compressedFile = File(pending.localCompressedFilePath)
            require(compressedFile.exists()) {
                "Local staged world file was removed; please re-import the .wld file."
            }
            val compressedBytes = compressedFile.readBytes()
            val actualHash = WorldChunkEngine.sha256Hex(compressedBytes)
            require(actualHash.equals(pending.compressedSha256, ignoreCase = true)) {
                "Staged backup failed SHA-256 integrity check; re-import the .wld file."
            }

            val memberUids = fetchAuthoritativeMemberUids(world)

            // Ensure manifest exists (crash may have happened before manifest creation)
            val versionRef = db.collection("worlds")
                .document(world.id)
                .collection("versions")
                .document(pending.versionId)
            val existingManifest = versionRef.get().await()
            if (!existingManifest.exists()) {
                versionRef.set(
                    mapOf(
                        "versionNumber" to pending.versionNumber,
                        "status" to VersionStatus.UPLOADING.name,
                        "rawSizeBytes" to pending.rawSizeBytes,
                        "compressedSizeBytes" to pending.compressedSizeBytes,
                        "chunkCount" to pending.totalChunks.toLong(),
                        "chunkSizeBytes" to WorldChunkEngine.DEFAULT_CHUNK_SIZE_BYTES.toLong(),
                        "rawSha256" to pending.rawSha256,
                        "compressedSha256" to pending.compressedSha256,
                        "uploadedByUid" to uid,
                        "uploadedByDevice" to deviceModel.take(80),
                        "parentVersionId" to pending.parentVersionId,
                        "fencingToken" to pending.fencingToken,
                        "notes" to pending.notes.take(200),
                        "memberUids" to memberUids,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // Only verify chunks NOT already recorded in Room (avoids re-downloading uploaded chunks)
            val skipped = pending.completedChunkSet().toMutableSet()
            val unconfirmed = (0 until pending.totalChunks).filter { it !in skipped }
            if (existingManifest.exists() && unconfirmed.isNotEmpty()) {
                for (batch in unconfirmed.chunked(CHUNK_CONCURRENCY)) {
                    val checks = coroutineScope {
                        batch.map { idx ->
                            async {
                                val doc = versionRef.collection("chunks").document(idx.toString()).get().await()
                                val remoteHash = doc.data?.get("chunkSha256") as? String
                                if (doc.exists() && !remoteHash.isNullOrBlank()) idx to remoteHash else null
                            }
                        }.awaitAll()
                    }
                    for (pair in checks) {
                        if (pair != null) {
                            val (idx, remoteHash) = pair
                            val expected = WorldChunkEngine.sliceChunk(compressedBytes, idx).sha256
                            if (remoteHash.equals(expected, ignoreCase = true)) {
                                skipped.add(idx)
                            }
                        }
                    }
                }
            }

            uploadRemainingChunks(
                world = world,
                memberUids = memberUids,
                pending = pending,
                compressedBytes = compressedBytes,
                alreadyDone = skipped,
                uid = uid,
                deviceModel = deviceModel,
                onProgress = onProgress
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    private suspend fun uploadRemainingChunks(
        world: SharedWorld,
        memberUids: List<String>,
        pending: PendingTransferEntity,
        compressedBytes: ByteArray,
        alreadyDone: Set<Int>,
        uid: String,
        deviceModel: String,
        onProgress: (TransferProgress) -> Unit
    ): Result<WorldVersion> {
        val versionRef = db.collection("worlds")
            .document(world.id)
            .collection("versions")
            .document(pending.versionId)
        val completed = alreadyDone.toMutableSet()
        var bytesDone = completed.sumOf { idx ->
            val start = idx * WorldChunkEngine.DEFAULT_CHUNK_SIZE_BYTES
            val end = minOf(start + WorldChunkEngine.DEFAULT_CHUNK_SIZE_BYTES, compressedBytes.size)
            (end - start).coerceAtLeast(0).toLong()
        }

        for (index in 0 until pending.totalChunks) {
            if (completed.contains(index)) {
                onProgress(
                    TransferProgress(
                        active = true,
                        phaseLabel = "Verified existing chunk ${index + 1}/${pending.totalChunks}",
                        completedChunks = completed.size,
                        totalChunks = pending.totalChunks,
                        bytesProcessed = bytesDone,
                        totalBytes = pending.compressedSizeBytes
                    )
                )
                continue
            }

            val chunk = WorldChunkEngine.sliceChunk(compressedBytes, index)
            versionRef.collection("chunks").document(index.toString()).set(
                mapOf(
                    "chunkIndex" to chunk.index.toLong(),
                    "payload" to chunk.base64Payload,
                    "byteLength" to chunk.byteLength.toLong(),
                    "chunkSha256" to chunk.sha256,
                    "uploadedByUid" to uid,
                    "memberUids" to memberUids,
                    "uploadedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            completed.add(index)
            bytesDone += chunk.byteLength.toLong()
            transferDao.upsertPending(
                pending.copy(
                    completedChunksCsv = completed.sorted().joinToString(","),
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            onProgress(
                TransferProgress(
                    active = true,
                    phaseLabel = "Uploading chunk ${completed.size}/${pending.totalChunks}…",
                    completedChunks = completed.size,
                    totalChunks = pending.totalChunks,
                    bytesProcessed = bytesDone,
                    totalBytes = pending.compressedSizeBytes
                )
            )
        }

        // Atomic commit: flip version COMMITTED and advance authoritative world pointer
        onProgress(
            TransferProgress(
                active = true,
                phaseLabel = "Committing authoritative snapshot…",
                completedChunks = pending.totalChunks,
                totalChunks = pending.totalChunks,
                bytesProcessed = pending.compressedSizeBytes,
                totalBytes = pending.compressedSizeBytes
            )
        )

        val worldRef = db.collection("worlds").document(world.id)
        db.runBatch { batch ->
            batch.update(
                versionRef,
                mapOf(
                    "status" to VersionStatus.COMMITTED.name,
                    "committedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                worldRef,
                mapOf(
                    "activeVersionId" to pending.versionId,
                    "activeVersionNumber" to pending.versionNumber,
                    "activeRawSizeBytes" to pending.rawSizeBytes,
                    "activeCompressedSizeBytes" to pending.compressedSizeBytes,
                    "activeRawSha256" to pending.rawSha256,
                    "lastSavedByDevice" to deviceModel.take(80),
                    "lastSavedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
        }.await()

        val cachedFile = File(worldsDir(), "${world.id}.wld")
        val stagedRaw = File(pending.localRawFilePath)
        if (stagedRaw.exists()) {
            WorldChunkEngine.copyFileAtomic(stagedRaw, cachedFile)
            stagedRaw.delete()
        }
        File(pending.localCompressedFilePath).delete()

        transferDao.upsertCachedWorld(
            CachedWorldEntity(
                worldId = world.id,
                versionId = pending.versionId,
                versionNumber = pending.versionNumber,
                localFilePath = cachedFile.absolutePath,
                rawSizeBytes = pending.rawSizeBytes,
                rawSha256 = pending.rawSha256,
                savedAtMs = System.currentTimeMillis()
            )
        )
        transferDao.deletePending(pending.versionId)

        return Result.success(
            WorldVersion(
                id = pending.versionId,
                versionNumber = pending.versionNumber,
                status = VersionStatus.COMMITTED.name,
                rawSizeBytes = pending.rawSizeBytes,
                compressedSizeBytes = pending.compressedSizeBytes,
                chunkCount = pending.totalChunks.toLong(),
                chunkSizeBytes = WorldChunkEngine.DEFAULT_CHUNK_SIZE_BYTES.toLong(),
                rawSha256 = pending.rawSha256,
                compressedSha256 = pending.compressedSha256,
                uploadedByUid = uid,
                uploadedByDevice = deviceModel.take(80),
                parentVersionId = pending.parentVersionId,
                fencingToken = pending.fencingToken,
                notes = pending.notes,
                memberUids = memberUids
            )
        )
    }

    override suspend fun downloadAndVerifyVersion(
        world: SharedWorld,
        version: WorldVersion,
        onProgress: (TransferProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val docPath = "worlds/${world.id}/versions/${version.id}/chunks"
        try {
            requireUserId()
            val existingCache = transferDao.getCachedWorld(world.id)
            if (existingCache != null &&
                existingCache.versionId == version.id &&
                existingCache.rawSha256.equals(version.rawSha256, ignoreCase = true)
            ) {
                val cachedFile = File(existingCache.localFilePath)
                if (cachedFile.exists() && WorldChunkEngine.sha256File(cachedFile)
                        .equals(version.rawSha256, ignoreCase = true)
                ) {
                    return@withContext Result.success(cachedFile)
                }
            }

            val total = version.chunkCount.toInt()
            val chunksRef = db.collection("worlds")
                .document(world.id)
                .collection("versions")
                .document(version.id)
                .collection("chunks")

            val verifiedSlices = mutableListOf<Pair<Int, ByteArray>>()
            var bytesDone = 0L

            // Bounded parallel fetches (4 concurrent) reduce latency without spiking memory
            for (batch in (0 until total).chunked(CHUNK_CONCURRENCY)) {
                onProgress(
                    TransferProgress(
                        active = true,
                        phaseLabel = "Downloading chunks ${batch.first() + 1}–${batch.last() + 1}/$total…",
                        completedChunks = verifiedSlices.size,
                        totalChunks = total,
                        bytesProcessed = bytesDone,
                        totalBytes = version.compressedSizeBytes
                    )
                )
                val fetched = coroutineScope {
                    batch.map { idx ->
                        async {
                            val snap = chunksRef.document(idx.toString()).get().await()
                            val payload = snap.data?.get("payload") as? String
                                ?: error("Chunk $idx is missing from cloud backup.")
                            val chunkSha = snap.data?.get("chunkSha256") as? String
                                ?: error("Chunk $idx checksum is missing.")
                            val decoded = WorldChunkEngine.decodeAndVerifyChunk(payload, chunkSha)
                            idx to decoded
                        }
                    }.awaitAll()
                }
                for (pair in fetched) {
                    verifiedSlices.add(pair)
                    bytesDone += pair.second.size.toLong()
                }
            }

            onProgress(
                TransferProgress(
                    active = true,
                    phaseLabel = "Verifying full SHA-256 & decompressing…",
                    completedChunks = total,
                    totalChunks = total,
                    bytesProcessed = version.compressedSizeBytes,
                    totalBytes = version.compressedSizeBytes
                )
            )

            val rawBytes = WorldChunkEngine.reassembleAndVerify(
                chunks = verifiedSlices,
                expectedCompressedSha256 = version.compressedSha256,
                expectedRawSha256 = version.rawSha256
            )
            val targetFile = File(worldsDir(), "${world.id}.wld")
            WorldChunkEngine.writeAtomic(targetFile, rawBytes)

            transferDao.upsertCachedWorld(
                CachedWorldEntity(
                    worldId = world.id,
                    versionId = version.id,
                    versionNumber = version.versionNumber,
                    localFilePath = targetFile.absolutePath,
                    rawSizeBytes = version.rawSizeBytes,
                    rawSha256 = version.rawSha256,
                    savedAtMs = System.currentTimeMillis()
                )
            )
            Result.success(targetFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            Result.failure(e)
        }
    }

    /**
     * Batches archive transitions and deletes using deterministic chunk IDs ("0".."N-1")
     * with zero chunk document reads. Respects ownership rules (world owner or uploader).
     */
    override suspend fun pruneOldVersions(
        world: SharedWorld,
        versions: List<WorldVersion>,
        keepCount: Int
    ): Result<Int> = withContext(Dispatchers.IO) {
        val path = "worlds/${world.id}/versions"
        try {
            val uid = requireUserId()
            val isOwner = world.ownerUid == uid
            val candidates = versions
                .filter { it.id != world.activeVersionId && it.parsedStatus != VersionStatus.UPLOADING }
                .sortedByDescending { it.versionNumber }
                .drop((keepCount - 1).coerceAtLeast(0))
                .filter { isOwner || it.uploadedByUid == uid }

            if (candidates.isEmpty()) {
                return@withContext Result.success(0)
            }

            // Phase 1: batch transition COMMITTED -> ARCHIVED (required by security rules before delete)
            val archiveOps = mutableListOf<(WriteBatch) -> Unit>()
            for (ver in candidates) {
                if (ver.parsedStatus == VersionStatus.COMMITTED) {
                    val verRef = db.collection("worlds")
                        .document(world.id)
                        .collection("versions")
                        .document(ver.id)
                    archiveOps.add { batch -> batch.update(verRef, "status", VersionStatus.ARCHIVED.name) }
                }
            }
            commitChunked(archiveOps)

            // Phase 2: batch delete deterministic chunk refs (0 reads) + version manifest
            val deleteOps = mutableListOf<(WriteBatch) -> Unit>()
            for (ver in candidates) {
                val verRef = db.collection("worlds")
                    .document(world.id)
                    .collection("versions")
                    .document(ver.id)
                val chunkCount = ver.chunkCount.toInt().coerceAtLeast(0)
                for (idx in 0 until chunkCount) {
                    val chunkRef = verRef.collection("chunks").document(idx.toString())
                    deleteOps.add { batch -> batch.delete(chunkRef) }
                }
                deleteOps.add { batch -> batch.delete(verRef) }
            }
            commitChunked(deleteOps)

            Result.success(candidates.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}

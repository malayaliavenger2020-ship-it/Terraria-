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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Google Sign-In required for cloud world storage.")

    private fun worldsDir(): File = File(context.filesDir, "worlds").apply { mkdirs() }
    private fun stagingDir(): File = File(context.filesDir, "staging").apply { mkdirs() }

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
                "memberUids" to world.memberUids,
                "createdAt" to FieldValue.serverTimestamp()
            )
            versionRef.set(manifestPayload).await()

            uploadRemainingChunks(
                world = world,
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
                        "memberUids" to world.memberUids,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // Reconcile remote chunks matching our UID filter
            val remoteSnap = versionRef.collection("chunks")
                .whereArrayContains("memberUids", uid)
                .get()
                .await()
            val remoteVerified = remoteSnap.documents.mapNotNull { doc ->
                val idx = (doc.data?.get("chunkIndex") as? Number)?.toInt()
                val hash = doc.data?.get("chunkSha256") as? String
                if (idx != null && !hash.isNullOrBlank()) idx to hash else null
            }.toMap()

            val skipped = mutableSetOf<Int>()
            skipped.addAll(pending.completedChunkSet())
            for ((idx, remoteHash) in remoteVerified) {
                val expected = WorldChunkEngine.sliceChunk(compressedBytes, idx).sha256
                if (remoteHash.equals(expected, ignoreCase = true)) {
                    skipped.add(idx)
                }
            }

            uploadRemainingChunks(
                world = world,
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
                    "memberUids" to world.memberUids,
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

        // Promote staged raw file to verified local cache
        val cachedFile = File(worldsDir(), "${world.id}.wld")
        val stagedRaw = File(pending.localRawFilePath)
        if (stagedRaw.exists()) {
            WorldChunkEngine.writeAtomic(cachedFile, stagedRaw.readBytes())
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
                memberUids = world.memberUids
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
            val uid = requireUserId()
            // Fast path: reuse verified local cache if SHA-256 matches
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
            val verifiedSlices = mutableListOf<Pair<Int, ByteArray>>()
            var bytesDone = 0L

            for (idx in 0 until total) {
                onProgress(
                    TransferProgress(
                        active = true,
                        phaseLabel = "Downloading chunk ${idx + 1}/$total…",
                        completedChunks = idx,
                        totalChunks = total,
                        bytesProcessed = bytesDone,
                        totalBytes = version.compressedSizeBytes
                    )
                )
                val snap = db.collection("worlds")
                    .document(world.id)
                    .collection("versions")
                    .document(version.id)
                    .collection("chunks")
                    .document(idx.toString())
                    .get()
                    .await()

                val payload = snap.data?.get("payload") as? String
                    ?: error("Chunk $idx is missing from cloud backup.")
                val chunkSha = snap.data?.get("chunkSha256") as? String
                    ?: error("Chunk $idx checksum is missing.")
                val decoded = WorldChunkEngine.decodeAndVerifyChunk(payload, chunkSha)
                verifiedSlices.add(idx to decoded)
                bytesDone += decoded.size.toLong()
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

    override suspend fun pruneOldVersions(
        world: SharedWorld,
        versions: List<WorldVersion>,
        keepCount: Int
    ): Result<Int> = withContext(Dispatchers.IO) {
        val path = "worlds/${world.id}/versions"
        try {
            val uid = requireUserId()
            val committedOld = versions
                .filter { it.id != world.activeVersionId && it.parsedStatus != VersionStatus.UPLOADING }
                .sortedByDescending { it.versionNumber }
                .drop((keepCount - 1).coerceAtLeast(0))

            var pruned = 0
            for (ver in committedOld) {
                val verRef = db.collection("worlds")
                    .document(world.id)
                    .collection("versions")
                    .document(ver.id)
                if (ver.parsedStatus == VersionStatus.COMMITTED) {
                    verRef.update("status", VersionStatus.ARCHIVED.name).await()
                }
                val chunksSnap = verRef.collection("chunks")
                    .whereArrayContains("memberUids", uid)
                    .get()
                    .await()
                for (doc in chunksSnap.documents) {
                    doc.reference.delete().await()
                }
                verRef.delete().await()
                pruned++
            }
            Result.success(pruned)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}

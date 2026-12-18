package com.example

import com.example.data.model.HostLock
import com.example.data.model.LockStatus
import com.example.data.model.WorldSize
import com.example.data.storage.WorldChunkEngine
import com.google.firebase.Timestamp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Date
import kotlin.random.Random

class WorldChunkEngineTest {

    @Test
    fun roundTripMultiChunkCompressionAndVerificationSucceeds() {
        // Build a synthetic ~900 KB pseudo-random payload so it forces multiple chunks
        val rng = Random(42)
        val raw = ByteArray(900_000) { idx ->
            if (idx % 4 == 0) (idx and 0xFF).toByte() else rng.nextInt(256).toByte()
        }
        val bundle = WorldChunkEngine.prepareWorldBundle(raw, chunkSizeBytes = 200_000)
        assertTrue("Expected multi-chunk split", bundle.chunkCount >= 2)

        val decodedSlices = (0 until bundle.chunkCount).map { idx ->
            val chunk = WorldChunkEngine.sliceChunk(bundle.compressedBytes, idx, chunkSizeBytes = 200_000)
            val decoded = WorldChunkEngine.decodeAndVerifyChunk(chunk.base64Payload, chunk.sha256)
            idx to decoded
        }

        val restored = WorldChunkEngine.reassembleAndVerify(
            chunks = decodedSlices,
            expectedCompressedSha256 = bundle.compressedSha256,
            expectedRawSha256 = bundle.rawSha256
        )
        assertArrayEquals(raw, restored)
    }

    @Test
    fun tamperedChunkFailsSha256Verification() {
        val raw = ByteArray(4096) { (it % 127).toByte() }
        val bundle = WorldChunkEngine.prepareWorldBundle(raw, chunkSizeBytes = 2048)
        val chunk = WorldChunkEngine.sliceChunk(bundle.compressedBytes, 0, chunkSizeBytes = 2048)
        val wrongHash = "0".repeat(64)
        try {
            WorldChunkEngine.decodeAndVerifyChunk(chunk.base64Payload, wrongHash)
            fail("Expected SHA-256 mismatch failure")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("SHA-256", ignoreCase = true))
        }
    }

    @Test
    fun missingChunkFailsReassembly() {
        val raw = ByteArray(250_000) { it.toByte() }
        val bundle = WorldChunkEngine.prepareWorldBundle(raw, chunkSizeBytes = 1000)
        if (bundle.chunkCount < 2) {
            val bundle2 = WorldChunkEngine.prepareWorldBundle(ByteArray(300_000) { (it * 31).toByte() }, chunkSizeBytes = 500)
            val slices = (0 until bundle2.chunkCount - 1).map { idx ->
                val c = WorldChunkEngine.sliceChunk(bundle2.compressedBytes, idx, chunkSizeBytes = 500)
                idx to WorldChunkEngine.decodeAndVerifyChunk(c.base64Payload, c.sha256)
            }
            try {
                WorldChunkEngine.reassembleAndVerify(slices, bundle2.compressedSha256, bundle2.rawSha256)
                fail("Expected missing chunk failure")
            } catch (_: IllegalArgumentException) {
                // Expected
            }
            return
        }
        val onlyFirst = WorldChunkEngine.sliceChunk(bundle.compressedBytes, 0, chunkSizeBytes = 1000)
        try {
            WorldChunkEngine.reassembleAndVerify(
                chunks = listOf(0 to WorldChunkEngine.decodeAndVerifyChunk(onlyFirst.base64Payload, onlyFirst.sha256)),
                expectedCompressedSha256 = bundle.compressedSha256,
                expectedRawSha256 = bundle.rawSha256
            )
            fail("Expected compressed hash mismatch failure")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun inspectTerrariaHeaderDetectsReLogicMagic() {
        val header = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(279)
        header.put("relogic".toByteArray(Charsets.US_ASCII))
        val info = WorldChunkEngine.inspectTerrariaHeader(header.array())
        assertTrue(info.magicMatchesReLogic)
        assertEquals(279, info.fileFormatVersion)
    }

    @Test
    fun hostLockExpiryLogicAndEnumFallbackAreSafe() {
        val now = 1_700_000_000_000L
        val activeLock = HostLock(
            status = LockStatus.LOCKED.name,
            expiresAt = Timestamp(Date(now + 60_000L))
        )
        val staleLock = HostLock(
            status = LockStatus.LOCKED.name,
            expiresAt = Timestamp(Date(now - 5_000L))
        )
        assertFalse(activeLock.expiredAt(now))
        assertTrue(staleLock.expiredAt(now))
        assertEquals(WorldSize.SMALL, WorldSize.fromRaw("UNKNOWN_FUTURE_SIZE"))
    }
}

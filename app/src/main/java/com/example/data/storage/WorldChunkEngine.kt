package com.example.data.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class PreparedChunk(
    val index: Int,
    val byteLength: Int,
    val base64Payload: String,
    val sha256: String
)

data class TerrariaHeaderInfo(
    val rawSizeBytes: Long,
    val fileFormatVersion: Int?,
    val magicMatchesReLogic: Boolean,
    val summary: String
)

data class PreparedWorldBundle(
    val compressedBytes: ByteArray,
    val rawSizeBytes: Long,
    val compressedSizeBytes: Long,
    val rawSha256: String,
    val compressedSha256: String,
    val chunkSizeBytes: Int,
    val chunkCount: Int
)

object WorldChunkEngine {
    // 500 KiB raw slice => ~667 KiB Base64 payload, safely below Firestore's 1 MiB document cap.
    const val DEFAULT_CHUNK_SIZE_BYTES = 512_000
    const val MAX_CHUNKS = 200
    const val MAX_RAW_WORLD_BYTES = 104_857_600L // 100 MiB safety guard

    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val B64_DECODE = IntArray(128) { -1 }.apply {
        for (i in B64_ALPHABET.indices) {
            this[B64_ALPHABET[i].code] = i
        }
    }

    fun encodeBase64(input: ByteArray): String {
        val out = StringBuilder(((input.size + 2) / 3) * 4)
        var i = 0
        while (i < input.size) {
            val b0 = input[i].toInt() and 0xFF
            val b1 = if (i + 1 < input.size) input[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < input.size) input[i + 2].toInt() and 0xFF else 0

            out.append(B64_ALPHABET[b0 ushr 2])
            out.append(B64_ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(if (i + 1 < input.size) B64_ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
            out.append(if (i + 2 < input.size) B64_ALPHABET[b2 and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decodeBase64(input: String): ByteArray {
        val cleaned = input.filterNot { it == '\n' || it == '\r' || it == ' ' || it == '\t' }
        if (cleaned.isEmpty()) return ByteArray(0)
        require(cleaned.length % 4 == 0) { "Invalid Base64 length" }
        val padding = when {
            cleaned.endsWith("==") -> 2
            cleaned.endsWith("=") -> 1
            else -> 0
        }
        val outLen = (cleaned.length / 4) * 3 - padding
        val out = ByteArray(outLen)
        var inIdx = 0
        var outIdx = 0
        while (inIdx < cleaned.length) {
            val c0 = decodeChar(cleaned[inIdx])
            val c1 = decodeChar(cleaned[inIdx + 1])
            val c2Char = cleaned[inIdx + 2]
            val c3Char = cleaned[inIdx + 3]
            val c2 = if (c2Char == '=') 0 else decodeChar(c2Char)
            val c3 = if (c3Char == '=') 0 else decodeChar(c3Char)
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            if (outIdx < outLen) out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
            if (outIdx < outLen) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
            if (outIdx < outLen) out[outIdx++] = (triple and 0xFF).toByte()
            inIdx += 4
        }
        return out
    }

    private fun decodeChar(ch: Char): Int {
        val code = ch.code
        require(code in 0..127 && B64_DECODE[code] >= 0) { "Invalid Base64 character" }
        return B64_DECODE[code]
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = CharArray(digest.size * 2)
        val chars = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            hex[i * 2] = chars[v ushr 4]
            hex[i * 2 + 1] = chars[v and 0x0F]
        }
        return String(hex)
    }

    fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16_384)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        val digest = md.digest()
        val chars = "0123456789abcdef"
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            out[i * 2] = chars[v ushr 4]
            out[i * 2 + 1] = chars[v and 0x0F]
        }
        return String(out)
    }

    fun inspectTerrariaHeader(bytes: ByteArray): TerrariaHeaderInfo {
        if (bytes.isEmpty()) {
            return TerrariaHeaderInfo(0L, null, false, "File is empty")
        }
        if (bytes.size < 12) {
            return TerrariaHeaderInfo(
                rawSizeBytes = bytes.size.toLong(),
                fileFormatVersion = null,
                magicMatchesReLogic = false,
                summary = "File too short (${bytes.size} B) — imported as raw binary backup"
            )
        }
        val version = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val magicString = String(bytes, 4, 7, Charsets.US_ASCII)
        val matchesMagic = magicString == "relogic"
        val summary = if (matchesMagic) {
            "Terraria Re-Logic header verified (format v$version)"
        } else {
            "Non-standard header (first int=$version) — stored with SHA-256 verification"
        }
        return TerrariaHeaderInfo(
            rawSizeBytes = bytes.size.toLong(),
            fileFormatVersion = version,
            magicMatchesReLogic = matchesMagic,
            summary = summary
        )
    }

    fun compressGzip(rawBytes: ByteArray): ByteArray {
        require(rawBytes.isNotEmpty()) { "World file is empty" }
        require(rawBytes.size.toLong() <= MAX_RAW_WORLD_BYTES) {
            "World exceeds maximum 100 MB safety limit"
        }
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gzip ->
            gzip.write(rawBytes)
        }
        return out.toByteArray()
    }

    fun decompressGzip(compressedBytes: ByteArray): ByteArray {
        require(compressedBytes.isNotEmpty()) { "Compressed payload is empty" }
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(compressedBytes)).use { gzip ->
            val buf = ByteArray(16_384)
            var total = 0L
            while (true) {
                val read = gzip.read(buf)
                if (read <= 0) break
                total += read
                require(total <= MAX_RAW_WORLD_BYTES) {
                    "Decompressed world exceeds maximum 100 MB safety limit"
                }
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray()
    }

    fun prepareWorldBundle(
        rawBytes: ByteArray,
        chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES
    ): PreparedWorldBundle {
        require(rawBytes.isNotEmpty()) { "World file cannot be empty" }
        require(chunkSizeBytes in 1..600_000) { "Chunk size must be between 1 and 600,000 bytes" }
        val compressed = compressGzip(rawBytes)
        val chunkCount = (compressed.size + chunkSizeBytes - 1) / chunkSizeBytes
        require(chunkCount in 1..MAX_CHUNKS) {
            "World requires $chunkCount chunks, exceeding limit of $MAX_CHUNKS (use a smaller world)."
        }
        return PreparedWorldBundle(
            compressedBytes = compressed,
            rawSizeBytes = rawBytes.size.toLong(),
            compressedSizeBytes = compressed.size.toLong(),
            rawSha256 = sha256Hex(rawBytes),
            compressedSha256 = sha256Hex(compressed),
            chunkSizeBytes = chunkSizeBytes,
            chunkCount = chunkCount
        )
    }

    fun sliceChunk(
        compressedBytes: ByteArray,
        index: Int,
        chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES
    ): PreparedChunk {
        val start = index * chunkSizeBytes
        require(start in 0 until compressedBytes.size) { "Chunk index $index out of range" }
        val end = minOf(start + chunkSizeBytes, compressedBytes.size)
        val slice = compressedBytes.copyOfRange(start, end)
        val encoded = encodeBase64(slice)
        return PreparedChunk(
            index = index,
            byteLength = slice.size,
            base64Payload = encoded,
            sha256 = sha256Hex(slice)
        )
    }

    fun decodeAndVerifyChunk(base64Payload: String, expectedSha256: String): ByteArray {
        val bytes = decodeBase64(base64Payload)
        val actual = sha256Hex(bytes)
        require(actual.equals(expectedSha256, ignoreCase = true)) {
            "Chunk SHA-256 mismatch (expected ${expectedSha256.take(8)}, got ${actual.take(8)})"
        }
        return bytes
    }

    fun reassembleAndVerify(
        chunks: List<Pair<Int, ByteArray>>,
        expectedCompressedSha256: String,
        expectedRawSha256: String
    ): ByteArray {
        val sorted = chunks.sortedBy { it.first }
        for (i in sorted.indices) {
            require(sorted[i].first == i) { "Missing chunk index $i during reassembly" }
        }
        val combinedOut = ByteArrayOutputStream()
        for ((_, slice) in sorted) {
            combinedOut.write(slice)
        }
        val compressed = combinedOut.toByteArray()
        val actualCompressedHash = sha256Hex(compressed)
        require(actualCompressedHash.equals(expectedCompressedSha256, ignoreCase = true)) {
            "Compressed archive SHA-256 mismatch"
        }
        val raw = decompressGzip(compressed)
        val actualRawHash = sha256Hex(raw)
        require(actualRawHash.equals(expectedRawSha256, ignoreCase = true)) {
            "World file SHA-256 mismatch after decompression"
        }
        return raw
    }

    fun writeAtomic(targetFile: File, bytes: ByteArray) {
        targetFile.parentFile?.mkdirs()
        val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.fd.sync()
        }
        finalizeAtomicTmp(tmp, targetFile)
    }

    fun copyFileAtomic(sourceFile: File, targetFile: File) {
        targetFile.parentFile?.mkdirs()
        val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp")
        FileInputStream(sourceFile).use { input ->
            FileOutputStream(tmp).use { fos ->
                input.copyTo(fos, bufferSize = 16_384)
                fos.fd.sync()
            }
        }
        finalizeAtomicTmp(tmp, targetFile)
    }

    private fun finalizeAtomicTmp(tmp: File, targetFile: File) {
        if (targetFile.exists() && !targetFile.delete()) {
            tmp.copyTo(targetFile, overwrite = true)
            tmp.delete()
        } else if (!tmp.renameTo(targetFile)) {
            tmp.copyTo(targetFile, overwrite = true)
            tmp.delete()
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.2f MB", mb)
    }

    fun shortHash(hash: String?): String {
        if (hash.isNullOrBlank()) return "—"
        return hash.take(8)
    }
}


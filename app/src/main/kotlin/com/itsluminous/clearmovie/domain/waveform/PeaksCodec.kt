package com.itsluminous.clearmovie.domain.waveform

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The waveform cache's file (cm-audio-waveform): a magic number and version,
 * the [SourceId] of the file the levels were read from (so a cache entry
 * whose file is gone or changed can be found and removed), the bucket
 * length, and the levels. Reading checks every field and gives null for
 * anything else, so a damaged or foreign file is never trusted.
 */
object PeaksCodec {
    private const val MAGIC = 0x434D5756 // "CMWV"
    private const val VERSION = 1
    const val MAX_ID_CHARS = 4096

    fun write(
        out: OutputStream,
        id: SourceId,
        peaks: Peaks,
    ) {
        val d = DataOutputStream(out)
        d.writeInt(MAGIC)
        d.writeInt(VERSION)
        d.writeUTF(id.location.take(MAX_ID_CHARS))
        d.writeLong(id.sizeBytes)
        d.writeLong(id.modifiedMs)
        d.writeInt(peaks.bucketUs)
        val bytes = peaks.bytes()
        d.writeInt(bytes.size)
        d.write(bytes)
        d.flush()
    }

    /** The source and levels in [input], or null when it is not a whole, valid cache file. */
    fun read(input: InputStream): Pair<SourceId, Peaks>? =
        try {
            val d = DataInputStream(input)
            if (d.readInt() != MAGIC || d.readInt() != VERSION) {
                null
            } else {
                val location = d.readUTF()
                val size = d.readLong()
                val modified = d.readLong()
                val bucketUs = d.readInt()
                val count = d.readInt()
                if (location.isEmpty() || location.length > MAX_ID_CHARS ||
                    bucketUs !in Peaks.MIN_BUCKET_US..Peaks.MAX_BUCKET_US ||
                    count !in 1..Peaks.MAX_BUCKETS
                ) {
                    null
                } else {
                    val bytes = ByteArray(count)
                    d.readFully(bytes)
                    // Nothing may follow the levels.
                    if (d.read() != -1) null else SourceId(location, size, modified) to Peaks(bucketUs, bytes)
                }
            }
        } catch (e: IOException) {
            null
        }

    /** Only the source of a cache file, for the clean-up, without reading its levels. */
    fun readSource(input: InputStream): SourceId? =
        try {
            val d = DataInputStream(input)
            if (d.readInt() != MAGIC || d.readInt() != VERSION) {
                null
            } else {
                val location = d.readUTF()
                if (location.isEmpty() || location.length > MAX_ID_CHARS) null else SourceId(location, d.readLong(), d.readLong())
            }
        } catch (e: IOException) {
            null
        }
}

/**
 * Which file a waveform was read from: its [location] (a `content://` link
 * or a file's path), size and last change. A file changed in place has a new
 * size or time, so its old levels are never shown for it.
 */
data class SourceId(
    val location: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
) {
    /** The cache file's name: a hash of all three, so nothing about the file shows in the name. */
    fun cacheName(): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val hash = digest.digest("$location\u0000$sizeBytes\u0000$modifiedMs".toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) } + ".wave"
    }
}

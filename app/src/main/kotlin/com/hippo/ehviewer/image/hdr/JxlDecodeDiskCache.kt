package com.hippo.ehviewer.image.hdr

import android.util.Log
import com.hippo.ehviewer.image.ImageSource
import com.hippo.ehviewer.image.PathSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okio.Path
import splitties.init.appCtx
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * On-device disk cache for decoded JXL SDR pixels (Android 9 TV build).
 *
 * The bundled Rust JXL decoder is CPU-heavy on TV boxes. Once a page has been
 * decoded we store its raw ARGB_8888-compatible BGRA bytes on disk so a later
 * visit (back-flip, reopening the reader, or a page whose RAM bitmap was evicted)
 * skips the native decode entirely — reading sequential bytes from flash is far
 * cheaper than soft-decoding JXL again.
 *
 * Only [PathSource] pages are cached: the key is derived from the extracted page
 * path, its file size and the requested decode edge, which are stable for stream
 * archives (WebDAV/SMB zip). RAM/ByteBuffer pages are skipped (no stable key).
 *
 * Memory: [load] allocates exactly one byte array of w*h*4 — the same allocation
 * a native decode would have produced — so this cache never raises peak heap.
 * Disk usage is capped at [DISK_QUOTA_BYTES] with oldest-first eviction.
 */
object JxlDecodeDiskCache {
    private const val TAG = "JxlDecodeCache"
    private const val MAGIC = 0x4A584C44 // "JXLD"
    private const val VERSION = 1
    private const val HEADER = 16
    private const val DISK_QUOTA_BYTES = 1536L * 1024 * 1024 // 1.5 GiB, LRU
    private val dir = File(appCtx.cacheDir, "jxl_decode_cache")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hex = "0123456789abcdef".toCharArray()

    data class Cached(val bytes: ByteArray, val w: Int, val h: Int)

    /** Stable key for on-disk page sources; null means "do not cache". */
    fun keyFor(src: ImageSource, edge: Int): String? {
        if (src !is PathSource) return null
        return keyFor(src.source, edge)
    }

    /** Path-based key, shared by the interactive decode and the background precache. */
    fun keyFor(source: Path, edge: Int): String? {
        val f = File(source.toString())
        if (!f.isFile) return null
        return sha256Hex("${f.absolutePath}|${f.length()}|$edge|$VERSION")
    }

    /** Cheap existence check so the precacher skips pages already on disk. */
    fun has(key: String): Boolean = File(dir, "$key.bin").isFile

    /** Read a cached decode. Returns null on miss or any corruption. */
    fun load(key: String): Cached? {
        val f = File(dir, "$key.bin")
        if (!f.isFile) return null
        return try {
            f.inputStream().use { ins ->
                val head = ByteArray(HEADER)
                var off = 0
                while (off < HEADER) {
                    val n = ins.read(head, off, HEADER - off)
                    if (n < 0) return null
                    off += n
                }
                val bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                if (bb.int != MAGIC || bb.int != VERSION) return null
                val w = bb.int
                val h = bb.int
                if (w <= 0 || h <= 0 || w > 16384 || h > 16384) return null
                val need = w.toLong() * h * 4L
                if (need > Int.MAX_VALUE || f.length() - HEADER.toLong() != need) return null
                val pixels = ByteArray(need.toInt())
                off = 0
                while (off < pixels.size) {
                    val n = ins.read(pixels, off, pixels.size - off)
                    if (n < 0) return null
                    off += n
                }
                Cached(pixels, w, h)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "load failed for $key", e)
            null
        }
    }

    /** Persist a decode off the reader's critical path; atomic tmp+rename. */
    fun saveAsync(key: String, bytes: ByteArray, w: Int, h: Int) {
        scope.launch { save(key, bytes, w, h) }
    }

    /**
     * Synchronous persist with atomic tmp+rename. Used by the background precacher
     * so a "completed" precache guarantees the cache file is on disk before its
     * slot is released — otherwise a fast flip could race the async writer and
     * soft-decode the same page twice.
     */
    fun save(key: String, bytes: ByteArray, w: Int, h: Int) {
        try {
            if (!dir.isDirectory && !dir.mkdirs()) return
            val header = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(MAGIC).putInt(VERSION).putInt(w).putInt(h).array()
            val tmp = File(dir, "$key.bin.tmp")
            tmp.outputStream().use { out ->
                out.write(header)
                out.write(bytes)
            }
            val dst = File(dir, "$key.bin")
            if (!tmp.renameTo(dst)) {
                tmp.delete()
                return
            }
            trim()
        } catch (e: Throwable) {
            Log.w(TAG, "save failed for $key", e)
        }
    }

    /** Oldest-first eviction down to 90% of the quota. */
    private fun trim() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".bin") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_QUOTA_BYTES) return
        val target = (DISK_QUOTA_BYTES * 0.9).toLong()
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= target) break
            total -= f.length()
            runCatching { f.delete() }
        }
    }

    private fun sha256Hex(s: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xff
            sb.append(hex[v ushr 4]).append(hex[v and 0x0f])
        }
        return sb.toString()
    }
}

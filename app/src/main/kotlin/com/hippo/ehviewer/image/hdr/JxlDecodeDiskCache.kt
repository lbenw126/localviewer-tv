package com.hippo.ehviewer.image.hdr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.hippo.ehviewer.image.ImageSource
import com.hippo.ehviewer.image.PathSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okio.Path
import splitties.init.appCtx
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * On-device disk cache for decoded JXL SDR pages (Android 9 TV build).
 *
 * v2 stores a compressed image (JPEG q95) instead of raw BGRA bytes. A 1920
 * long-edge page drops from ~10 MiB to ~0.4 MiB: the same quota holds ~25x more
 * pages, each disk read is far shorter, and a cache hit allocates only one
 * Bitmap (no 10 MiB byte[] + 10 MiB int[]). The CPU-heavy native JXL soft-decode
 * is still skipped on a hit — BitmapFactory decodes the small JPEG instead.
 *
 * Only [PathSource] pages are cached: the key is derived from the extracted page
 * path, its file size and the requested decode edge, which are stable for stream
 * archives (WebDAV/SMB zip). RAM/ByteBuffer pages are skipped (no stable key).
 *
 * Disk usage is capped at [DISK_QUOTA_BYTES] with oldest-first eviction. All
 * readers/writers are defensive so a corrupt cache can never break page display.
 */
object JxlDecodeDiskCache {
    private const val TAG = "JxlDecodeCache"
    private const val MAGIC = 0x4A584C44 // "JXLD"
    private const val VERSION = 2
    private const val HEADER = 16
    private const val JPEG_QUALITY = 95
    private const val DISK_QUOTA_BYTES = 1536L * 1024 * 1024 // 1.5 GiB, LRU
    // New directory so v1 raw-BGRA files never mix with v2 JPEG files; the OS
    // cache cleaner will reclaim the abandoned v1 directory in due course.
    private val dir = File(appCtx.cacheDir, "jxl_decode_cache_v2")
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

    /** Read a cached JPEG. Returns null on miss or any corruption. */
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
                val remaining = f.length() - HEADER.toLong()
                if (remaining <= 0 || remaining > 24L * 1024 * 1024) return null
                val bytes = ByteArray(remaining.toInt())
                off = 0
                while (off < bytes.size) {
                    val n = ins.read(bytes, off, bytes.size - off)
                    if (n < 0) return null
                    off += n
                }
                if (!looksLikeJpeg(bytes)) return null
                Cached(bytes, w, h)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "load failed for $key", e)
            null
        }
    }

    /** JPEG SOI/EOI sanity so a truncated payload never reaches BitmapFactory. */
    private fun looksLikeJpeg(b: ByteArray): Boolean {
        if (b.size < 64) return false
        if ((b[0].toInt() and 0xFF) != 0xFF || (b[1].toInt() and 0xFF) != 0xD8) return false
        return (b[b.size - 2].toInt() and 0xFF) == 0xFF &&
            (b[b.size - 1].toInt() and 0xFF) == 0xD9
    }

    /** Decode a cached JPEG payload into a display Bitmap. */
    fun bitmapFromCached(cached: Cached): Bitmap? = try {
        BitmapFactory.decodeByteArray(cached.bytes, 0, cached.bytes.size)
    } catch (e: Throwable) {
        Log.w(TAG, "cached jpeg decode failed", e)
        null
    }

    /** BGRA -> Bitmap -> JPEG, persisted off the caller's thread. */
    fun saveAsync(key: String, bgra: ByteArray, w: Int, h: Int) {
        scope.launch {
            val bitmap = bitmapFromBgra(bgra, w, h) ?: return@launch
            saveBitmap(key, bitmap)
        }
    }

    /** Persist an already-built Bitmap without rebuilding it (async). */
    fun saveBitmapAsync(key: String, bitmap: Bitmap) {
        scope.launch { saveBitmap(key, bitmap) }
    }

    /** Synchronous BGRA -> JPEG persist, used by the background precacher. */
    fun save(key: String, bgra: ByteArray, w: Int, h: Int) {
        val bitmap = bitmapFromBgra(bgra, w, h) ?: return
        saveBitmap(key, bitmap)
    }

    /** BGRA ([B,G,R,A], little-endian 0xAARRGGBB) -> ARGB_8888 Bitmap. */
    private fun bitmapFromBgra(bgra: ByteArray, w: Int, h: Int): Bitmap? {
        if (bgra.size < w.toLong() * h * 4L) return null
        return try {
            val pixels = IntArray(w * h)
            ByteBuffer.wrap(bgra).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                it.setPixels(pixels, 0, w, 0, 0, w, h)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "bitmap build failed", e)
            null
        }
    }

    /**
     * Synchronous persist with atomic tmp+rename. JPEG is tiny and fast; a hit
     * only needs BitmapFactory, so no native JXL soft-decode and no int[] on the
     * interactive path.
     */
    fun saveBitmap(key: String, bitmap: Bitmap) {
        try {
            val payload = ByteArrayOutputStream().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) return
                out.toByteArray()
            }
            if (payload.isEmpty()) return
            if (!dir.isDirectory && !dir.mkdirs()) return
            val header = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(MAGIC).putInt(VERSION).putInt(bitmap.width).putInt(bitmap.height).array()
            val tmp = File(dir, "$key.bin.tmp")
            tmp.outputStream().use { out ->
                out.write(header)
                out.write(payload)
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

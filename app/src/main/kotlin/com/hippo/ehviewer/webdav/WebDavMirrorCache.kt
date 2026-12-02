package com.hippo.ehviewer.webdav

import com.ehviewer.core.database.model.WebDavSourceEntity
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.library.RemoteFileStat
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/**
 * Whole-file disk mirror for WebDAV stream-opened archives (ZIP/CBZ), so libarchive
 * sees a local file instead of paying one HTTP Range GET per miss.
 *
 * Why: CloudDrive2 exposes the remote zip as a FUSE mount — kernel page cache +
 * sequential readahead, zero per-seek network round trips. An HTTP Range source pays
 * a fresh 206 GET for every EOCD / central-directory / member-header jump. Mirroring
 * the whole archive sequentially in the background turns those random remote seeks
 * into local `RandomAccessFile` seeks; after a few pages the reader is reading entirely
 * from disk, which is what makes continuous page turns fast.
 *
 * Design constraints (TV):
 * - **No extra RAM**: only a 256 KiB copy buffer; no in-memory block LRU. The mirror
 *   lives entirely on disk. `readAt` copies straight from [RandomAccessFile] into the
 *   caller's buffer.
 * - **Non-blocking first open**: [MirroredArchiveByteSource.readAt] never waits for the
 *   download. Bytes already mirrored are read locally; the rest fall back to the
 *   underlying Range source, so the first page appears while the mirror fills.
 * - **Bounded disk**: [MAX_BYTES] total, LRU-evicted by file mtime. The currently open
 *   mirror is pinned and never evicted mid-read.
 * - **Freshness**: cache key = sha256(sourceId + path + remote size + last-modified).
 *   A remote rewrite (size or mtime change) gets a new key; the old mirror ages out.
 */
object WebDavMirrorCache {
    private const val TAG = "WebDavMirror"
    private const val SUBDIR = "webdav_mirror"

    /** Hard cap; can be lowered by [Settings.webDavMirrorQuotaMb]. */
    private const val MAX_BYTES = 2L * 1024L * 1024L * 1024L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val root: File by lazy(LazyThreadSafetyMode.PUBLICATION) {
        File(appCtx.applicationInfo.dataDir, "cache/$SUBDIR")
    }

    /** mirrorKey -> live entry. One mirror per archive, single-flight download. */
    private val entries = ConcurrentHashMap<String, MirrorEntry>()

    /** mirrorKeys currently in use by an open reader — never evict these. */
    private val pinned = ConcurrentHashMap.newKeySet<String>()

    fun cacheKey(source: WebDavSourceEntity, remote: String, stat: RemoteFileStat?): String =
        sha256("${source.id}|$remote|${stat?.size ?: -1L}|${stat?.mtimeMs ?: -1L}")

    /**
     * Acquire (or start) the mirror for [key]. Returns null when mirroring is disabled,
     * the remote is too small to bother, or the size is unknown.
     */
    fun acquire(
        key: String,
        source: WebDavSourceEntity,
        password: String,
        remote: String,
        stat: RemoteFileStat?,
    ): MirrorEntry? {
        if (!Settings.webDavZipMirror.value) return null
        val size = stat?.size ?: return null
        if (size < Settings.webDavMirrorMinSizeMb.value * 1024L * 1024L) return null
        val file = File(root, "$key.bin")
        val entry = entries.getOrPut(key) { MirrorEntry(key, file, source, password, remote, size) }
        pinned.add(key)
        return entry
    }

    fun release(key: String) {
        pinned.remove(key)
    }

    /** Delete mirrors by oldest-mtime until within quota. Never touches pinned entries. */
    fun trim() {
        scope.launch {
            try {
                val capBytes = Settings.webDavMirrorQuotaMb.value
                    .coerceIn(256, 8192).toLong() * 1024L * 1024L
                val cap = minOf(capBytes, MAX_BYTES)
                val files = root.listFiles() ?: return@launch
                var total = files.sumOf { it.length() }
                if (total <= cap) return@launch
                val candidates = files
                    .filter { it.isFile && it.name.endsWith(".bin") }
                    .filterNot { f -> f.name.removeSuffix(".bin") in pinned }
                    .sortedBy { it.lastModified() }
                for (f in candidates) {
                    if (total <= cap) break
                    val len = f.length()
                    if (f.delete()) {
                        total -= len
                        entries.remove(f.name.removeSuffix(".bin"))
                    }
                }
            } catch (e: Throwable) {
                logcat(TAG, e)
            }
        }
    }

    private fun sha256(s: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append("%02x".format(b.toInt() and 0xFF))
        return sb.toString()
    }

    /**
     * One archive's on-disk mirror. The download runs on a single coroutine; [readAt]
     * may be called concurrently from the native archive thread.
     */
    class MirrorEntry internal constructor(
        val key: String,
        private val file: File,
        private val source: WebDavSourceEntity,
        private val password: String,
        private val remote: String,
        val size: Long,
    ) : Closeable {
        /** Highest byte offset (exclusive) fully written to disk. */
        private val mirroredUpTo = AtomicLong(0L)
        private val complete = AtomicBoolean(false)
        private val closed = AtomicBoolean(false)
        private var job: Job? = null
        private val fileLock = Any()

        init {
            file.parentFile?.mkdirs()
            if (file.isFile && file.length() == size && size > 0L) {
                mirroredUpTo.set(size)
                complete.set(true)
            } else {
                // Stale/partial mirror from a previous session: restart from scratch.
                // (Resume is possible but the remote may have changed underneath; the
                // key already encodes size+mtime, so a same-key partial is safe to resume.)
                val existing = if (file.isFile) file.length() else 0L
                if (existing in 1 until size) mirroredUpTo.set(existing)
                start()
            }
        }

        private fun start() {
            job = scope.launch {
                try {
                    val append = mirroredUpTo.get() > 0L && mirroredUpTo.get() < size
                    WebDavClient.downloadMirrored(
                        source = source,
                        password = password,
                        relativeFilePath = remote,
                        file = file,
                        startOffset = if (append) mirroredUpTo.get() else 0L,
                        onProgress = { written -> mirroredUpTo.set(written) },
                    )
                    complete.set(true)
                    if (!closed.get()) trim()
                } catch (e: CancellationException) {
                    // reader closed / app stopped — leave the partial for next resume
                } catch (e: Throwable) {
                    logcat(TAG, e)
                }
            }
        }

        /**
         * Read from the local mirror. Returns bytes copied, or -1 when nothing is
         * available yet at [offset] (caller then falls back to a Range GET).
         * Never blocks on the download.
         */
        fun readAt(offset: Long, buf: ByteArray, off: Int, len: Int): Int {
            if (len <= 0) return 0
            if (closed.get()) return -1
            val available = mirroredUpTo.get()
            if (offset >= available) return -1
            val want = minOf(len.toLong(), available - offset, size - offset).toInt()
            if (want <= 0) return -1
            return synchronized(fileLock) {
                try {
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(offset)
                        var total = 0
                        while (total < want && !closed.get()) {
                            val n = raf.read(buf, off + total, want - total)
                            if (n <= 0) break
                            total += n
                        }
                        if (total > 0) total else -1
                    }
                } catch (e: Throwable) {
                    -1
                }
            }
        }

        val isComplete: Boolean get() = complete.get()

        override fun close() {
            // Do not cancel the download here: the mirror is a shared cache and another
            // reader (or the next open of the same archive) can still use it. Dropping the
            // pin just allows LRU eviction once quota pressure appears.
            closed.set(true)
            WebDavMirrorCache.release(key)
        }
    }
}

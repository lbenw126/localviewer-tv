package com.hippo.ehviewer.webdav

import com.ehviewer.core.database.model.WebDavSourceEntity
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.library.RemoteFileStat
import com.hippo.ehviewer.library.RemoteRangeNotSupportedException
import com.hippo.ehviewer.util.ReadTrace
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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
 * Download order (v1.0.9): the ZIP central directory lives at the **tail**, so a plain
 * head-to-tail mirror forces the first directory read over the network. We instead fetch
 * in parallel ranges: the tail chunk (EOCD + CD) and head chunk (first pages) first, then
 * the middle split into N ranges. A small monotonic range table tracks which bytes are
 * local; [readAt] serves any covered range from disk and falls back to a Range GET for
 * the rest, so the first open never blocks and directory/page reads hit disk early.
 * If the server refuses Range we fall back to a single sequential GET (legacy behaviour).
 *
 * Design constraints (TV):
 * - **No extra RAM**: only 256 KiB copy buffers (one per parallel range); no in-memory
 *   block LRU. The mirror lives entirely on disk. `readAt` copies straight from
 *   [RandomAccessFile] into the caller's buffer.
 * - **Non-blocking first open**: [MirroredArchiveByteSource.readAt] never waits for the
 *   download. Already-downloaded ranges are read locally; the rest fall back to the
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
     * One archive's on-disk mirror. Ranges download in parallel on [scope]; [readAt]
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
        /**
         * Downloaded byte ranges, as (start inclusive, end exclusive) pairs sorted by
         * start. Written by the download coroutine(s), read by [readAt]. A
         * `CopyOnWriteArrayList` keeps [readAt] lock-free and consistent during updates.
         */
        private val ranges = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Long>>()
        private val rangeLock = Any()
        private val complete = AtomicBoolean(false)
        private val closed = AtomicBoolean(false)
        private var job: Job? = null
        private val fileLock = Any()
        private val mirrorBegun = ReadTrace.now()

        init {
            file.parentFile?.mkdirs()
            if (file.isFile && file.length() == size && size > 0L) {
                ranges.add(0L to size)
                complete.set(true)
                ReadTrace.e("MIRROR", "REUSE local complete size=$size")
            } else {
                ReadTrace.e("MIRROR", "START size=$size key=${key.take(8)}")
                // Partial mirror from a previous session: ranges aren't persisted, so we
                // can't know which bytes are valid after a segmented/parallel write. Start
                // over — the key already encodes size+mtime, so a rewritten remote gets a
                // different key and the stale file ages out via quota.
                start()
            }
        }

        /** Add/merge a freshly downloaded contiguous range and keep it sorted. */
        private fun markRange(start: Long, end: Long) {
            if (end <= start) return
            synchronized(rangeLock) {
                // Merge adjacent/overlapping ranges so the table stays tiny (typically 2–8).
                val merged = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Long>>()
                merged.addAll(ranges)
                merged.add(start to end)
                merged.sortWith(compareBy { it.first })
                val compact = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Long>>()
                for ((s, e) in merged) {
                    val last = compact.lastOrNull()
                    if (last != null && s <= last.second) {
                        compact[compact.size - 1] = last.first to maxOf(last.second, e)
                    } else {
                        compact.add(s to e)
                    }
                }
                ranges.clear()
                ranges.addAll(compact)
            }
        }

        private suspend fun downloadRange(start: Long, endExclusive: Long) {
            val last = endExclusive - 1L
            val begun = ReadTrace.now()
            ReadTrace.e("MIRROR_DL", "begin $start-$endExclusive (${(endExclusive - start) / 1024}K)")
            WebDavClient.downloadMirroredRange(
                source = source,
                password = password,
                relativeFilePath = remote,
                file = file,
                startOffset = start,
                endOffset = last,
                onWritten = { written -> markRange(start, written + 1L) },
            )
            markRange(start, endExclusive)
            ReadTrace.e("MIRROR_DL", "done  $start-$endExclusive ms=${ReadTrace.now() - begun}")
        }

        private fun start() {
            job = scope.launch {
                try {
                    // Ensure the file is at least `size` bytes so sparse writes at tail/CD
                    // offsets are valid; the final sequential GET (if fallback) sets exact length.
                    if (!file.isFile || file.length() < size) {
                        RandomAccessFile(file, "rw").use { it.setLength(size) }
                    }
                    var rangeRefused = false
                    try {
                        downloadSegmented()
                    } catch (e: RemoteRangeNotSupportedException) {
                        // Server ignores Range → fall back to one sustained sequential GET.
                        logcat(TAG) { "Range unsupported, falling back to sequential mirror" }
                        rangeRefused = true
                    }
                    if (rangeRefused) {
                        ranges.clear()
                        WebDavClient.downloadMirrored(
                            source = source,
                            password = password,
                            relativeFilePath = remote,
                            file = file,
                            startOffset = 0L,
                            onProgress = { written -> markRange(0L, written) },
                        )
                        markRange(0L, size)
                    }
                    complete.set(true)
                    ReadTrace.e("MIRROR", "ALL complete size=$size ms=${ReadTrace.now() - mirrorBegun}")
                    if (!closed.get()) trim()
                } catch (e: CancellationException) {
                    // reader closed / app stopped — leave partial ranges for next session
                } catch (e: Throwable) {
                    logcat(TAG, e)
                }
            }
        }

        /**
         * Fetch the ZIP tail (EOCD + central directory) first so the first directory
         * read hits disk, then stream the body in small consecutive blocks starting
         * at byte 0. Page turns are strictly sequential and ZIP members are laid out
         * in the same order, so a contiguous mirrored front from the head means each
         * page is already local right before the reader reaches it. The old strategy
         * (a few large middle slices scattered across the file) left holes that forced
         * foreground Range GETs. Downloads run through the 2-permit [WebDavClient]
         * mirror gate (FIFO), so only two small blocks are ever in flight — no burst
         * of concurrent GETs that could starve foreground page reads.
         */
        private suspend fun downloadSegmented() = coroutineScope {
            val chunk = when {
                size < 512L * 1024L -> size
                size < 8L * 1024L * 1024L -> 256L * 1024L
                else -> 1024L * 1024L
            }
            // Tail chunk holds EOCD (last 64 KiB) + central directory; make it generous.
            val tailStart = maxOf(0L, size - maxOf(chunk * 2L, 128L * 1024L))
            val jobs = ArrayList<Deferred<Unit>>()
            // Tail (EOCD + central directory) — highest priority for first directory read.
            if (tailStart < size) jobs += async { downloadRange(tailStart, size) }
            // Body: fixed small blocks in file order from the head upward. Keeping the
            // ranges contiguous matches sequential reading and advances the local
            // watermark steadily instead of scattering large parallel slices.
            val block = 4L * 1024L * 1024L
            var s = 0L
            while (s < tailStart) {
                val e = minOf(s + block, tailStart)
                jobs += async { downloadRange(s, e) }
                s = e
            }
            jobs.awaitAll()
        }

        /**
         * Read from the local mirror. Returns bytes copied, or -1 when [offset] is not
         * in any downloaded range yet (caller then falls back to a Range GET).
         * Never blocks on the download.
         */
        fun readAt(offset: Long, buf: ByteArray, off: Int, len: Int): Int {
            if (len <= 0) return 0
            if (closed.get()) return -1
            if (offset >= size) return -1
            // Longest readable span starting at offset, bounded to one downloaded range.
            var want = 0L
            for ((s, e) in ranges) {
                if (offset in s until e) {
                    want = minOf(len.toLong(), e - offset, size - offset)
                    break
                }
            }
            if (want <= 0L) return -1
            return synchronized(fileLock) {
                try {
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(offset)
                        var total = 0L
                        val target = want.toInt()
                        while (total < target && !closed.get()) {
                            val n = raf.read(buf, off + total.toInt(), target - total.toInt())
                            if (n <= 0) break
                            total += n
                        }
                        if (total > 0) total.toInt() else -1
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

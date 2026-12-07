package com.hippo.ehviewer.library

import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.util.ReadTrace
import com.hippo.ehviewer.webdav.WebDavMirrorCache
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wraps a remote [ArchiveByteSource] with a whole-file disk mirror.
 *
 * Reads that fall inside the already-mirrored prefix come from the local file
 * (a cheap `RandomAccessFile.seek + read`, no HTTP RTT). Reads ahead of the mirror
 * watermark fall back to the underlying Range source, so the very first open is
 * never blocked waiting for the download — pages appear as the mirror fills.
 *
 * The [mirrorProvider] is invoked lazily on the first [readAt] (an IO/archive
 * thread), because it may issue a remote stat. Construction stays main-thread safe.
 *
 * Used for WebDAV stream-opened ZIP/CBZ. There is deliberately **no in-memory
 * block LRU** here: the mirror is the cache, and it lives on disk, so TV RAM
 * pressure is unchanged.
 */
class MirroredArchiveByteSource(
    private val inner: ArchiveByteSource,
    private val mirrorProvider: () -> WebDavMirrorCache.MirrorEntry?,
) : ArchiveByteSource {
    private val closed = AtomicBoolean(false)

    /** Lazy so the remote stat inside [mirrorProvider] never runs on the main thread. */
    private val mirror: WebDavMirrorCache.MirrorEntry? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        try {
            mirrorProvider()
        } catch (e: Throwable) {
            logcat("WebDavMirror", e)
            null
        }
    }

    override val size: Long get() = inner.size

    override val isRandomAccess: Boolean get() = true

    override fun readAt(offset: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (len <= 0) return 0
        if (closed.get()) return -1
        val fileSize = size
        if (offset >= fileSize) return 0
        val toRead = minOf(len.toLong(), fileSize - offset).toInt()

        // 1) Local mirror first — zero network.
        var total = 0
        mirror?.let { m ->
            val local = m.readAt(offset, buf, off, toRead)
            if (local > 0) total = local
        }

        // 2) Anything not yet mirrored → remote Range GET (never blocks on download).
        if (total < toRead) {
            val miss = toRead - total
            val remoteStart = ReadTrace.now()
            val remote = try {
                inner.readAt(offset + total, buf, off + total, miss)
            } catch (e: IOException) {
                if (closed.get()) -1 else throw e
            }
            // A mirror miss that had to hit the network is the slow path — log it.
            ReadTrace.e("MIRROR", "MISS off=$offset miss=${miss}B local=${total}B netMs=${ReadTrace.now() - remoteStart} remote=$remote")
            if (remote > 0) total += remote
            else if (total == 0 && remote < 0) return -1
        }
        return total
    }

    override fun warm(offset: Long, length: Int) = inner.warm(offset, length)

    override fun dropQueuedReads() = inner.dropQueuedReads()

    override fun requestReconnect() = inner.requestReconnect()

    override fun noteSeek(untilEpochMs: Long) = inner.noteSeek(untilEpochMs)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        mirror?.close()
        inner.close()
    }
}

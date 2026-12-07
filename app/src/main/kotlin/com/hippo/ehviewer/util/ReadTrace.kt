package com.hippo.ehviewer.util

import android.os.SystemClock
import com.ehviewer.core.util.logcat
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Lightweight, always-on timing trace for WebDAV archive page-open diagnosis.
 *
 * Writes one append-only line per event to `externalFilesDir/crash/read-trace.log`,
 * which is automatically included by the Settings → Advanced → "Dump log" export
 * (dumplog() zips every file in the crash dir together with logcat). This is the
 * 1.1.5 diagnostic build only; it records WHERE the time goes on a slow page turn:
 *
 *  - PAGE_REQ / PAGE_READY: end-to-end cost of one page (request → ready on disk)
 *  - DECODE / JXL_WARM: soft-decode cost vs disk-cache hit
 *  - RANGE: each foreground HTTP Range GET, split into gate-wait vs network time
 *  - MIRROR: local disk-hit vs remote fallback at the byte-source layer
 *  - MIRROR_DL: background mirror segment completion (bytes + elapsed)
 *  - MIRROR_PROGRESS: periodic mirrored-byte watermark
 *
 * Design constraints: no extra RAM beyond a few counters, bounded disk (2 MB,
 * keep the newest tail), thread-safe append, and no throwing into the hot path.
 */
object ReadTrace {
    private const val FILE_NAME = "read-trace.log"
    private const val MAX_BYTES = 2L * 1024 * 1024
    private const val KEEP_BYTES = 1536L * 1024
    private val lock = Any()
    private val bootMs = SystemClock.elapsedRealtime()
    private var seq = 0L
    private var resolved: File? = null
    private var disabled = false

    private fun target(): File? {
        if (disabled) return null
        resolved?.let { return it }
        return runCatching {
            val dir = AppConfig.externalCrashDir ?: run { disabled = true; return null }
            val f = File(dir, FILE_NAME)
            if (!f.exists()) f.createNewFile()
            resolved = f
            f
        }.getOrElse {
            disabled = true
            logcat("ReadTrace", it)
            null
        }
    }

    /** Append one line: `000123 +12345ms [tag] message`. Never throws. */
    fun e(tag: String, message: String) {
        val f = target() ?: return
        val n: Long
        val t: Long
        synchronized(lock) {
            n = ++seq
            t = SystemClock.elapsedRealtime() - bootMs
        }
        val line = String.format(Locale.US, "%06d +%8dms [%s] %s\n", n, t, tag, message)
        synchronized(lock) {
            runCatching {
                RandomAccessFile(f, "rw").use { raf ->
                    var len = raf.length()
                    if (len > MAX_BYTES) {
                        val skip = len - KEEP_BYTES
                        raf.seek(skip)
                        val buf = ByteArray(KEEP_BYTES.toInt())
                        var got = 0
                        while (got < buf.size) {
                            val r = raf.read(buf, got, buf.size - got)
                            if (r <= 0) break
                            got += r
                        }
                        raf.setLength(0L)
                        raf.write(buf, 0, got)
                        len = got.toLong()
                    }
                    raf.seek(len)
                    raf.write(line.toByteArray(Charsets.UTF_8))
                }
            }.onFailure { logcat("ReadTrace", it) }
        }
    }

    /** Cheap monotonic now for callers that want to compute a delta themselves. */
    fun now(): Long = SystemClock.elapsedRealtime()

    /** Mark the start of a fresh reading session (archive opened / reader entered). */
    fun session(label: String) {
        e("SESSION", "=== $label ===")
    }
}

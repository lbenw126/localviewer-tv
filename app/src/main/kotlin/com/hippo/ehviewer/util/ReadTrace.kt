package com.hippo.ehviewer.util

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import com.ehviewer.core.util.logcat
import splitties.init.appCtx
import java.util.Locale

/**
 * Lightweight, always-on timing trace for WebDAV archive page-open diagnosis.
 *
 * Writes one append-only line per event to a **publicly readable** file at
 * `Download/localviewer-read-trace.log` via MediaStore (no storage permission
 * needed — the app owns its MediaStore rows). Reason for the move: the previous
 * location `Android/data/<pkg>/files/crash/` became unpullable via adb on
 * Android 11+, and the on-TV "Dump log" page was unusable on the user's TV.
 *
 * Tags:
 *  - PAGE_REQ / PAGE_READY: end-to-end cost of one page (request → ready on disk)
 *  - DECODE / JXL_WARM: soft-decode cost vs disk-cache hit
 *  - RANGE: each foreground HTTP Range GET, split into gate-wait vs network time
 *  - MIRROR: local disk-hit vs remote fallback at the byte-source layer
 *  - MIRROR_DL: background mirror segment completion (bytes + elapsed)
 *  - MIRROR_PROGRESS: periodic mirrored-byte watermark
 *
 * Design constraints: no extra RAM beyond a few counters, bounded disk (2 MB,
 * keep newest tail), thread-safe append, and no throwing into the hot path.
 */
object ReadTrace {
    /**
     * Master switch. Off by default in production builds: all e() calls become
     * no-ops (no MediaStore query, no file create, no write) so diagnosis costs
     * nothing on the user's TV. Flip to true + rebuild to record a trace again —
     * all instrumentation call sites stay in place for that purpose.
     */
    private const val ENABLED = false

    private const val FILE_NAME = "localviewer-read-trace.log"
    private const val MAX_BYTES = 2L * 1024 * 1024
    private val lock = Any()
    private val bootMs = SystemClock.elapsedRealtime()
    private var seq = 0L
    private var resolved: Uri? = null
    private var disabled = false

    /** Create-or-find our row in the public Downloads collection. */
    private fun target(): Uri? {
        if (disabled) return null
        resolved?.let { return it }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // minSdk is 28 but targetSdk is 37; every real device here is 10+.
            disabled = true
            logcat("ReadTrace", RuntimeException("MediaStore.Downloads unavailable < API 29"))
            return null
        }
        return runCatching {
            val resolver = appCtx.contentResolver
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            // Reuse an existing file with the same display name across app restarts.
            val projection = arrayOf(MediaStore.MediaColumns._ID)
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=?"
            resolver.query(collection, projection, selection, arrayOf(FILE_NAME), null)?.use { c ->
                if (c.moveToFirst()) {
                    val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    val uri = ContentUris.withAppendedId(collection, id)
                    resolved = uri
                    return uri
                }
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            val uri = resolver.insert(collection, values)
            resolved = uri
            uri
        }.getOrElse {
            disabled = true
            logcat("ReadTrace", it)
            null
        }
    }

    /** Periodically cap size: when over 2 MB, reopen in truncate mode once. */
    private fun overLimit(uri: Uri): Boolean = runCatching {
        appCtx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)) > MAX_BYTES
            } else {
                false
            }
        } ?: false
    }.getOrDefault(false)

    /** Append one line: `000123 +12345ms [tag] message`. Never throws. */
    fun e(tag: String, message: String) {
        if (!ENABLED) return
        val uri = target() ?: return
        val n: Long
        val t: Long
        synchronized(lock) {
            n = ++seq
            t = SystemClock.elapsedRealtime() - bootMs
        }
        val line = String.format(Locale.US, "%06d +%8dms [%s] %s\n", n, t, tag, message)
        // Check size only every 128 lines to keep the hot path light.
        val mode = if (n % 128L == 0L && overLimit(uri)) "wt" else "wa"
        runCatching {
            appCtx.contentResolver.openOutputStream(uri, mode)?.use { os ->
                os.write(line.toByteArray(Charsets.UTF_8))
                os.flush()
            }
        }.onFailure { logcat("ReadTrace", it) }
    }

    /** Cheap monotonic now for callers that want to compute a delta themselves. */
    fun now(): Long = SystemClock.elapsedRealtime()

    /** Mark the start of a fresh reading session (archive opened / reader entered). */
    fun session(label: String) {
        e("SESSION", "=== $label ===")
    }
}

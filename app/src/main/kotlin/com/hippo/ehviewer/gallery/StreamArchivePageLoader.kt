package com.hippo.ehviewer.gallery

import arrow.autoCloseScope
import com.ehviewer.core.model.GalleryInfo
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.Settings.archivePasswds
import com.hippo.ehviewer.image.ImageSource
import com.hippo.ehviewer.image.PathSource
import com.hippo.ehviewer.image.byteBufferSource
import com.hippo.ehviewer.image.hdr.HdrConvertCache
import com.hippo.ehviewer.image.hdr.LibDirectDecode
import com.hippo.ehviewer.jni.closeArchive
import com.hippo.ehviewer.jni.continueStreamTarIndex
import com.hippo.ehviewer.jni.extractToByteBuffer
import com.hippo.ehviewer.jni.getExtension
import com.hippo.ehviewer.jni.getStreamMemberLength
import com.hippo.ehviewer.jni.getStreamMemberMethod
import com.hippo.ehviewer.jni.getStreamMemberOffset
import com.hippo.ehviewer.jni.getStreamMemberUncSize
import com.hippo.ehviewer.jni.isStreamIndexComplete
import com.hippo.ehviewer.jni.isStreamTarIndex
import com.hippo.ehviewer.jni.loadStreamIndex
import com.hippo.ehviewer.jni.needPassword
import com.hippo.ehviewer.jni.openArchiveStream
import com.hippo.ehviewer.jni.providePassword
import com.hippo.ehviewer.jni.releaseByteBuffer
import com.hippo.ehviewer.library.ArchiveAccess
import com.hippo.ehviewer.library.ArchiveByteSource
import com.hippo.ehviewer.library.ArchiveCoverCache
import com.hippo.ehviewer.library.ArchiveStreamBridge
import com.hippo.ehviewer.library.ArchiveStreamPageCache
import com.hippo.ehviewer.smb.SmbArchiveByteSource
import com.hippo.ehviewer.util.FileUtils
import com.hippo.ehviewer.util.ReadTrace
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import moe.tarsin.kt.install
import okio.Path

/** How many opening pages the one-shot batch warmup pre-decodes to disk. */
const val OPENING_WARMUP_PAGES = 40

/** How many pages ahead of the read position the rolling warmup keeps cached. */
const val ROLLING_WARMUP_PAGES = 30

/**
 * Master switch for background JXL warmup (opening batch / rolling / per-page).
 * read-trace showed each warmup soft-decode holds the exclusive heavy-decode gate
 * for ~9s, starving foreground turns (gate wait 7-20s) even when the target page
 * was already cache-resident. Turning warmup off lets a foreground page own the
 * gate: cold pages still soft-decode once on demand, then hit the JPEG disk cache.
 */
const val JXL_WARMUP_ENABLED = false

/**
 * Stream-open a remote archive via [ArchiveByteSource] + libarchive seek/read.
 *
 * Local folder archives use mmap ([useArchivePageLoader]) and do **not** go through here.
 * SMB/WebDAV non-solid archives: range reads + **extracted page image cache** under
 * [ArchiveStreamPageCache] (the archive file itself is never fully downloaded).
 *
 * Prefetch / seek shape mirrors [useSmbFolderPageLoader]:
 * - Extract jobs run on [Dispatchers.IO] (never block the UI `request()` path)
 * - Native stream I/O is single-flight ([extractMutex]); jobs queue, not parallel-extract
 * - Interactive page (user seek) cancels far-away prefetch jobs so it reaches the mutex sooner
 * - UI waiters are registered so cancel/join races never leave a forever-spinner
 *
 * **TAR progressive index:** cold open lists the first image then continues header walk in
 * the background; [PageLoader.growTo] extends the seek bar as more members appear.
 * Jump only lands on already-listed pages (same constraint as solid lazy list).
 * ZIP still opens via full EOCD+CD (count known immediately).
 */
suspend inline fun <T> useStreamArchivePageLoader(
    source: ArchiveByteSource,
    cacheKey: String,
    titleHint: String,
    info: GalleryInfo? = null,
    startPage: Int = 0,
    hasAds: Boolean = false,
    crossinline passwdProvider: PasswdProvider,
    crossinline block: suspend (PageLoader) -> T,
) = autoCloseScope {
    coroutineScope {
        ArchiveStreamPageCache.pin(cacheKey)
        install({ }, { _, _ -> ArchiveStreamPageCache.unpin(cacheKey) })
        // Own the transport from entry, including stat/cache validation failures.
        install({ source }, { s, _ -> s.close() })

        // Offline-first: fully cached ZIP/TAR must not wait on remote size/stat
        // (SMB/WebDAV HEAD) or re-run EOCD/TAR header index.
        val offlineReady = ArchiveStreamPageCache.isCompleteAndReady(cacheKey, remoteSize = 0L)
        if (offlineReady != null) {
            ArchiveStreamPageCache.touchAsync(cacheKey)
            val loader = install(
                cachedStreamLoader(
                    scope = this,
                    cacheKey = cacheKey,
                    streamIndex = offlineReady,
                    titleHint = titleHint,
                    info = info,
                    startPage = startPage,
                    hasAds = hasAds,
                ),
            )
            return@coroutineScope block(loader)
        }

        // Soft-fail remote size (WebDAV restart): IOException → open fails cleanly, no process crash.
        val archiveSizeBytes = runCatching { source.size }.getOrDefault(-1L)
        check(archiveSizeBytes > 0L) {
            "Cannot open stream archive (size unknown): $cacheKey"
        }
        ArchiveStreamPageCache.invalidateIfRemoteSizeMismatch(cacheKey, archiveSizeBytes)
        // Re-check after size match (index may have been purged on mismatch).
        val ready = ArchiveStreamPageCache.isCompleteAndReady(cacheKey, remoteSize = archiveSizeBytes)
        if (ready != null) {
            ArchiveStreamPageCache.touchAsync(cacheKey)
            val loader = install(
                cachedStreamLoader(
                    scope = this,
                    cacheKey = cacheKey,
                    streamIndex = ready,
                    titleHint = titleHint,
                    info = info,
                    startPage = startPage,
                    hasAds = hasAds,
                ),
            )
            return@coroutineScope block(loader)
        }

        // Cache-only readers never touch process-global libarchive state. Acquire the
        // archive lease only after both offline checks miss.
        return@coroutineScope ArchiveAccess.withArchive {
            val bridge = install(
                { ArchiveStreamBridge(source) },
                { b, _ -> b.close() },
            )
            // Prefer disk seek index (offsets) so ZIP/TAR reopen skips EOCD/CD / header walk.
            val diskIndex = ArchiveStreamPageCache.loadIndex(cacheKey)
                ?.takeIf {
                    it.remoteSize <= 0L || it.remoteSize == archiveSizeBytes
                }
                // TAR: require structureComplete so partial progressive walks cannot freeze
                // page count. ZIP CD is always a full member list when offsets are present.
                ?.takeIf { it.canOpenFromSeekIndexOnly() }
            val openedFromDisk = AtomicInteger(0)
            val pageCount = install(
                {
                    val fromDisk = diskIndex?.let { idx ->
                        openFromSeekIndex(bridge, archiveSizeBytes, idx)
                    } ?: 0
                    if (fromDisk > 0) {
                        openedFromDisk.set(1)
                        return@install fromDisk
                    }
                    // progressiveTar=true: TAR first image only; ZIP still full CD.
                    // checkedNative surfaces RemoteRangeNotSupportedException cleared by C.
                    val n = bridge.checkedNative {
                        openArchiveStream(
                            bridge,
                            archiveSizeBytes,
                            /* sortEntries = */
                            true,
                            /* coverOnly = */
                            false,
                            /* progressiveTar = */
                            true,
                            /* maxScanBytes = */
                            0L,
                        )
                    }
                    check(n > 0) { "Archive have no content!" }
                    n
                },
                { _, _ -> closeArchive() },
            )
            if (needPassword() && archivePasswds.none(::providePassword)) {
                archivePasswds += passwdProvider(::providePassword)
            }

            val format = when (val fmt = diskIndex?.format) {
                "zip", "tar" -> fmt
                else -> if (isStreamTarIndex()) "tar" else "zip"
            }
            // Progressive TAR: optionally advance walk until resume page is listed.
            var listedCount = pageCount
            if (format == "tar" &&
                openedFromDisk.get() == 0 &&
                !isStreamIndexComplete() &&
                startPage > 0
            ) {
                while (listedCount <= startPage && !isStreamIndexComplete()) {
                    listedCount = bridge.checkedNative {
                        continueStreamTarIndex(16)
                    }.coerceAtLeast(listedCount)
                }
            }
            val streamMembersRef = AtomicReference(
                buildStreamMembers(listedCount, prior = diskIndex),
            )
            // Persist seek offsets (no local fun — not allowed inside inline).
            val persistMembers: (Boolean) -> Unit = persist@{ _completeHint ->
                val members = streamMembersRef.get()
                val rebuilt = if (format == "tar" && isStreamIndexComplete()) {
                    buildStreamMembers(members.size.coerceAtLeast(1), prior = null)
                } else {
                    members
                }
                streamMembersRef.set(rebuilt)
                ArchiveStreamPageCache.saveIndexAsync(
                    ArchiveStreamPageCache.Index(
                        v = ArchiveStreamPageCache.INDEX_VERSION,
                        cacheKey = cacheKey,
                        remoteSize = archiveSizeBytes,
                        format = format,
                        complete = false, // page completeness tracked separately
                        // ZIP CD is full; TAR only when progressive walk finished.
                        structureComplete = format == "zip" || isStreamIndexComplete(),
                        members = rebuilt.toList(),
                    ),
                )
            }
            persistMembers(false)

            // Single-flight native extract (shared stream position / buffer).
            val extractMutex = Mutex()
            val extractJobs = KeyedJobRegistry<Int>()
            // Order-read JXL warmup: convert to a Coil-ready cache right after
            // extract so the reader's later decode is a pure cache hit. Managed
            // separately from extractJobs (which owns the native single-flight);
            // warmup jobs are low-priority and cancelled outside the read window.
            val warmupJobs = KeyedJobRegistry<Int>()
            // One-shot opening batch pre-decode (first N pages) lives in its own
            // job so warmupJobs.cancelOutside() on every flip cannot kill it.
            // Serial + yield, gated by the same exclusive heavy-decode lock, so
            // it never steals CPU/heap from an interactive page turn.
            val initialWarmupJob = AtomicReference<Job?>(null)
            val initialWarmupScheduled = AtomicBoolean(false)
            // Continuous rolling warmup: follows the reading position and keeps a
            // window of upcoming JXL pages soft-decoded to disk. Independent of
            // warmupJobs (cancelled on every flip) so it survives navigation.
            val rollingWarmupJob = AtomicReference<Job?>(null)
            // Live read-window snapshot so the one-shot opening warmup can retire
            // pages the reader has already flipped past instead of burning CPU/IO.
            val warmupWindowPages = AtomicReference<Set<Int>>(emptySet())
            val readyWaiters = ConcurrentHashMap<Int, CopyOnWriteArrayList<() -> Unit>>()
            val pagePaths = ConcurrentHashMap<Int, Path>()
            val ramPages = ConcurrentHashMap<Int, ByteArray>()
            val hostScope = this
            val tarIndexJob = AtomicReference<Job?>(null)
            val coverScheduled = AtomicBoolean(false)

            val loader = install(
                object : PageLoader(
                    this,
                    info,
                    startPage.coerceIn(0, (listedCount - 1).coerceAtLeast(0)),
                    listedCount,
                    hasAds,
                ) {
                    override val title by lazy { info?.title ?: titleHint }

                    init {
                        // TAR: keep walking headers so seek bar grows; ZIP already complete.
                        if (format == "tar" &&
                            openedFromDisk.get() == 0 &&
                            !isStreamIndexComplete()
                        ) {
                            tarIndexJob.set(
                                hostScope.launch(Dispatchers.IO) {
                                    try {
                                        while (isActive && !isStreamIndexComplete()) {
                                            val before = size
                                            val n = bridge.checkedNative {
                                                continueStreamTarIndex(12)
                                            }
                                            if (n > size) {
                                                streamMembersRef.set(
                                                    buildStreamMembers(n, prior = null),
                                                )
                                                growTo(n)
                                                // Persist offsets periodically so kill/resume skips re-walk.
                                                if (n % 24 == 0 || isStreamIndexComplete()) {
                                                    if (!Settings.disableReaderNetworkCache.value) {
                                                        persistMembers(isStreamIndexComplete())
                                                    }
                                                }
                                            } else if (isStreamIndexComplete()) {
                                                streamMembersRef.set(
                                                    buildStreamMembers(
                                                        size.coerceAtLeast(n),
                                                        prior = null,
                                                    ),
                                                )
                                                if (!Settings.disableReaderNetworkCache.value) {
                                                    persistMembers(true)
                                                }
                                                break
                                            } else if (n <= before) {
                                                // Native walk stopped incomplete (I/O/corruption/abort).
                                                // Do not spin forever; keep structureComplete=false so
                                                // a later open retries discovery.
                                                logcat("StreamTarIndex") {
                                                    "TAR index stopped without progress key=$cacheKey count=$n"
                                                }
                                                break
                                            }
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        logcat("StreamTarIndex", e)
                                    }
                                },
                            )
                        }
                    }

                    override fun getImageExtension(index: Int) = getExtension(index)

                    /**
                     * In lib-direct mode JXL pages are soft-decoded straight to a Bitmap.
                     * Keeping them only in RAM defeats both the decode-result disk cache
                     * and the background precache: a RAM page has no stable source path,
                     * so JxlDecodeDiskCache.keyFor() returns null. Route JXL pages through
                     * the on-disk page cache instead so pre-decoded pages are reusable
                     * across flips. This trades a little disk (within the existing quota)
                     * for far less CPU work and LESS RAM (no JXL bytes held in ramPages).
                     */
                    private fun jxlNeedsDisk(index: Int): Boolean =
                        Settings.readerLibDirectBitmap.value &&
                            getExtension(index).equals("jxl", ignoreCase = true)

                    override fun savePage(index: Int, file: Path): Boolean = runCatching {
                        ramPages[index]?.let {
                            java.io.File(file.toString()).writeBytes(it)
                            return@runCatching true
                        }
                        val ext = getExtension(index).ifBlank { return@runCatching false }
                        val path = pagePaths[index]
                            ?.takeIf { ArchiveStreamPageCache.isCached(it) }
                            ?: ArchiveStreamPageCache.pagePath(cacheKey, index, ext)
                                .takeIf { ArchiveStreamPageCache.isCached(it) }
                            ?: error("Not cached")
                        java.io.File(path.toString()).copyTo(java.io.File(file.toString()), overwrite = true)
                        true
                    }.getOrDefault(false)

                    override fun openSource(index: Int): ImageSource {
                        ramPages[index]?.let { bytes ->
                            return byteBufferSource(ByteBuffer.wrap(bytes)) {}
                        }
                        val ext = getExtension(index)
                        val primary = pagePaths[index]
                            ?: ArchiveStreamPageCache.pagePath(cacheKey, index, ext)
                        val path = HdrConvertCache.resolvePagePath(primary)
                            .takeIf { ArchiveStreamPageCache.isCached(it) }
                            ?: primary.takeIf { ArchiveStreamPageCache.isCached(it) }
                        checkNotNull(path) { "Stream archive page $index not extracted" }
                        pagePaths[index] = path
                        return object : PathSource {
                            override val source: Path = path
                            override val type = FileUtils.getExtensionFromFilename(path.name) ?: ext
                            override fun close() = Unit
                        }
                    }

                    override fun prefetchPages(pages: List<Int>, bounds: IntRange) {
                        val cacheOff = Settings.disableReaderNetworkCache.value
                        if (cacheOff && !Settings.readerAllowNetworkCacheRaw.value) return
                        pages.forEach { index ->
                            if (cacheOff && !jxlNeedsDisk(index) &&
                                !RawNetworkPageCache.wantsDisk(getExtension(index))
                            ) return@forEach
                            ensureExtract(index, interactive = false)
                        }
                    }

                    override fun onRequest(index: Int, force: Boolean, orgImg: Boolean) {
                        ensureExtract(index, interactive = true) {
                            notifySourceReady(index, orgImg)
                            // Any interactive page: reuse cached page 0 for cover if present.
                            // Helper never performs native extract when page 0 is missing.
                            scheduleStreamArchiveCoverFromPage0(
                                coverScheduled = coverScheduled,
                                cacheKey = cacheKey,
                                pagePaths = pagePaths,
                                page0Ext = streamMembersRef.get()
                                    .firstOrNull { it.i == 0 }
                                    ?.ext,
                            )
                        }
                    }

                    override fun onNavigation(demand: ReaderDemand) {
                        cancelStaleExtracts(demand.sourcePages, demand.decodedPages)
                        // Publish the live read window so the one-shot opening
                        // warmup can stop pre-decoding pages the user flipped past.
                        warmupWindowPages.set(demand.sourcePages)
                        // Warmup only helps pages still in the read window; drop
                        // queued converts for pages the user navigated away from.
                        warmupJobs.cancelOutside(demand.sourcePages)
                        // One-shot opening warmup: pre-decode the first N pages to
                        // the disk cache so the initial sequential flip is a pure
                        // cache hit. Runs in its own serial, low-priority job —
                        // NOT registered in warmupJobs, so the cancelOutside call
                        // above (and every later flip) cannot cancel it. Each page
                        // yields between extract/decode and shares the exclusive
                        // heavy-decode gate, so a foreground turn is never blocked
                        // for more than one page and no extra heap is retained.
                        scheduleOpeningWarmup()
                        // Continuous rolling warmup: unlike the one-shot opening batch,
                        // this follows every navigation and keeps upcoming pages cached,
                        // so a long sequential read never drops back to cold decodes.
                        scheduleRollingWarmup(demand)
                    }

                    /**
                     * Pre-decode the opening pages into the JPEG disk cache, once,
                     * right after the reader plan is first established. The job is
                     * deliberately independent of [warmupJobs] (whose entries are
                     * cancelled on every flip when they leave the read window):
                     * a sequential reader must not lose its head start. Pages are
                     * extracted + decoded one at a time with a yield in between,
                     * and every decode goes through the exclusive heavy-decode
                     * gate, so an interactive turn is never starved of CPU/heap.
                     */
                    private fun scheduleOpeningWarmup() {
                        if (!JXL_WARMUP_ENABLED) return
                        if (!Settings.readerLibDirectBitmap.value) return
                        if (!initialWarmupScheduled.compareAndSet(false, true)) return
                        val count = minOf(size, OPENING_WARMUP_PAGES)
                        if (count <= 0) return
                        val job = scope.launch(Dispatchers.IO) {
                            for (index in 0 until count) {
                                ensureActive()
                                // Follow the live read window instead of aborting the
                                // whole batch on the first flip. The old `index !in
                                // window -> break` meant a single page turn killed all
                                // remaining warmup, so a fast sequential flip kept
                                // landing on cold (un-cached) pages — the faster you
                                // flipped, the less got pre-decoded. Now:
                                //  - pages already passed are skipped (not re-warmed),
                                //  - pages still ahead keep getting pushed to disk,
                                //  - only when the reader has moved past the entire
                                //    batch do we stop (later pages are covered by the
                                //    demand-driven prefetch/scheduleWarmup path).
                                val window = demandSourcePagesSnapshot()
                                if (window.isNotEmpty()) {
                                    val windowStart = window.min()
                                    if (windowStart >= count) break
                                    if (index < windowStart) continue
                                }
                                val ext = getExtension(index)
                                if (!ext.equals("jxl", ignoreCase = true)) continue
                                val primary = extractToCache(index) ?: continue
                                runCatching { LibDirectDecode.precacheJxlPage(primary) }
                                    .onFailure { logcat("OpeningWarmup", it) }
                                // Let a foreground page turn acquire the decode
                                // gate between pages instead of waiting for the
                                // whole batch; also keeps disk I/O interactive.
                                yield()
                            }
                        }
                        initialWarmupJob.getAndSet(job)?.cancel()
                    }

                    /**
                     * Continuous rolling warmup of upcoming JXL pages.
                     *
                     * The opening batch covers only the first [OPENING_WARMUP_PAGES];
                     * after that, acquisition is driven by the small demand window
                     * (decodeAhead / sourceAhead), so a long sequential flip can still
                     * land on cold pages. This schedules a low-priority job that walks
                     * ahead of the current anchor in the reading direction and
                     * soft-decodes each JXL page into the disk cache. It is re-armed
                     * on every [onNavigation] and cancelled on exit / reconnect;
                     * already-cached pages are skipped cheaply by [LibDirectDecode.precacheJxlPage],
                     * so re-arming never redoes work. Each page yields and uses the
                     * best-effort decode gate, so a foreground flip is never blocked.
                     */
                    private fun scheduleRollingWarmup(demand: ReaderDemand) {
                        if (!JXL_WARMUP_ENABLED) return
                        if (!Settings.readerLibDirectBitmap.value) return
                        val visibleEnd = demand.navigation.visiblePages.last
                        val visibleStart = demand.navigation.visiblePages.first
                        val ahead: IntProgression = when (demand.direction) {
                            ReadingDirection.Forward ->
                                (visibleEnd + 1)..minOf(size - 1, visibleEnd + ROLLING_WARMUP_PAGES)
                            ReadingDirection.Backward ->
                                (visibleStart - 1) downTo maxOf(0, visibleStart - ROLLING_WARMUP_PAGES)
                        }
                        if (ahead.isEmpty()) return
                        val job = scope.launch(Dispatchers.IO) {
                            for (index in ahead) {
                                ensureActive()
                                if (!getExtension(index).equals("jxl", ignoreCase = true)) continue
                                val primary = extractToCache(index) ?: continue
                                runCatching { LibDirectDecode.precacheJxlPage(primary) }
                                    .onFailure { logcat("RollingWarmup", it) }
                                // Stay responsive: yield between pages and let a
                                // foreground turn take the decode gate first.
                                yield()
                            }
                        }
                        rollingWarmupJob.getAndSet(job)?.cancel()
                    }

                    /** Live read-window snapshot used to retire stale warmup work. */
                    fun demandSourcePagesSnapshot(): Set<Int> = warmupWindowPages.get()

                    override fun onForeground() {
                        extractJobs.cancelAll()
                        warmupJobs.cancelAll()
                        // A dead transport may have interrupted the opening warmup
                        // mid-batch; drop it and re-arm so the next navigation
                        // re-predecodes over the freshly reconnected source.
                        initialWarmupJob.getAndSet(null)?.cancel()
                        initialWarmupScheduled.set(false)
                        // Re-arm rolling warmup over the reconnected source too.
                        rollingWarmupJob.getAndSet(null)?.cancel()
                        super.onForeground()
                        (source as? SmbArchiveByteSource)?.requestReconnect()
                    }

                    /**
                     * Schedule a background JXL → Coil-ready convert right after
                     * the page bytes land on disk. Purely an optimization: the
                     * reader's own decode still works if this is cancelled/fails.
                     * Non-JXL pages need no convert. Runs on IO, single-flight per
                     * index, and shares HdrConvertCache's global slot so native
                     * convert concurrency never exceeds the interactive path.
                     */
                    private fun scheduleWarmup(index: Int, primary: Path) {
                        if (!JXL_WARMUP_ENABLED) return
                        if (!getExtension(index).equals("jxl", ignoreCase = true)) return
                        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                            if (Settings.readerLibDirectBitmap.value) {
                                // TV lib-direct mode: pre-soft-decode the JXL to BGRA
                                // bytes and persist them, so the interactive flip hits
                                // the disk cache instead of paying the CPU-heavy decode.
                                // No Bitmap is built, so TV heap is unchanged; the shared
                                // heavy-decode gate keeps this off the page-turn's CPU.
                                runCatching { LibDirectDecode.precacheJxlPage(primary) }
                                    .onFailure { logcat("JxlPrecache", it) }
                            } else {
                                // Legacy Coil mode: convert to a Coil-ready JPEG sibling.
                                // With lib-direct off, resolvePagePath() prefers that sibling.
                                val hint = "page.jxl"
                                val persistTo = if (Settings.disableReaderNetworkCache.value) primary else null
                                runCatching { HdrConvertCache.warmupArchivePage(primary, hint, persistTo) }
                                    .onFailure { logcat("JxlWarmup", it) }
                            }
                        }
                        if (warmupJobs.register(index, job)) job.start() else job.cancel()
                    }

                    override fun close() {
                        // Drop in-flight extracts so ArchiveAccess can hand off (exit / prev-next).
                        // Snapshot: cancel handlers remove from extractJobs concurrently
                        // (live CHM.values iter on main → NoSuchElementException).
                        tarIndexJob.getAndSet(null)?.cancel()
                        extractJobs.cancelAll()
                        warmupJobs.cancelAll()
                        initialWarmupJob.getAndSet(null)?.cancel()
                        rollingWarmupJob.getAndSet(null)?.cancel()
                        readyWaiters.clear()
                        // Prefer pagePaths (memory only — close runs on main via Compose dispose).
                        // Disk readdir for "all pages present" is deferred to IO so StrictMode
                        // does not fire on File.list during onDispose.
                        val n = size
                        val members = streamMembersRef.get().toList()
                        val indexDone = isStreamIndexComplete()
                        val memoryComplete = n > 0 &&
                            indexDone &&
                            (0 until n).all { pagePaths.containsKey(it) }
                        if (!Settings.disableReaderNetworkCache.value) {
                            ArchiveStreamPageCache.saveIndexOnCloseAsync(
                                index = ArchiveStreamPageCache.Index(
                                    v = ArchiveStreamPageCache.INDEX_VERSION,
                                    cacheKey = cacheKey,
                                    remoteSize = archiveSizeBytes,
                                    format = format,
                                    complete = memoryComplete,
                                    structureComplete = format == "zip" || indexDone,
                                    members = members,
                                ),
                                memoryComplete = memoryComplete,
                                probeDiskForComplete = n > 0 && indexDone && !memoryComplete,
                                expectedPageCount = n,
                            )
                        }
                        // Unblock any JNI read waiting on the network source.
                        runCatching { source.close() }
                        super.close()
                    }

                    private fun cancelStaleExtracts(sourcePages: Set<Int>, decodedPages: Set<Int>) {
                        readyWaiters.forEach { idx, _ -> if (idx !in decodedPages) readyWaiters.remove(idx) }
                        ramPages.keys.toList().forEach { idx ->
                            if (idx !in decodedPages) ramPages.remove(idx)
                        }
                        // ConcurrentHashMap.forEach — avoid entries.toList() iterator race on Android.
                        extractJobs.cancelOutside(sourcePages)
                    }

                    override fun convertDestPath(index: Int): Path = ArchiveStreamPageCache.pagePath(cacheKey, index, getExtension(index).ifBlank { "bin" })

                    override fun releaseRamPage(index: Int) {
                        ramPages.remove(index)
                    }

                    private fun addReadyWaiter(index: Int, onReady: () -> Unit) {
                        readyWaiters.getOrPut(index) { CopyOnWriteArrayList() }.add(onReady)
                    }

                    private fun takeReadyWaiters(index: Int): List<() -> Unit> = readyWaiters.remove(index)?.toList().orEmpty()

                    private fun dispatchReady(index: Int) {
                        takeReadyWaiters(index).forEach { runCatching { it() } }
                    }

                    private fun isPageCached(index: Int): Boolean {
                        if (ramPages.containsKey(index)) return true
                        pagePaths[index]?.let { if (ArchiveStreamPageCache.isCached(it)) return true }
                        val ext = getExtension(index).ifBlank { return false }
                        val primary = ArchiveStreamPageCache.pagePath(cacheKey, index, ext)
                        val resolved = HdrConvertCache.resolvePagePath(primary)
                        if (ArchiveStreamPageCache.isCached(resolved)) {
                            pagePaths[index] = resolved
                            return true
                        }
                        if (ArchiveStreamPageCache.isCached(primary)) {
                            pagePaths[index] = primary
                            return true
                        }
                        return false
                    }

                    /**
                     * Start or join an extract for [index].
                     * Disk probes run only on [Dispatchers.IO] — onRequest/retryPage are main-thread.
                     * - In-flight job → only register waiter
                     * - Else launch IO job; extracts take [extractMutex] one at a time
                     */
                    private fun ensureExtract(
                        index: Int,
                        interactive: Boolean,
                        onReady: (() -> Unit)? = null,
                    ) {
                        if (index !in 0 until size) return
                        if (onReady != null) {
                            addReadyWaiter(index, onReady)
                        }
                        val existing = extractJobs.owner(index)
                        if (existing != null && !existing.isCompleted) {
                            return
                        }
                        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                            try {
                                if (isPageCached(index)) {
                                    pagePaths[index]?.let { RawNetworkPageCache.note(getExtension(index), it) }
                                    dispatchReady(index)
                                    return@launch
                                }
                                val skipDisk = Settings.disableReaderNetworkCache.value &&
                                    !jxlNeedsDisk(index) &&
                                    !RawNetworkPageCache.wantsDisk(getExtension(index))
                                if (skipDisk) {
                                    extractToRam(index)
                                    if (ramPages.containsKey(index) || isPageCached(index)) {
                                        dispatchReady(index)
                                    } else {
                                        val waiters = takeReadyWaiters(index)
                                        if (waiters.isNotEmpty()) {
                                            notifyPageFailed(index, "Extract incomplete")
                                        }
                                    }
                                } else {
                                    val path = extractToCache(index)
                                    if (path != null && ArchiveStreamPageCache.isCached(path)) {
                                        RawNetworkPageCache.note(getExtension(index), path)
                                        dispatchReady(index)
                                    } else {
                                        val waiters = takeReadyWaiters(index)
                                        if (waiters.isNotEmpty()) {
                                            notifyPageFailed(index, "Extract incomplete")
                                        }
                                    }
                                }
                            } catch (e: CancellationException) {
                                // Re-queue only for in-session job races. On reader exit /
                                // ArchiveAccess preempt, scope is cancelled — do not restart.
                                val runningJob = coroutineContext[Job]
                                val owns = extractJobs.owns(index, runningJob)
                                if (scope.isActive && owns) {
                                    val waiters = takeReadyWaiters(index)
                                    if (waiters.isNotEmpty()) {
                                        waiters.forEach { addReadyWaiter(index, it) }
                                        extractJobs.release(index, runningJob)
                                        ensureExtract(index, interactive = true)
                                    }
                                }
                                throw e
                            } catch (e: Throwable) {
                                if (extractJobs.owns(index, coroutineContext[Job])) {
                                    logcat(e)
                                    val waiters = takeReadyWaiters(index)
                                    if (waiters.isNotEmpty() || interactive) {
                                        notifyPageFailed(index, e.message)
                                    }
                                }
                            } finally {
                                extractJobs.release(index, coroutineContext[Job])
                            }
                        }
                        val ownsSlot = extractJobs.register(index, job)
                        if (ownsSlot) job.start() else job.cancel()
                    }

                    private fun markCompleteIfReady() {
                        if (Settings.disableReaderNetworkCache.value) return
                        // Hot path: only session map (no readdir). Disk-complete repair is
                        // handled on next open via [ArchiveStreamPageCache.isCompleteAndReady].
                        // TAR progressive: only flip complete when index walk finished + all pages.
                        val n = size
                        if (n <= 0 || pagePaths.size < n || !isStreamIndexComplete()) return
                        ArchiveStreamPageCache.saveIndexAsync(
                            ArchiveStreamPageCache.Index(
                                v = ArchiveStreamPageCache.INDEX_VERSION,
                                cacheKey = cacheKey,
                                remoteSize = archiveSizeBytes,
                                format = format,
                                complete = true,
                                structureComplete = true,
                                members = streamMembersRef.get().toList(),
                            ),
                        )
                    }

                    /** Extract to RAM when reader network cache is disabled. */
                    private suspend fun extractToRam(index: Int) {
                        if (ramPages.containsKey(index) || isPageCached(index)) return
                        extractMutex.withLock {
                            if (ramPages.containsKey(index) || isPageCached(index)) return@withLock
                            val buffer = bridge.checkedNative {
                                extractToByteBuffer(index)
                            } ?: return@withLock
                            try {
                                ensureActive()
                                check(buffer.isDirect)
                                val bytes = ByteArray(buffer.remaining())
                                buffer.duplicate().get(bytes)
                                if (isDecodedDemand(index)) ramPages[index] = bytes
                            } finally {
                                releaseByteBuffer(buffer)
                            }
                        }
                    }

                    /** Single-flight extract → page image cache. */
                    private suspend fun extractToCache(index: Int): Path? {
                        fun cachedPath(): Path {
                            val hit = pagePaths[index]
                                ?: ArchiveStreamPageCache.pagePath(cacheKey, index, getExtension(index))
                            pagePaths[index] = hit
                            markCompleteIfReady()
                            return hit
                        }
                        ensureActive()
                        if (isPageCached(index)) return cachedPath()
                        val reqStart = ReadTrace.now()
                        val waitedForLock = AtomicLong(0L)
                        return extractMutex.withLock {
                            waitedForLock.set(ReadTrace.now() - reqStart)
                            ensureActive()
                            if (isPageCached(index)) return@withLock cachedPath()
                            val ext = getExtension(index).ifBlank { return@withLock null }
                            val extractStart = ReadTrace.now()
                            val buffer = bridge.checkedNative {
                                extractToByteBuffer(index)
                            } ?: return@withLock null
                            val extractMs = ReadTrace.now() - extractStart
                            try {
                                // Reader exit may cancel while native extract was finishing —
                                // do not publish a buffer we no longer own the session for.
                                ensureActive()
                                check(buffer.isDirect)
                                val written = ArchiveStreamPageCache.writePage(cacheKey, index, ext, buffer)
                                pagePaths[index] = written
                                ReadTrace.e(
                                    "PAGE",
                                    "idx=$index ext=$ext waitLock=${waitedForLock.get()}ms extract=${extractMs}ms total=${ReadTrace.now() - reqStart}ms",
                                )
                                // Promote to offline-capable as soon as every page is mapped
                                // (don't wait for close — close often only saw a subset in pagePaths).
                                markCompleteIfReady()
                                // Order-read JXL warmup: start converting now so the reader's
                                // decode (triggered by dispatchReady → notifySourceReady) very
                                // likely hits the cache instead of paying the software convert
                                // on the interactive page-turn path. Safe to fail or be cancelled.
                                if (!Settings.disableReaderNetworkCache.value || jxlNeedsDisk(index)) {
                                    scheduleWarmup(index, written)
                                }
                                written
                            } finally {
                                releaseByteBuffer(buffer)
                            }
                        }
                    }
                },
            )
            try {
                block(loader)
            } finally {
                // AutoCloseScope calls closeArchive after this block. Cancellation alone is
                // not enough: a JNI extract may still be unwinding on Dispatchers.IO.
                val indexJob = tarIndexJob.getAndSet(null)
                val jobs = extractJobs.cancelAll()
                warmupJobs.cancelAll()
                val openingWarmupJob = initialWarmupJob.getAndSet(null)
                openingWarmupJob?.cancel()
                val rollingJob = rollingWarmupJob.getAndSet(null)
                rollingJob?.cancel()
                indexJob?.cancel()
                // Unblock SMB/WebDAV reads before waiting, even when this scope was preempted.
                runCatching { source.close() }
                withContext(NonCancellable) {
                    (jobs + listOfNotNull(indexJob, openingWarmupJob, rollingJob)).joinAll()
                }
            }
        }
    }
}

/**
 * Open stream session from disk seek index (no ZIP CD / TAR header network walk).
 * @return page count or 0 if load failed (caller falls back to [openArchiveStream]).
 */
@PublishedApi
internal fun openFromSeekIndex(
    bridge: ArchiveStreamBridge,
    archiveSizeBytes: Long,
    idx: ArchiveStreamPageCache.Index,
): Int {
    val members = idx.members.sortedBy { it.i }
    if (members.isEmpty() || !members.all { it.hasSeek }) return 0
    val n = members.size
    val offsets = LongArray(n) { members[it].offset }
    val unc = LongArray(n) { members[it].uncSize }
    val comp = LongArray(n) {
        val c = members[it].compSize
        if (c > 0L) c else members[it].uncSize
    }
    val methods = IntArray(n) {
        val m = members[it].method
        if (m >= 0) m else 0
    }
    val names = Array(n) { i ->
        val ext = members[i].ext.ifBlank { "bin" }
        members[i].name.ifBlank { "%06d.%s".format(members[i].i, ext) }
    }
    // Only trust explicit format — ZIP store also uses method 0.
    val isTar = idx.format == "tar"
    return runCatching {
        bridge.checkedNative {
            loadStreamIndex(
                bridge,
                archiveSizeBytes,
                offsets,
                unc,
                comp,
                methods,
                names,
                isTar,
            )
        }
    }.getOrDefault(0)
}

/** Build member list with seek offsets from live JNI (or reuse prior disk values). */
@PublishedApi
internal fun buildStreamMembers(
    pageCount: Int,
    prior: ArchiveStreamPageCache.Index?,
): ArrayList<ArchiveStreamPageCache.Member> {
    val priorByI = prior?.members?.associateBy { it.i }.orEmpty()
    val out = ArrayList<ArchiveStreamPageCache.Member>(pageCount)
    for (i in 0 until pageCount) {
        val ext = getExtension(i).ifBlank { null } ?: priorByI[i]?.ext ?: "bin"
        val off = getStreamMemberOffset(i).takeIf { it >= 0L } ?: priorByI[i]?.offset ?: -1L
        val comp = getStreamMemberLength(i).takeIf { it >= 0L } ?: priorByI[i]?.compSize ?: -1L
        val unc = getStreamMemberUncSize(i).takeIf { it > 0L } ?: priorByI[i]?.uncSize ?: 0L
        val method = getStreamMemberMethod(i).takeIf { it >= 0 } ?: priorByI[i]?.method ?: -1
        out += ArchiveStreamPageCache.Member(
            i = i,
            name = priorByI[i]?.name.orEmpty(),
            ext = ext,
            uncSize = unc,
            offset = off,
            compSize = comp,
            method = method,
        )
    }
    return out
}

/**
 * Encode cover from reader-published page 0 only (session map or stream page cache).
 * Never acquires [extractMutex] / native extract — covers must not block interactive pages.
 * Remote keys use mtime/size 0 (shared with browse).
 */
fun scheduleStreamArchiveCoverFromPage0(
    coverScheduled: AtomicBoolean,
    cacheKey: String,
    pagePaths: ConcurrentHashMap<Int, Path>,
    page0Ext: String?,
) {
    if (!coverScheduled.compareAndSet(false, true)) return
    val cachedPath = pagePaths[0]
        ?: page0Ext?.ifBlank { null }?.let {
            ArchiveStreamPageCache.pagePath(cacheKey, 0, it)
        }
    if (cachedPath == null) {
        // Reader has not published/listed page 0 yet — do not extract solely for cover.
        coverScheduled.set(false)
        return
    }
    ArchiveCoverCache.scheduleEncodeFromExtractedPage(cacheKey, cachedPath) { cover ->
        // Missing page or failed encode: permit a later request to retry.
        // Success remains single-shot for this reader session.
        if (cover == null) coverScheduled.set(false)
    }
}

@PublishedApi
internal fun cachedStreamLoader(
    scope: CoroutineScope,
    cacheKey: String,
    streamIndex: ArchiveStreamPageCache.Index,
    titleHint: String,
    info: GalleryInfo?,
    startPage: Int,
    hasAds: Boolean,
): PageLoader {
    val pageCount = streamIndex.members.size
    val exts = streamIndex.members.associate { it.i to it.ext }
    // Offline complete path never hits onRequest extract — regenerate cover from page 0 file.
    val page0 = streamIndex.members.firstOrNull { it.i == 0 }?.let {
        ArchiveStreamPageCache.pagePath(cacheKey, 0, it.ext)
    }
    if (
        page0 != null &&
        ArchiveStreamPageCache.isCached(page0) &&
        !ArchiveCoverCache.isCoverCached(cacheKey)
    ) {
        ArchiveCoverCache.scheduleEncodeFromExtractedPage(cacheKey, page0)
    }
    return object : PageLoader(
        scope,
        info,
        startPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0)),
        pageCount,
        hasAds,
    ) {
        override val title by lazy { info?.title ?: titleHint }

        override fun getImageExtension(index: Int) = exts[index]

        override fun savePage(index: Int, file: Path): Boolean = runCatching {
            val ext = exts[index] ?: return@runCatching false
            val path = ArchiveStreamPageCache.pagePath(cacheKey, index, ext)
            java.io.File(path.toString()).copyTo(java.io.File(file.toString()), overwrite = true)
            true
        }.getOrDefault(false)

        override fun openSource(index: Int): ImageSource {
            // Complete index already verified — no open-time File.stat of every page.
            val ext = exts[index] ?: "bin"
            val path = ArchiveStreamPageCache.pagePath(cacheKey, index, ext)
            return object : PathSource {
                override val source: Path = path
                override val type: String = ext
                override fun close() = Unit
            }
        }

        override fun prefetchPages(pages: List<Int>, bounds: IntRange) = Unit

        override fun onRequest(index: Int, force: Boolean, orgImg: Boolean) {
            notifySourceReady(index, orgImg)
        }
    }
}

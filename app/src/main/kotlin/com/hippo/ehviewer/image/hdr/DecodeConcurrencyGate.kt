package com.hippo.ehviewer.image.hdr

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** Two decodes, or an exclusive decode; serialize exclusive acquisitions. */
internal class DecodeConcurrencyGate {
    private val slots = Semaphore(2)
    private val exclusive = Mutex()

    suspend fun <T> run(parallel: Boolean, block: suspend () -> T): T = if (parallel) {
        slots.withPermit { block() }
    } else {
        // Two callers must never each hold one permit while waiting for another.
        exclusive.withLock {
            slots.withPermit { slots.withPermit { block() } }
        }
    }

    /**
     * Best-effort exclusive run for background work (e.g. JXL warmup). Unlike
     * [run], it never queues behind an interactive decode: if the exclusive slot
     * is busy it returns null immediately, so a page turn is never blocked by a
     * warmup that is merely waiting its turn. When it does acquire, it holds both
     * permits for the whole [block] just like the exclusive branch of [run].
     */
    suspend fun <T> tryRunExclusive(block: suspend () -> T): T? {
        if (!exclusive.tryLock()) return null
        try {
            if (slots.availablePermits < 2) return null
            return slots.withPermit { slots.withPermit { block() } }
        } finally {
            exclusive.unlock()
        }
    }
}

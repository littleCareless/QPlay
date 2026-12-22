package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Input has already been parsed in order. Only complete output snapshots may be replaced. */
internal class LatestHumaxGuidanceWorker(
    private val apply: (HumaxClusterGuidance?, Boolean, () -> Boolean) -> Unit,
    private val clear: () -> Unit,
    private val executor: Executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "qplay-humax-vhal-output").apply { isDaemon = true }
    },
) {
    private val lock = Any()
    private var version = 0L
    private var desired: HumaxClusterGuidance? = null
    private var pending = false
    private var pendingTick = false
    private var clearPending = false
    private var running = false
    private var merged = 0L
    private var completed = 0L
    private var lastWriteMs = 0L
    private var queuedAt = 0L
    private var lastQueueMs = 0L
    private var inFlightStartNs = 0L

    fun offer(guidance: HumaxClusterGuidance?, tick: Boolean = false) = synchronized(lock) {
        val changed = guidance != desired
        if (changed) { desired = guidance; version++ }
        if (pending) merged++
        if (!pending || changed) queuedAt = System.nanoTime()
        // Maintenance stays due even when fresh snapshots keep arriving. It always
        // applies to the newest snapshot, never to an obsolete captured route.
        pendingTick = pendingTick || tick
        pending = true
        scheduleLocked()
    }
    fun stop() = synchronized(lock) {
        version++; desired = null; pending = false; pendingTick = false; clearPending = true
        scheduleLocked()
    }
    private fun scheduleLocked() {
        if (running) return
        running = true
        executor.execute(::drain)
    }
    private fun drain() {
        while (true) {
            val task = synchronized(lock) {
                if (clearPending) {
                    clearPending = false
                    Work(null, false, version, true)
                } else if (pending) {
                    pending = false
                    lastQueueMs = (System.nanoTime() - queuedAt) / 1_000_000
                    Work(desired, pendingTick, version, false).also { pendingTick = false }
                } else { running = false; return }
            }
            val start = System.nanoTime()
            synchronized(lock) { inFlightStartNs = start }
            runCatching {
                if (task.clear) clear()
                else apply(task.guidance, task.tick) { synchronized(lock) { version == task.version } }
            }
            synchronized(lock) { completed++; lastWriteMs = (System.nanoTime() - start) / 1_000_000; inFlightStartNs = 0 }
        }
    }
    fun report(): String = synchronized(lock) {
        "Humax output worker: running=$running pending=$pending clearPending=$clearPending merged=$merged completed=$completed " +
            "queueMs=$lastQueueMs writeMs=$lastWriteMs inFlightMs=${if (inFlightStartNs == 0L) 0 else (System.nanoTime() - inFlightStartNs) / 1_000_000}"
    }
    private data class Work(val guidance: HumaxClusterGuidance?, val tick: Boolean, val version: Long, val clear: Boolean)
}

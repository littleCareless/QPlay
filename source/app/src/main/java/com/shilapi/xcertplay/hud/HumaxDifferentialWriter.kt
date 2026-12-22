package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

/** Cache only successful writes. Raw ADAS frames are never deduplicated. */
internal class HumaxDifferentialWriter(private val target: HumaxPropertyWriter, private val nanoTime: () -> Long = System::nanoTime) : HumaxPropertyWriter {
    private val ints = mutableMapOf<Int, Int>()
    private val strings = mutableMapOf<Int, String>()
    private val titles = mutableMapOf<Int, ByteArray>()
    private var force = true
    private var bypassRetry = true
    private var current: () -> Boolean = { true }
    private var failed = false
    var batchSuccessful = 0
        private set
    private data class Retry(val count: Int, val at: Long)
    private val retries = mutableMapOf<String, Retry>()
    var deferred = 0L
        private set
    var lastWriteMs = 0L
        private set
    var totalWrites = 0L
        private set
    var skipped = 0L
        private set
    var failures = 0L
        private set
    fun begin(force: Boolean, current: () -> Boolean = { true }, bypassRetry: Boolean = false) {
        this.force = force; this.current = current; failed = false; batchSuccessful = 0
        this.bypassRetry = bypassRetry
        if (bypassRetry) retries.clear()
    }
    fun end(): Boolean {
        force = true; bypassRetry = true; current = { true }
        return !failed
    }
    private fun write(key: String, action: () -> Boolean): Boolean {
        if (!current()) { failed = true; return false }
        val start = nanoTime()
        val previous = retries[key]
        if (!bypassRetry && previous != null && start < previous.at) {
            failed = true; deferred++; return false
        }
        totalWrites++
        val ok = runCatching(action).getOrDefault(false)
        lastWriteMs = ((nanoTime() - start) / 1_000_000).coerceAtLeast(0)
        if (ok) { retries.remove(key); batchSuccessful++ }
        else {
            failed = true; failures++
            val count = ((previous?.count ?: 0) + 1).coerceAtMost(5)
            retries[key] = Retry(count, nanoTime() + 200_000_000L * (1 shl (count - 1)))
        }
        return ok
    }
    override fun setInt(propertyId: Int, value: Int): Boolean {
        if (!force && ints[propertyId] == value) { skipped++; return true }
        return write("int:$propertyId") { target.setInt(propertyId, value) }.also { if (it) ints[propertyId] = value }
    }
    override fun setString(propertyId: Int, value: String): Boolean {
        if (!force && strings[propertyId] == value) { skipped++; return true }
        return write("string:$propertyId") { target.setString(propertyId, value) }.also { if (it) strings[propertyId] = value }
    }
    override fun sendTp(tpId: Int, payload: ByteArray): Boolean {
        if (!force && titles[tpId]?.contentEquals(payload) == true) { skipped++; return true }
        return write("tp:$tpId") { target.sendTp(tpId, payload) }.also { if (it) titles[tpId] = payload.copyOf() }
    }
    override fun setBytes(propertyId: Int, value: ByteArray): Boolean = target.setBytes(propertyId, value)
}

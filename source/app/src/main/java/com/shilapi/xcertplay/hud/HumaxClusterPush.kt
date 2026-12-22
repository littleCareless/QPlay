package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

/** Called serially by the bridge. A keepalive rewrites guidance without emitting navigation-off. */
internal class HumaxClusterPush(private val output: HumaxClusterOutput) {
    private var ticksSinceSend = 0
    private var pendingClearTicks = 0
    private var keepalives = 0L
    private var clears = 0L
    private var clearRetries = 0L

    fun publish(guidance: HumaxClusterGuidance, current: () -> Boolean = { true }): Boolean {
        pendingClearTicks = 0 // A new route owns the display; old clear retries must never erase it.
        val wasActive = output.active
        return output.update(guidance, current = current).also {
            if (!wasActive && output.active) ticksSinceSend = 0
        }
    }

    fun tick(guidance: HumaxClusterGuidance?, current: () -> Boolean = { true }) {
        if (guidance != null) {
            pendingClearTicks = 0
            val force = ++ticksSinceSend >= KEEPALIVE_TICKS
            val wrote = output.update(guidance, force, current)
            if (force) {
                ticksSinceSend = 0
                if (wrote) keepalives++
            }
        } else if (output.active) {
            stop()
        } else if (pendingClearTicks > 0) {
            pendingClearTicks--
            output.stop(force = true)
            clearRetries++
        }
    }

    fun stop(): Boolean {
        val stopped = output.stop()
        if (stopped) {
            ticksSinceSend = 0
            pendingClearTicks = CLEAR_RETRY_TICKS
            clears++
        }
        return stopped
    }

    fun report(): String = "Humax cluster push: active=${output.active} keepalives=$keepalives " +
        "clears=$clears clearRetries=$clearRetries pendingClearTicks=$pendingClearTicks"

    companion object {
        private const val KEEPALIVE_TICKS = 5
        private const val CLEAR_RETRY_TICKS = 3

        // Application policy, not firmware constants: allow sparse updates and brief reroutes.
        // Explicit NoRouteSet/Arrived still end immediately; a dead source expires after two minutes.
        fun route(nanoTime: () -> Long = System::nanoTime) = HumaxHudRouteState(nanoTime,
            staleRouteNs = 120_000_000_000L, emptyListHideNs = 8_000_000_000L)
    }
}

package com.shilapi.xcertplay.hud

import android.content.Context
import com.shilapi.xcertplay.iap2.wire.Iap2Frame

/**
 * Nonblocking boundary between phone control messages and the Humax cluster output.
 * Replaces the former BYD HUD/cluster dispatch: CarPlay route guidance now goes
 * only to [HumaxClusterBridge] (VHAL TBT + TP road name).
 */
object HumaxNavigationOutputs {
    private val humax = NavigationOutputWorker("qplay-humax-cluster-input", HumaxClusterBridge::clear)

    fun start(context: Context) {
        val app = context.applicationContext
        humax.start { HumaxClusterBridge.initialize(app) }
    }

    internal fun onFrame(frame: Iap2Frame) {
        if (frame.messageId != HumaxHudRouteState.ROUTE_GUIDANCE_UPDATE &&
            frame.messageId != HumaxHudRouteState.ROUTE_GUIDANCE_MANEUVER_UPDATE) return
        // Iap2Frame is immutable and defensively copies its payload.
        humax.submit { HumaxClusterBridge.onFrame(frame) }
    }

    /** Best effort while alive; Android does not guarantee callbacks before force-stop. */
    fun endNow() { humax.clear() }

    fun report(): String = HumaxClusterBridge.report()

    fun selfCheck(): String = HumaxClusterBridge.selfCheck()
}

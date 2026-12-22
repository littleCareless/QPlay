package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import android.content.Context
import android.util.Log
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 把 CarPlay 指引送到起亚/现代（HKMC）车机仪表。
 *
 * 依赖 [HumaxVhalWriter]：`/vendor/bin/vhal_prop_set` 在不在决定这条通道是否可用。
 * 自带开关 [HumaxOutputSettings]，默认打开（K5 为目标车型）；无 vhal_prop_set 时仅干跑。
 */
internal object HumaxClusterBridge {
    private const val TAG = "QPlay-HumaxCluster"

    private val lock = Any()
    private val outputLock = Any()
    private val route = HumaxClusterPush.route()
    private var output = HumaxClusterOutput(HumaxVhalWriter())
    private var push = HumaxClusterPush(output)
    @Volatile private var outputReport = "Humax writes: idle"
    private var receivedFrames = 0L
    private var previousFrameNs = 0L
    private var parseGapMs = 0L
    private var dispatcher = outputDispatcher(push, output)
    private fun outputDispatcher(push: HumaxClusterPush, output: HumaxClusterOutput) = LatestHumaxGuidanceWorker(
        apply = { guidance, tick, current -> synchronized(outputLock) {
            try {
                if (tick) push.tick(guidance, current)
                else if (guidance != null) push.publish(guidance, current)
            } finally {
                if (HumaxClusterBridge.push === push) outputReport = push.report() + "; " + output.report()
            }
        } },
        clear = { synchronized(outputLock) {
            try { push.stop() } finally {
                if (HumaxClusterBridge.push === push) outputReport = push.report() + "; " + output.report()
            }
        } },
    )
    private var context: Context? = null
    private var tickStarted = false
    private var guidanceQueued = false

    /** 车机上有 vhal_prop_set 才算支持。 */
    fun available(): Boolean = HumaxVhalWriter.isAvailable()

    fun initialize(appContext: Context) = synchronized(lock) {
        if (context != null) return@synchronized
        context = appContext.applicationContext
        if (!available()) {
            // 没有 vhal_prop_set（例如在手机上调试）：不启定时器、不写任何属性，
            // 只保留 iAP2 解析与干跑日志，用来验证映射。
            Log.i(TAG, "未找到 /vendor/bin/vhal_prop_set：起亚仪表通道不启用，仅干跑（[DRY] 日志）")
            return@synchronized
        }
        if (!tickStarted) {
            tickStarted = true
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "qplay-humax-cluster").apply { isDaemon = true }
            }.scheduleAtFixedRate(::tick, 1, 1, TimeUnit.SECONDS)
        }
        Log.i(TAG, "起亚仪表输出就绪（/vendor/bin/vhal_prop_set 存在）")
    }

    fun onFrame(frame: Iap2Frame) = synchronized(lock) {
        val now = System.nanoTime()
        if (previousFrameNs != 0L) parseGapMs = (now - previousFrameNs) / 1_000_000
        previousFrameNs = now
        receivedFrames++
        when (route.accept(frame.messageId, frame.payload)) {
            HumaxHudRouteChange.GUIDANCE -> {
                if (available() && context != null) refreshLocked() else dryRunLocked()
            }
            HumaxHudRouteChange.CLEAR -> {
                if (available() && context != null) endLocked() else drySig = null
            }
            HumaxHudRouteChange.NONE -> Unit
        }
    }

    /** 上一次干跑的内容，用于去重。 */
    private var drySig: String? = null

    /**
     * 干跑：车机上没有 vhal_prop_set 时（例如在手机上调试），
     * 把「本应推给仪表的值」按真实编码算出来并记日志，用来验证 iAP2 -> MCAN 映射。
     * 不产生任何 shell 调用、不写任何属性。
     */
    private fun dryRunLocked() {
        val apple = route.currentApple() ?: run { drySig = null; return }
        val mcan = HumaxMcanTable.mcan(apple.type)
        val dist = apple.distanceMeters.coerceAtLeast(0)
        val unit: Int; val over: Int; val under: Int
        if (dist >= 1000) { unit = 1; over = dist / 1000; under = (dist % 1000) / 100 }
        else { unit = 0; over = dist; under = 0 }
        val sig = "$mcan|$dist|${apple.road}|${apple.arrivalEpochSeconds}"
        if (sig == drySig) return
        drySig = sig
        Log.i(TAG, "[DRY] iap2=%d -> mcan=0x%02x(%s) dist=%dm -> SCALE=%d OVER=%d UNDER=%d road=%s eta=%s"
            .format(apple.type, mcan, HumaxMcanTable.name(mcan), dist, unit, over, under,
                apple.road.ifEmpty { "-" }, apple.arrivalEpochSeconds ?: "-"))
    }

    fun clear() = synchronized(lock) {
        route.clear()          // 先断源，避免 tick 又把指引拉回来
        endLocked()
    }

    // 指引可能因「机动点列表持续为空」而失效，开关也可能中途被关掉，所以每秒都查一次。
    private fun tick() = synchronized(lock) {
        if (context == null) return@synchronized
        val guidance = if (enabledLocked()) guidanceLocked() else null
        if (guidance == null && guidanceQueued) endLocked()
        else dispatcher.offer(guidance, tick = true)
    }

    private fun enabledLocked(): Boolean =
        context?.let { HumaxOutputSettings.enabled(it) } == true

    private fun guidanceLocked(): HumaxClusterGuidance? = route.currentApple()?.let { apple ->
        HumaxClusterGuidance(HumaxMcanTable.mcan(apple.type), apple.distanceMeters, apple.road,
            apple.remainingMeters, apple.arrivalEpochSeconds)
    }

    private fun refreshLocked() {
        if (!enabledLocked()) {
            endLocked()
            return
        }
        val apple = route.currentApple()
        if (apple == null) {
            endLocked()
            return
        }
        val mcan = HumaxMcanTable.mcan(apple.type)
        val guidance = HumaxClusterGuidance(
            mcan = mcan,
            distanceMeters = apple.distanceMeters,
            road = apple.road,
            remainingMeters = apple.remainingMeters,
            arrivalEpochSeconds = apple.arrivalEpochSeconds,
        )
        dispatcher.offer(guidance)
        if (!guidanceQueued) {
            guidanceQueued = true
            Log.i(TAG, "仪表指引已排队 iap2=${apple.type} mcan=0x%02x(%s) dist=%dm road=%s"
                .format(mcan, HumaxMcanTable.name(mcan), apple.distanceMeters, apple.road))
        }
    }

    /** App cleanup policy: clear now, then retry on three ticks unless fresh guidance takes over. */
    private fun endLocked() {
        dispatcher.stop()
        guidanceQueued = false
        Log.i(TAG, "仪表导航结束已排队")
    }

    // ────────────────────────────────────────────────────────────────
    // 平台类 NavigationCluster 的其余信号入口。
    //
    // 注意：CarPlay 的 iAP2 只提供「转向/距离/ETA/路名」，**不提供**隧道、罗盘、
    // 限速、摄像头、ADAS 帧。这些入口留给后续数据源（车机自身定位、地图 App、
    // 或从 iPhone 拿到的额外通道）驱动；没有数据源时它们不会产生任何写入。
    // ────────────────────────────────────────────────────────────────

    private fun <T> withOutput(unavailable: T, action: (HumaxClusterOutput) -> T): T {
        val target = synchronized(lock) { if (available() && enabledLocked()) output else null } ?: return unavailable
        return synchronized(outputLock) { action(target) }
    }
    fun updateTunnel(isTunnel: Boolean, remainDistanceMeters: Int, roadClass: Int = 0) =
        withOutput(Unit) { it.updateTunnel(isTunnel, remainDistanceMeters, roadClass) }
    fun updateDestination(index: Int, name: String): Boolean =
        if (index !in 0..7) false else withOutput(false) {
            HumaxVhalWriter().sendTp(HumaxClusterProperties.TP_ID_TX_CLU_NAVI, HumaxTpText.destination(index, name))
        }
    fun updateCompass(carDirectionDeg: Float): Boolean = withOutput(false) { it.updateCompass(carDirectionDeg) }
    fun updateCameraAlert(enabled: Boolean): Boolean = withOutput(false) { it.updateCameraAlert(enabled) }
    fun updateSpeedLimit(limitKph: Int, unit: Int = 0, type: Int = 0, infoType: Int = 0): Boolean =
        withOutput(false) { it.updateSpeedLimit(limitKph, unit, type, infoType) }
    fun updateWarnings(overSpeed: Boolean, nonSpeedTrap: Boolean, curveWarning: Boolean): Boolean =
        withOutput(false) { it.updateWarnings(overSpeed, nonSpeedTrap, curveWarning) }
    fun updateWarningDistance(meters: Int): Boolean = withOutput(false) { it.updateWarningDistance(meters) }
    fun sendAdasFrame(frameId: Int, payload: ByteArray): Boolean = withOutput(false) { it.sendAdasFrame(frameId, payload) }

    /**
     * 写后自检：把我们自己写进仪表的属性读回来，确认真的落地了。
     *
     * 用 `/vendor/bin/vhal_prop_get`（HIDL 直连，不走 CarService）。
     * 上车点一次就知道「是没发出去」还是「发了但仪表不认」。
     */
    fun report(): String {
        val source = synchronized(lock) { "Humax input: parsedFrames=$receivedFrames parseGapMs=$parseGapMs" }
        return source + "; " + dispatcher.report() + "; " + outputReport
    }
    fun selfCheck(): String {
        val state = report()
        if (!HumaxVhalReader.available()) return "$state; vhal_prop_get 不存在，无法自检"
        fun r(prop: Int) = HumaxVhalReader.readInt(prop)?.toString() ?: "读不到"
        val report = ("TBT_DISP_TYPE=%s(0x%02x) DIST_OVER=%s DIST_UNDER=%s SCALE=%s " +
            "TUNNEL_EXIST=%s TUNNEL_DIST=%s EST_UNIT=%s")
            .format(
                r(HumaxClusterProperties.TBT_DISP_TYPE),
                HumaxVhalReader.readInt(HumaxClusterProperties.TBT_DISP_TYPE) ?: 0,
                r(HumaxClusterProperties.TBT_DIST_OVER),
                r(HumaxClusterProperties.TBT_DIST_UNDER),
                r(HumaxClusterProperties.TBT_SCALE),
                r(HumaxClusterProperties.NAVI_TUNNEL_EXIST),
                r(HumaxClusterProperties.NAVI_TUNNEL_DISTANCE),
                r(HumaxClusterProperties.EST_UNIT),
            )
        Log.i(TAG, "自检 $report")
        return "$state; $report"
    }

    /** 测试替换 writer 并复位状态。 */
    internal fun resetForTest(writer: HumaxPropertyWriter, appContext: Context?) = synchronized(lock) {
        route.clear()
        output = HumaxClusterOutput(writer)
        push = HumaxClusterPush(output)
        dispatcher = outputDispatcher(push, output)
        outputReport = "Humax writes: idle"
        receivedFrames = 0; previousFrameNs = 0; parseGapMs = 0
        context = appContext
        guidanceQueued = false
    }
}

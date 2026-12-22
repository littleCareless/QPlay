package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import java.util.Calendar

/** 一次要下发到仪表的内容。 */
internal data class HumaxClusterGuidance(
    val mcan: Int,
    val distanceMeters: Int,
    val road: String = "",
    val remainingMeters: Long? = null,
    val arrivalEpochSeconds: Long? = null,
)

/**
 * 起亚/现代仪表导航视图的写入逻辑。
 *
 * 起亚这边要同时维护
 * 转向码 / 距离拆分 / 路名（属性 + CAN TP 标题帧）/ 到达时间四组属性，
 * 还要按「值变了才写」去抖，否则每秒会刷上百次 shell。
 */
internal class HumaxClusterOutput(target: HumaxPropertyWriter, nanoTime: () -> Long = System::nanoTime) {
    private val writer = HumaxDifferentialWriter(target, nanoTime)
    private var dirty = false
    fun report() = "Humax writes: sent=${writer.totalWrites} skipped=${writer.skipped} failed=${writer.failures} deferred=${writer.deferred} commandMs=${writer.lastWriteMs} dirty=$dirty"
    var active = false
        private set

    private var lastSignature: String? = null
    private var lastRoad: String? = null
    private var lastTpType = -1

    /** 下发一次指引；内容未变时不做任何写入。 */
    fun update(g: HumaxClusterGuidance, force: Boolean = false, current: () -> Boolean = { true }): Boolean {
        val dist = g.distanceMeters.coerceAtLeast(0)
        val signature = "${g.mcan}|$dist|${g.road}|${g.remainingMeters}|${g.arrivalEpochSeconds}"
        if (!force && !dirty && active && signature == lastSignature) return false
        writer.begin(force || !active, current, bypassRetry = !active)

        active = true // A partial activation must still be cleared on session end.
        try {
            // 距离编码（对齐固件 NavigationCluster$DistanceInfo.calculateDistance()）：
            //   >=1000m -> SCALE=1 公里，OVER=整公里，UNDER=十分位
            //   < 1000m -> SCALE=0 米，  OVER=米数，  UNDER=0
            val unit: Int
            val over: Int
            val under: Int
            if (dist >= 1000) {
                unit = 1; over = dist / 1000; under = (dist % 1000) / 100
            } else {
                unit = 0; over = dist; under = 0
            }

            writer.setInt(HumaxClusterProperties.NAVI_STATUS, NAVI_STATUS_GUIDING)
            writer.setInt(HumaxClusterProperties.NAVI_APPLIED, 1)
            writer.setInt(HumaxClusterProperties.TBT_DISP_TYPE, g.mcan)
            writer.setInt(HumaxClusterProperties.TBT_DIST_OVER, over)
            writer.setInt(HumaxClusterProperties.TBT_DIST_UNDER, under)
            writer.setInt(HumaxClusterProperties.TBT_SCALE, unit)

            val roadChanged = g.road != lastRoad
            if (force || roadChanged) {
                writer.setString(HumaxClusterProperties.TBT_SIDE_STREET, g.road)
            }
            // TP naviType is a destination/waypoint index, independent of the MCAN arrow.
            val tpType = 0
            if (force || tpType != lastTpType || roadChanged) {
                writer.sendTp(HumaxClusterProperties.TP_ID_TX_CLU_NAVI, naviTitlePayload(g.road, tpType))
            }

            writeEstimate(g.remainingMeters, g.arrivalEpochSeconds)

            dirty = !writer.end()
            if (!dirty) {
                lastSignature = signature
                lastRoad = g.road
                lastTpType = tpType
            }
            return writer.batchSuccessful > 0
        } catch (error: Exception) {
            dirty = true
            throw error
        } finally {
            writer.end()
        }
    }

    // ────────────────────────────────────────────────────────────────
    // 以下为平台类 NavigationCluster 的其余公开能力，按固件字节码 1:1 复刻。
    // ────────────────────────────────────────────────────────────────

    /**
     * 隧道。对应 `updateTunnelInfo(Z I)`。
     *
     * 字节码要点：距离默认写 **1022 哨兵**；只有「在隧道内」且 `0 <= dist <= 1021` 时才写实际距离。
     * 属性写入顺序：EXIST → ROAD_CLASS → DISTANCE。
     */
    fun updateTunnel(isTunnel: Boolean, remainDistanceMeters: Int, roadClass: Int = 0) {
        val dist = if (isTunnel && remainDistanceMeters in 0..1021) remainDistanceMeters else TUNNEL_SENTINEL
        writer.setInt(HumaxClusterProperties.NAVI_TUNNEL_EXIST, if (isTunnel) 1 else 0)
        writer.setInt(HumaxClusterProperties.NAVI_TUNNEL_ROAD_CLASS, roadClass.coerceIn(0, 7))
        writer.setInt(HumaxClusterProperties.NAVI_TUNNEL_DISTANCE, dist)
    }

    /**
     * 罗盘。对应 `updateCompass(F F)`。
     *
     * 字节码要点：车头角只在 `0 < deg < 360` 时生效，按 **22.5°** 量化成 16 方位（0..15），
     * 写入的是 `TBT_DIRECTION(557869059)` —— 这也解释了为什么早先把「转向码」写进这个属性完全没反应：
     * 它是罗盘方位，不是转向图标。
     */
    fun updateCompass(carDirectionDeg: Float): Boolean {
        val azimuth = HumaxCompassQuant.azimuthOf(carDirectionDeg) ?: return false
        return writer.setInt(HumaxClusterProperties.TBT_DIRECTION, azimuth)
    }

    /** 摄像头提示开关。对应 `updateNaviCamSettingStatus(B)`。 */
    fun updateCameraAlert(enabled: Boolean): Boolean =
        writer.setInt(HumaxClusterProperties.NAVI_CAM_ALERT_STATUS, if (enabled) 1 else 0)

    /** 限速。`unit` 见 MCAN 速度单位；`type` 为限速牌类型。 */
    fun updateSpeedLimit(limitKph: Int, unit: Int = 0, type: Int = 0, infoType: Int = 0): Boolean {
        writer.setInt(HumaxClusterProperties.SPEED_LIMIT, limitKph.coerceIn(0, 255))
        writer.setInt(HumaxClusterProperties.SPEED_LIMIT_UNIT, unit)
        writer.setInt(HumaxClusterProperties.SPEED_LIMIT_TYPE, type)
        writer.setInt(HumaxClusterProperties.SPEED_INFO_TYPE, infoType)
        return true
    }

    /** 超速/非测速陷阱/弯道警示位。 */
    fun updateWarnings(overSpeed: Boolean, nonSpeedTrap: Boolean, curveWarning: Boolean): Boolean {
        writer.setInt(HumaxClusterProperties.OVER_SPEED_ALARM, if (overSpeed) 1 else 0)
        writer.setInt(HumaxClusterProperties.NON_SPEED_TRAP, if (nonSpeedTrap) 1 else 0)
        writer.setInt(HumaxClusterProperties.CURVE_WARNING, if (curveWarning) 1 else 0)
        return true
    }

    /** 警示距离（隧道/摄像头等提前量），编码同 TBT 距离。 */
    fun updateWarningDistance(meters: Int): Boolean {
        val d = meters.coerceAtLeast(0)
        val unit: Int; val over: Int; val under: Int
        if (d >= 1000) { unit = 1; over = d / 1000; under = (d % 1000) / 100 }
        else { unit = 0; over = d; under = 0 }
        writer.setInt(HumaxClusterProperties.WARN_DIST_OVER, over)
        writer.setInt(HumaxClusterProperties.WARN_DIST_UNDER, under)
        writer.setInt(HumaxClusterProperties.WARN_DIST_SCALE, unit)
        return true
    }

    /**
     * STD ADAS 帧。对应 `sendClusterADASParser([B I)`：按帧 ID 选属性，整帧原样落下去。
     * 帧 ID -> 属性 的映射与平台类 `sADASCanMap` 一致。
     */
    fun sendAdasFrame(frameId: Int, payload: ByteArray): Boolean {
        val propertyId = HumaxClusterProperties.adasPropertyFor(frameId) ?: return false
        return writer.setBytes(propertyId, payload)
    }

    /** 结束导航时把隧道/警示/限速一起收掉，避免仪表残留。 */
    fun clearSignals() {
        writer.setInt(HumaxClusterProperties.NAVI_TUNNEL_EXIST, 0)
        writer.setInt(HumaxClusterProperties.NAVI_TUNNEL_DISTANCE, TUNNEL_SENTINEL)
        writer.setInt(HumaxClusterProperties.NAVI_TUNNEL_ROAD_CLASS, 0)
        writer.setInt(HumaxClusterProperties.SPEED_LIMIT, 0)
        writer.setInt(HumaxClusterProperties.OVER_SPEED_ALARM, 0)
        writer.setInt(HumaxClusterProperties.NON_SPEED_TRAP, 0)
        writer.setInt(HumaxClusterProperties.CURVE_WARNING, 0)
    }

    /** 结束指引：转向码打中性 0x08，距离归零，清 ETA 与 TP。 */
    fun stop(force: Boolean = false): Boolean {
        if (!active && !force) return false
        writer.begin(force = true, bypassRetry = true)
        writer.setInt(HumaxClusterProperties.NAVI_STATUS, 0)
        writer.setInt(HumaxClusterProperties.NAVI_APPLIED, 0)
        writer.setInt(HumaxClusterProperties.TBT_DISP_TYPE, HumaxMcanTable.NONE)
        writer.setInt(HumaxClusterProperties.TBT_DIST_OVER, 0)
        writer.setInt(HumaxClusterProperties.TBT_DIST_UNDER, 0)
        writer.setInt(HumaxClusterProperties.TBT_SCALE, 0)
        writer.setString(HumaxClusterProperties.TBT_SIDE_STREET, "")
        writer.sendTp(HumaxClusterProperties.TP_ID_TX_CLU_NAVI, naviTitlePayload("", 0))
        clearEstimate()
        clearSignals()
        lastSignature = null
        lastRoad = null
        lastTpType = -1
        dirty = !writer.end()
        active = false
        return true
    }

    /**
     * 到达时间 / 剩余距离。
     * 字段缺失时写**无效标记**（UNIT=15、OVER=0xFFFF、UNDER=15）；
     * 绝不写 0——0 会被仪表当成「已经到了」。
     */
    private fun writeEstimate(remainMeters: Long?, etaEpochSeconds: Long?) {
        val hasDist = remainMeters != null && remainMeters >= 0
        val hasTime = etaEpochSeconds != null && etaEpochSeconds > 0

        writer.setInt(HumaxClusterProperties.EST_TYPE, 0)
        if (hasDist) {
            val d = remainMeters!!
            val u: Int; val o: Int; val n: Int
            if (d >= 1000) { u = 1; o = (d / 1000).toInt(); n = ((d % 1000) / 100).toInt() }
            else { u = 0; o = d.toInt(); n = 0 }
            if (o > 65534 || n > 9) {
                writer.setInt(HumaxClusterProperties.EST_UNIT, 15)
                writer.setInt(HumaxClusterProperties.EST_OVER, 0xFFFF)
                writer.setInt(HumaxClusterProperties.EST_UNDER, 15)
            } else {
                writer.setInt(HumaxClusterProperties.EST_UNIT, u)
                writer.setInt(HumaxClusterProperties.EST_OVER, o)
                writer.setInt(HumaxClusterProperties.EST_UNDER, n)
            }
        } else {
            writer.setInt(HumaxClusterProperties.EST_UNIT, 15)
            writer.setInt(HumaxClusterProperties.EST_OVER, 0xFFFF)
            writer.setInt(HumaxClusterProperties.EST_UNDER, 15)
        }
        if (hasTime) {
            val cal = Calendar.getInstance().apply { timeInMillis = etaEpochSeconds!! * 1000L }
            writer.setInt(HumaxClusterProperties.EST_HOUR, cal.get(Calendar.HOUR_OF_DAY))
            writer.setInt(HumaxClusterProperties.EST_MIN, cal.get(Calendar.MINUTE))
            writer.setInt(HumaxClusterProperties.EST_FORMAT, 2)     // 24 小时制
            writer.setInt(HumaxClusterProperties.EST_TIME_TYPE, 1)  // ETA 时刻
        } else {
            clearEstimateTime()
        }
    }

    private fun clearEstimate() {
        writer.setInt(HumaxClusterProperties.EST_TYPE, 0)
        writer.setInt(HumaxClusterProperties.EST_UNIT, 15)
        writer.setInt(HumaxClusterProperties.EST_OVER, 0xFFFF)
        writer.setInt(HumaxClusterProperties.EST_UNDER, 15)
        clearEstimateTime()
    }

    private fun clearEstimateTime() {
        // Clear the stored time as well; navigation-off hides it. Do not invent an invalid-hour enum.
        writer.setInt(HumaxClusterProperties.EST_HOUR, 0)
        writer.setInt(HumaxClusterProperties.EST_MIN, 0)
        writer.setInt(HumaxClusterProperties.EST_FORMAT, 2)
        writer.setInt(HumaxClusterProperties.EST_TIME_TYPE, 1)
    }

    /** 导航标题帧：naviType 仅 0..7 合法，路名 UTF-16BE，空串补两个 0 字节。 */
    private companion object {
        /** NAVI_STATUS 引导值：kiaplay 实车为 1；若仪表无反应，A/B 试 6（aufn 盒子链路值）。 */
        const val NAVI_STATUS_GUIDING = 1
        /** 无隧道时的距离哨兵值（固件常量 0x3FE）。 */
        const val TUNNEL_SENTINEL = 1022
    }

    private fun naviTitlePayload(road: String, naviType: Int): ByteArray {
        return HumaxTpText.destination(naviType, road)
    }
}

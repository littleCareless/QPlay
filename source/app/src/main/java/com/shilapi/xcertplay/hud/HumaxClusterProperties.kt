package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

/**
 * 起亚/现代（HKMC）车机仪表导航属性。
 *
 * 起亚的 `VENDOR_CANTX_CLU_*` 需要 CAR_VENDOR_EXTENSION 特权，
 * 普通 App 拿不到，但 `/vendor/bin/vhal_prop_set` 在 untrusted_app 身份下可直接执行（真车 rc=0）。
 *
 * 属性 ID 来自固件 `android.extension.car.CarClusterManager` / `VehicleProperty`。
 * 固件里做「百度码 -> MCAN 码」转换的类是 `com.hkmc.cluster.NavigationClusterTurnType`。
 */
internal object HumaxClusterProperties {
    /** ★ 转向码写这里（固件字段 mTbtDisplayType）。**不是** TBT_DIRECTION，那个实测无效。 */
    const val TBT_DISP_TYPE = 557869057
    /** 路名。 */
    const val TBT_SIDE_STREET = 557869058
    /** 实测无效，仅保留 ID 备查。 */
    const val TBT_DIRECTION = 557869059
    const val TBT_DIST_OVER = 557869060
    const val TBT_SCALE = 557869062      // 0=米 1=公里
    const val TBT_DIST_UNDER = 557869063
    const val NAVI_APPLIED = 557869073
    const val NAVI_STATUS = 557869074

    // 到达时间 / 剩余距离（8 个属性）
    const val EST_TYPE = 557869113       // 途经点索引，0=主目的地
    const val EST_UNIT = 557869107       // 0米 1公里 2英里 3英尺 4码 15无效
    const val EST_OVER = 557869106
    const val EST_UNDER = 557869105
    const val EST_HOUR = 557869108
    const val EST_MIN = 557869109
    const val EST_FORMAT = 557869112     // 1=12h 2=24h
    const val EST_TIME_TYPE = 557869111  // 1=ETA 时刻 2=剩余时长

    // ── 警示区 / 限速 / 超速（平台类 NavigationCluster 同样会写）
    const val WARNING_ZONE1 = 557869089      // 0x21406821
    const val WARNING_ZONE2 = 557869090      // 0x21406822
    const val WARNING_ZONE3 = 557869091      // 0x21406823
    const val OVER_SPEED_ALARM = 557869092   // 0x21406824
    const val NON_SPEED_TRAP = 557869093     // 0x21406825
    const val CURVE_WARNING = 557869094      // 0x21406826
    const val SPEED_LIMIT_TYPE = 557869095   // 0x21406827
    const val SPEED_LIMIT_UNIT = 557869096   // 0x21406828
    const val SPEED_INFO_TYPE = 557869097    // 0x21406829
    const val SPEED_LIMIT = 557869104        // 0x21406830

    // ── 警示距离
    const val WARN_DIST_OVER = 557869120     // 0x21406840
    const val WARN_DIST_UNDER = 557869121    // 0x21406841
    const val WARN_DIST_SCALE = 557869122    // 0x21406842

    // ── 隧道（平台类 updateTunnelInfo 写这三个）
    const val NAVI_TUNNEL_DISTANCE = 557869124   // 0x21406844，0 用 1022 哨兵
    const val NAVI_TUNNEL_EXIST = 557869125      // 0x21406845
    const val NAVI_TUNNEL_ROAD_CLASS = 557869126 // 0x21406846

    // ── 摄像头提示开关
    const val NAVI_CAM_ALERT_STATUS = 557869127  // 0x21406847

    // ── STD ADAS 帧（byte[] 形态属性）
    //    来源 90_tables/can_all_vendor_props.csv；平台类 sendClusterADASParser([BI) 按帧 ID 选目标。
    const val ADAS_SUPPORT = 557860865        // 0x21404801
    const val ADAS_PROFILE_LONG = 561006594   // 0x21704802  ← 帧 205
    const val ADAS_PROFILE_SHORT = 561006595  // 0x21704803  ← 帧 204
    const val ADAS_PROFILE_SHORT_01 = 561006596 // 0x21704804 ← 帧 207
    const val ADAS_META = 561006597           // 0x21704805  ← 帧 206
    const val ADAS_STUB = 561006598           // 0x21704806  ← 帧 203
    const val ADAS_SEGMENT = 561006599        // 0x21704807  ← 帧 202
    const val ADAS_POSITION = 561006600       // 0x21704808  ← 帧 458

    /** 帧 ID -> 目标属性（平台类 sADASCanMap 的同一张表）。 */
    fun adasPropertyFor(frameId: Int): Int? = when (frameId) {
        202 -> ADAS_SEGMENT
        203 -> ADAS_STUB
        204 -> ADAS_PROFILE_SHORT
        205 -> ADAS_PROFILE_LONG
        206 -> ADAS_META
        207 -> ADAS_PROFILE_SHORT_01
        458 -> ADAS_POSITION
        else -> null
    }

    /** META 帧默认值（NavigationCluster.mLastMeta），收到 206 帧会被覆盖。 */
    val ADAS_META_DEFAULT = byteArrayOf(0xD4.toByte(), 0x9C.toByte(), 0xC1.toByte(), 0xFF.toByte(),
        0xFF.toByte(), 0xFF.toByte(), 0x13.toByte(), 0x40.toByte())

    // ── 源 / CAN TP
    const val HU_OPERATION_MODE = 557869075
    const val CAN_TP_CMD = 561031190
    const val TP_ID_TX_CLU_NAVI = 1179   // 0x49B
    const val OP_STATE_CARPLAY = 110
}

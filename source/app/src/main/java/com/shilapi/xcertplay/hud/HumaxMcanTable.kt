package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

/**
 * iAP2 机动点类型 -> 起亚/现代仪表 MCAN 转向码。
 *
 * 依据（本机真车实测校准，不是推测）：
 *  - 官方枚举 `protocol/40_iap2/iap2_maneuver_types.csv`（0..53 共 54 项）
 *  - 仪表词汇表 `protocol/90_tables/mcan_turn_codes.csv`（权威）
 *  - 真车读数：0x41=直行 0x42=右前方 0x43=右转 0x44=右后方
 *    0x45=左后方 0x46=左转 0x47=左前方 0x48=掉头
 *    0x60..0x6b = 环岛 12 点 / 1..11 点
 *  - **中性码是 0x08(NO_ROUTE)，不是 0x60**
 *
 * 注意 96..107 是**时钟位**，不是出口序号：第 N 个出口要按它的方位角去对。
 */
internal object HumaxMcanTable {
    const val NONE = 0x08
    const val STRAIGHT = 0x41
    const val SLIGHT_RIGHT = 0x42   // 1 点
    const val RIGHT = 0x43
    const val SHARP_RIGHT = 0x44    // 4 点
    const val SHARP_LEFT = 0x45     // 8 点
    const val LEFT = 0x46
    const val SLIGHT_LEFT = 0x47    // 11 点
    const val U_TURN = 0x48
    const val ROUNDABOUT = 0x60     // 12 点 = 直行穿过
    const val DEST = 0x70
    const val FWY_EXIT = 0xa3       // 高速出口
    const val FERRY = 0xb0          // 上船/隧道/收费站

    /**
     * 环岛出口号偏移。
     *
     * AUFN 盒子那条链路实测：盒子发 EXIT_4，实际是第 3 个出口（它把入口环道算作第 1 个），
     * 主机侧要 -1。**DiPlay 是直接解析 iPhone 的 iAP2**，没有盒子这道转换，
     * 因此默认 0（按 Apple 原义）。真车若整体偏一格，改成 -1。
     */
    @Volatile var roundaboutExitOffset: Int = 0

    /**
     * 第 n 个出口 -> 时钟位码。右行国家环岛逆时针，进环岛时右手边是第 1 个出口：
     * 1 -> 3 点(0x63 右转)、2 -> 12 点(0x60 直行)、3 -> 9 点(0x69 左转)、4 -> 6 点(0x66 掉头)。
     * 四条已被真车读数交叉验证（0x60/0x63/0x66/0x69 ↔ 直行/右转/掉头/左转）。
     */
    fun roundaboutExit(exit: Int): Int = when (exit) {
        in Int.MIN_VALUE..0 -> ROUNDABOUT   // 刚进环岛还没到出口
        1 -> 0x63
        2 -> ROUNDABOUT
        3 -> 0x69
        4 -> 0x66
        else -> ROUNDABOUT                  // 5 个以上出口无几何信息，退回通用环岛位
    }

    /** iAP2 ManeuverType（0..53）-> MCAN 转向码，全枚举覆盖。 */
    fun mcan(type: Int): Int = when (type) {
        in 28..46 -> roundaboutExit(type - 27 + roundaboutExitOffset)
        8 -> FWY_EXIT
        15, 16, 17 -> FERRY
        0, 3, 5, 9, 11, 51 -> STRAIGHT
        1, 20 -> LEFT
        2, 21 -> RIGHT
        47 -> SHARP_LEFT
        48 -> SHARP_RIGHT
        13, 22, 49, 52 -> SLIGHT_LEFT
        14, 23, 50, 53 -> SLIGHT_RIGHT
        4, 18, 26 -> U_TURN
        6, 7, 19 -> ROUNDABOUT
        10, 12, 24, 25, 27 -> DEST
        else -> NONE
    }

    fun name(code: Int): String = when (code) {
        NONE -> "无路线"; STRAIGHT -> "直行"; SLIGHT_RIGHT -> "右前方"; RIGHT -> "右转"
        SHARP_RIGHT -> "右后方"; SHARP_LEFT -> "左后方"; LEFT -> "左转"; SLIGHT_LEFT -> "左前方"
        U_TURN -> "掉头"; ROUNDABOUT -> "环岛12点"; DEST -> "终点"
        FWY_EXIT -> "高速出口"; FERRY -> "上船/隧道"
        in 0x61..0x6b -> "环岛${code - 0x60}点"
        else -> "0x%02x".format(code)
    }
}

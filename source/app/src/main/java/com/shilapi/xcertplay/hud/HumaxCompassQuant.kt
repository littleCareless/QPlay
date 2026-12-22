package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

/**
 * 车头角 -> 仪表罗盘方位。
 *
 * **口径来自固件平台类 `NavigationCluster.updateCompass(FF)` 的反汇编**（f6_datasources §1.2）：
 *
 * ```
 * 输入校验  0 < dir < 360
 * dir < 11.25 或 dir >= 348.75  -> azimuth = 0
 * 否则  sector  = (int)(((360 - dir) + 11.25) / 22.5)   // 16 扇区
 *       azimuth = sector * 3                            // 0,3,6,...,45
 * ```
 *
 * 两个容易踩的点（都已在这里处理）：
 *  1. 平台内部做了 `360 - dir` —— **仪表罗盘是逆时针定义**。
 *     所以直接把 GPS bearing（顺时针、正北 0）传进来，**不要再自己减 360**，
 *     减两次等于没减或反向。
 *  2. 写出的值域是 **0..45 步进 3**，不是 0..15 的扇区号。
 *
 * 抽成独立对象，是为了让「发送端」与「去重端」用同一套口径，
 * 否则会出现「方位其实变了但去重算出来没变」的多余或漏发。
 */
internal object HumaxCompassQuant {
    const val STEP_DEGREES = 22.5f
    const val HALF_STEP = 11.25f
    const val WRAP_DEGREES = 348.75f
    const val SECTORS = 16
    const val STEP_VALUE = 3

    /** 越界/无效输入返回 null（对应固件 `if-lez` / `if-gez` 守卫，此值不写属性）。 */
    fun azimuthOf(degrees: Float): Int? {
        if (degrees.isNaN()) return null
        if (degrees <= 0f || degrees >= 360f) return null
        if (degrees < HALF_STEP || degrees >= WRAP_DEGREES) return 0
        // 360 - dir：仪表逆时针；+11.25 做半扇区对齐，使正北落在 0 号扇区中央
        val sector = (((360f - degrees) + HALF_STEP) / STEP_DEGREES).toInt() % SECTORS
        return sector * STEP_VALUE
    }

    /** 方位名，仅用于日志可读性。 */
    fun sectorName(azimuth: Int): String = when (azimuth) {
        0 -> "北"
        9, 12 -> "东北"
        18, 21 -> "东"
        27, 30 -> "东南"
        33, 36 -> "南"
        39, 42 -> "西南"
        45 -> "西"
        else -> "方位$azimuth"
    }
}

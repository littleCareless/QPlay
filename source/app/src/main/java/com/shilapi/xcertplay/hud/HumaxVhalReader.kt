package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import android.util.Log

/**
 * 读取车机 VHAL 属性（`/vendor/bin/vhal_prop_get`）。
 *
 * 这些工具直接链接 `android.hardware.automotive.vehicle@2.0.so`，走 HIDL 直连 VHAL，
 * **不经过 CarService**，所以不需要 CAR_VENDOR_EXTENSION 权限。
 *
 * 输出格式（从二进制 strings 还原）：
 * ```
 * #### prop = [557875251], area = [0], value = [1]      // int32
 * #### prop = [557869057], area = [0], value = [1.000000] // float
 * ```
 *
 * SELinux 下 shell 域可能被拒，所以先直连、失败再退到 `su -c`。
 */
internal object HumaxVhalReader {
    private const val TAG = "QPlay-HumaxVhalRd"
    private const val VPG = "/vendor/bin/vhal_prop_get"
    private const val VPM = "/vendor/bin/vhal_prop_monitor"

    private val VALUE = Regex("""value\s*=\s*\[\s*(-?\d+(?:\.\d+)?)\s*]""")

    fun available(): Boolean = runCatching { java.io.File(VPG).exists() }.getOrDefault(false)

    fun monitorAvailable(): Boolean = runCatching { java.io.File(VPM).exists() }.getOrDefault(false)

    /** 解析一条 vhal_prop_get 输出；无 value 字段返回 null。抽出来便于单测。 */
    internal fun parseValue(output: String?): Int? {
        val raw = output?.let { VALUE.find(it)?.groupValues?.get(1) } ?: return null
        return raw.toDoubleOrNull()?.toInt()
    }

    /** 读一次整数属性；读不到返回 null。 */
    fun readInt(propertyId: Int, area: Int = 0): Int? =
        parseValue(exec("$VPG $propertyId $area"))

    /** 读一次浮点属性（某些属性是 float，用整数读会截断）。 */
    fun readFloat(propertyId: Int, area: Int = 0): Float? {
        val out = exec("$VPG $propertyId $area") ?: return null
        return VALUE.find(out)?.groupValues?.get(1)?.toFloatOrNull()
    }

    /**
     * 先直连，被 SELinux 拒绝再试 `su -c`。
     * 两条都失败时返回 null（调用方据此判定「读不了」而不是「读到 0」）。
     */
    private fun exec(command: String): String? {
        if (!available()) return null
        val args = command.split(' ')
        return HumaxVhalTool.execute(args.first(), *args.drop(1).toTypedArray())?.output
            ?.takeIf { VALUE.containsMatchIn(it) }
    }
}

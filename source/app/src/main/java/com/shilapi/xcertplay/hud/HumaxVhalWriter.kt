package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import android.util.Log

/** 起亚仪表属性写入边界；测试可替换实现。 */
internal interface HumaxPropertyWriter {
    fun setInt(propertyId: Int, value: Int): Boolean
    fun setString(propertyId: Int, value: String): Boolean
    /** byte[] 形态属性（ADAS 帧等）。 */
    fun setBytes(propertyId: Int, value: ByteArray): Boolean
    fun sendTp(tpId: Int, payload: ByteArray): Boolean
}

/**
 * 经 `/vendor/bin/vhal_prop_set` 写 `VENDOR_CANTX_CLU_*`。
 *
 * 这些属性要 CAR_VENDOR_EXTENSION 特权，普通 App 拿不到；但该调测二进制在
 * untrusted_app 身份下可直接执行（真车实测 rc=0），所以走 `sh -c` 调它绕开权限门。
 */
internal class HumaxVhalWriter : HumaxPropertyWriter {
    override fun setInt(propertyId: Int, value: Int): Boolean =
        exec("$VPS $propertyId 0 $value")

    override fun setString(propertyId: Int, value: String): Boolean =
        exec("$VPS $propertyId 0 ${quote(value)}")

    override fun setBytes(propertyId: Int, value: ByteArray): Boolean {
        if (value.isEmpty()) return exec("$VPS $propertyId 0")
        val sb = StringBuilder("$VPS $propertyId 0")
        for (b in value) sb.append(' ').append(b.toInt() and 0xFF)
        return exec(sb.toString())
    }

    /** TP 帧：[u32 BE id][u32 BE len][payload]，走 vhal_prop_set 的 byte[] 形态。 */
    override fun sendTp(tpId: Int, payload: ByteArray): Boolean {
        val n = payload.size
        val sb = StringBuilder("$VPS ${HumaxClusterProperties.CAN_TP_CMD} 0")
        for (i in 0 until 8 + n) {
            val b = when {
                i < 4 -> (tpId ushr (24 - 8 * i)) and 0xFF
                i < 8 -> (n ushr (24 - 8 * (i - 4))) and 0xFF
                else -> payload[i - 8].toInt() and 0xFF
            }
            sb.append(' ').append(b)
        }
        return exec(sb.toString())
    }

    private fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /**
     * 必须看退出码：`sh -c` 总能启动，二进制不存在或没权限时只是子进程非 0 退出，
     * 不会抛异常——只打命令行会永远「看起来成功」。
     */
    private fun exec(cmd: String): Boolean {
        // Commands are generated locally; retain shell quoting for the road-name argument.
        if (!isAvailable()) return false
        val result = HumaxVhalTool.run(listOf("/system/bin/sh", "-c", cmd))
        if (result?.exitCode != 0) Log.w(TAG, "VHAL write failed/timeout prop=${cmd.split(' ').getOrNull(1)}")
        return result?.exitCode == 0
    }

    companion object {
        private const val TAG = "QPlay-HumaxVhal"
        private const val VPS = "/vendor/bin/vhal_prop_set"

        /** 二进制在才认为该车机支持起亚仪表通道。 */
        fun isAvailable(): Boolean = runCatching { java.io.File(VPS).exists() }.getOrDefault(false)
    }
}

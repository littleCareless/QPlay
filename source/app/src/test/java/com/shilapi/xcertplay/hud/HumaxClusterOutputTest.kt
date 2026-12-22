package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 记录写入的假 writer。 */
private class FakeHumaxWriter : HumaxPropertyWriter {
    val ints = LinkedHashMap<Int, Int>()
    val strings = LinkedHashMap<Int, String>()
    var lastTp: Pair<Int, ByteArray>? = null
    val bytes = LinkedHashMap<Int, ByteArray>()
    override fun setInt(propertyId: Int, value: Int): Boolean { ints[propertyId] = value; return true }
    override fun setString(propertyId: Int, value: String): Boolean { strings[propertyId] = value; return true }
    override fun sendTp(tpId: Int, payload: ByteArray): Boolean { lastTp = tpId to payload; return true }
    override fun setBytes(propertyId: Int, value: ByteArray): Boolean { bytes[propertyId] = value; return true }
}

class HumaxClusterOutputTest {
    private val writer = FakeHumaxWriter()
    private val output = HumaxClusterOutput(writer)

    @Test fun `米级距离写 OVER 米数且 SCALE 为 0`() {
        output.update(HumaxClusterGuidance(mcan = HumaxMcanTable.LEFT, distanceMeters = 350, road = "长白山东路"))
        assertEquals(0, writer.ints[HumaxClusterProperties.TBT_SCALE])
        assertEquals(350, writer.ints[HumaxClusterProperties.TBT_DIST_OVER])
        assertEquals(0, writer.ints[HumaxClusterProperties.TBT_DIST_UNDER])
        assertEquals(HumaxMcanTable.LEFT, writer.ints[HumaxClusterProperties.TBT_DISP_TYPE])
        assertEquals(1, writer.ints[HumaxClusterProperties.NAVI_STATUS])
    }

    @Test fun `公里级距离写整数公里与十分位`() {
        output.update(HumaxClusterGuidance(mcan = HumaxMcanTable.RIGHT, distanceMeters = 7394))
        assertEquals(1, writer.ints[HumaxClusterProperties.TBT_SCALE])
        assertEquals(7, writer.ints[HumaxClusterProperties.TBT_DIST_OVER])
        assertEquals(3, writer.ints[HumaxClusterProperties.TBT_DIST_UNDER])
    }

    @Test fun `转向码绝不写到 TBT_DIRECTION`() {
        output.update(HumaxClusterGuidance(mcan = HumaxMcanTable.U_TURN, distanceMeters = 10))
        assertFalse(writer.ints.containsKey(HumaxClusterProperties.TBT_DIRECTION))
    }

    @Test fun `内容不变时不重复写`() {
        val g = HumaxClusterGuidance(HumaxMcanTable.STRAIGHT, 120, "a")
        assertTrue(output.update(g))
        assertFalse("第二次相同内容不应再写", output.update(g))
    }

    @Test fun `结束用中性码 0x08 并清空路名`() {
        output.update(HumaxClusterGuidance(HumaxMcanTable.LEFT, 500, "某路"))
        assertTrue(output.active)
        assertTrue(output.stop())
        assertEquals(HumaxMcanTable.NONE, writer.ints[HumaxClusterProperties.TBT_DISP_TYPE])
        assertEquals(0, writer.ints[HumaxClusterProperties.NAVI_STATUS])
        assertEquals("", writer.strings[HumaxClusterProperties.TBT_SIDE_STREET])
        assertFalse(output.active)
    }

    @Test fun `缺字段时写无效标记而不是 0`() {
        output.update(HumaxClusterGuidance(HumaxMcanTable.LEFT, 100))
        assertEquals(15, writer.ints[HumaxClusterProperties.EST_UNIT])
        assertEquals(0xFFFF, writer.ints[HumaxClusterProperties.EST_OVER])
        assertEquals(15, writer.ints[HumaxClusterProperties.EST_UNDER])
    }

    @Test fun `有到达时间时写时分与24小时制`() {
        output.update(HumaxClusterGuidance(HumaxMcanTable.LEFT, 100, "", 5200, 1_793_440_100))
        assertEquals(1, writer.ints[HumaxClusterProperties.EST_UNIT])
        assertEquals(5, writer.ints[HumaxClusterProperties.EST_OVER])
        assertEquals(2, writer.ints[HumaxClusterProperties.EST_UNDER])
        assertEquals(2, writer.ints[HumaxClusterProperties.EST_FORMAT])
        assertEquals(1, writer.ints[HumaxClusterProperties.EST_TIME_TYPE])
        assertTrue(writer.ints.containsKey(HumaxClusterProperties.EST_HOUR))
    }

    @Test fun `TP 标题帧带 0xF4 与 UTC-16BE 路名`() {
        output.update(HumaxClusterGuidance(HumaxMcanTable.LEFT, 100, "A路"))
        val (id, payload) = writer.lastTp!!
        assertEquals(HumaxClusterProperties.TP_ID_TX_CLU_NAVI, id)
        assertEquals(0xF4, payload[0].toInt() and 0xFF)
        assertArrayEquals("A路".toByteArray(Charsets.UTF_16BE), payload.copyOfRange(2, payload.size))
    }

    // ── 平台类 NavigationCluster 其余能力（字节码复刻）

    @Test fun `无隧道时距离写 1022 哨兵`() {
        output.updateTunnel(isTunnel = false, remainDistanceMeters = 0)
        assertEquals(1022, writer.ints[HumaxClusterProperties.NAVI_TUNNEL_DISTANCE])
        assertEquals(0, writer.ints[HumaxClusterProperties.NAVI_TUNNEL_EXIST])
    }

    @Test fun `隧道内用实际距离`() {
        output.updateTunnel(isTunnel = true, remainDistanceMeters = 800, roadClass = 3)
        assertEquals(800, writer.ints[HumaxClusterProperties.NAVI_TUNNEL_DISTANCE])
        assertEquals(1, writer.ints[HumaxClusterProperties.NAVI_TUNNEL_EXIST])
        assertEquals(3, writer.ints[HumaxClusterProperties.NAVI_TUNNEL_ROAD_CLASS])
    }

    @Test fun `隧道距离超范围回落到哨兵`() {
        output.updateTunnel(isTunnel = true, remainDistanceMeters = 5000)
        assertEquals(1022, writer.ints[HumaxClusterProperties.NAVI_TUNNEL_DISTANCE])
    }

    @Test fun `罗盘按固件口径量化_写 TBT_DIRECTION`() {
        output.updateCompass(0f);    assertEquals(null, writer.ints[HumaxClusterProperties.TBT_DIRECTION])
        output.updateCompass(360f);  assertEquals(null, writer.ints[HumaxClusterProperties.TBT_DIRECTION])
        output.updateCompass(22.5f); assertEquals(45, writer.ints[HumaxClusterProperties.TBT_DIRECTION])
        output.updateCompass(90f);   assertEquals(36, writer.ints[HumaxClusterProperties.TBT_DIRECTION])
        output.updateCompass(180f);  assertEquals(24, writer.ints[HumaxClusterProperties.TBT_DIRECTION])
        output.updateCompass(350f);  assertEquals(0, writer.ints[HumaxClusterProperties.TBT_DIRECTION])
        // 绝不能写到 CLU_AZIMUTH 之类的历史属性
        assertFalse(writer.ints.containsKey(557869110))
    }

    @Test fun `ADAS 帧按帧号落到对应属性`() {
        val payload = byteArrayOf(1, 2, 3, 4)
        assertTrue(output.sendAdasFrame(202, payload))
        assertArrayEquals(payload, writer.bytes[HumaxClusterProperties.ADAS_SEGMENT])
        assertTrue(output.sendAdasFrame(206, payload))
        assertArrayEquals(payload, writer.bytes[HumaxClusterProperties.ADAS_META])
        assertTrue(output.sendAdasFrame(458, payload))
        assertArrayEquals(payload, writer.bytes[HumaxClusterProperties.ADAS_POSITION])
        assertFalse("未知帧号不应写入", output.sendAdasFrame(999, payload))
    }

    @Test fun `限速与警示位写入`() {
        output.updateSpeedLimit(80, unit = 0, type = 1)
        assertEquals(80, writer.ints[HumaxClusterProperties.SPEED_LIMIT])
        assertTrue(output.updateWarnings(overSpeed = true, nonSpeedTrap = false, curveWarning = true))
        assertEquals(1, writer.ints[HumaxClusterProperties.OVER_SPEED_ALARM])
        assertEquals(0, writer.ints[HumaxClusterProperties.NON_SPEED_TRAP])
        assertEquals(1, writer.ints[HumaxClusterProperties.CURVE_WARNING])
    }

    @Test fun `警示距离按公里米拆分`() {
        output.updateWarningDistance(1500)
        assertEquals(1, writer.ints[HumaxClusterProperties.WARN_DIST_SCALE])
        assertEquals(1, writer.ints[HumaxClusterProperties.WARN_DIST_OVER])
        assertEquals(5, writer.ints[HumaxClusterProperties.WARN_DIST_UNDER])
    }

    @Test fun `结束导航时隧道与警示一起收掉`() {
        output.update(HumaxClusterGuidance(HumaxMcanTable.LEFT, 300, "某隧道"))   // stop() 只在指引生效时动作
        output.updateTunnel(true, 300)
        output.updateWarnings(true, true, true)
        output.stop()
        assertEquals(1022, writer.ints[HumaxClusterProperties.NAVI_TUNNEL_DISTANCE])
        assertEquals(0, writer.ints[HumaxClusterProperties.NAVI_TUNNEL_EXIST])
        assertEquals(0, writer.ints[HumaxClusterProperties.OVER_SPEED_ALARM])
    }
}

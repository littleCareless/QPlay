package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 仪表映射回归护栏。期望值全部来自真车实测：
 * 0x41=直行 0x42=右前方 0x43=右转 0x44=右后方 0x45=左后方 0x46=左转 0x47=左前方 0x48=掉头
 * 0x60..0x6b=环岛 12/1..11 点；0x08=无路线（中性码）
 */
class HumaxMcanTableTest {
    @After fun reset() { HumaxMcanTable.roundaboutExitOffset = 0 }

    @Test fun `基础转向按实测码表映射`() {
        assertEquals(HumaxMcanTable.STRAIGHT, HumaxMcanTable.mcan(0))
        assertEquals(HumaxMcanTable.LEFT, HumaxMcanTable.mcan(1))
        assertEquals(HumaxMcanTable.RIGHT, HumaxMcanTable.mcan(2))
        assertEquals(HumaxMcanTable.STRAIGHT, HumaxMcanTable.mcan(3))
        assertEquals(HumaxMcanTable.U_TURN, HumaxMcanTable.mcan(4))
        assertEquals(HumaxMcanTable.SLIGHT_LEFT, HumaxMcanTable.mcan(13))
        assertEquals(HumaxMcanTable.SLIGHT_RIGHT, HumaxMcanTable.mcan(14))
        assertEquals(HumaxMcanTable.SHARP_LEFT, HumaxMcanTable.mcan(47))
        assertEquals(HumaxMcanTable.SHARP_RIGHT, HumaxMcanTable.mcan(48))
    }

    @Test fun `环岛出口用时钟位而不是出口序号`() {
        assertEquals(0x63, HumaxMcanTable.mcan(28))   // EXIT_1 -> 3 点
        assertEquals(0x60, HumaxMcanTable.mcan(29))   // EXIT_2 -> 12 点
        assertEquals(0x69, HumaxMcanTable.mcan(30))   // EXIT_3 -> 9 点
        assertEquals(0x66, HumaxMcanTable.mcan(31))   // EXIT_4 -> 6 点
    }

    @Test fun `环岛回绕与进环岛都落回通用环岛位`() {
        assertEquals(HumaxMcanTable.ROUNDABOUT, HumaxMcanTable.mcan(46))  // EXIT_19
        assertEquals(HumaxMcanTable.ROUNDABOUT, HumaxMcanTable.mcan(6))
        assertEquals(HumaxMcanTable.ROUNDABOUT, HumaxMcanTable.mcan(7))
    }

    @Test fun `偏移量可切换以兼容盒子加一的编号`() {
        assertEquals(0x69, HumaxMcanTable.mcan(30))
        HumaxMcanTable.roundaboutExitOffset = -1
        assertEquals(0x69, HumaxMcanTable.mcan(31))   // EXIT_4 减 1 后按第 3 个出口
        assertEquals(0x63, HumaxMcanTable.mcan(29))   // EXIT_2 减 1 后按第 1 个出口
    }

    @Test fun `补过漏的枚举都有归宿`() {
        assertEquals(HumaxMcanTable.FWY_EXIT, HumaxMcanTable.mcan(8))    // OFF_RAMP
        assertEquals(HumaxMcanTable.FERRY, HumaxMcanTable.mcan(15))
        assertEquals(HumaxMcanTable.FERRY, HumaxMcanTable.mcan(16))
        assertEquals(HumaxMcanTable.FERRY, HumaxMcanTable.mcan(17))
        assertEquals(HumaxMcanTable.DEST, HumaxMcanTable.mcan(12))
    }

    @Test fun `0到53全枚举都有确定结果且不落中性码`() {
        for (type in 0..53) {
            assertNotEquals("type=$type 落到了中性码", HumaxMcanTable.NONE, HumaxMcanTable.mcan(type))
        }
        assertEquals(HumaxMcanTable.NONE, HumaxMcanTable.mcan(200))
    }

    @Test fun `转向码必须落在仪表认识的码位上`() {
        val known = buildSet {
            addAll(listOf(0x08, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x70, 0xa3, 0xb0))
            addAll(0x60..0x6b)
        }
        for (type in 0..53) {
            val code = HumaxMcanTable.mcan(type)
            assertEquals("type=$type -> 0x%02x 不在词表内".format(code), true, code in known)
        }
    }
}

package com.andrerinas.openheadunit.humax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 日夜判定真值表：偏好 0 自动 / 1 白天 / 2 夜间；读不到返回 null 不乱翻。 */
class HumaxNightValueTest {
    @Test
    fun fixedPreferenceWins() {
        assertEquals(false, HumaxPlatform.nightValue(1, sensor = 1, autoLight = 2))
        assertEquals(true, HumaxPlatform.nightValue(2, sensor = 0, autoLight = 0))
    }

    @Test
    fun autoDarkSignals() {
        assertEquals(true, HumaxPlatform.nightValue(0, sensor = 1, autoLight = 0))
        assertEquals(true, HumaxPlatform.nightValue(0, sensor = 0, autoLight = 2))
        assertEquals(true, HumaxPlatform.nightValue(0, sensor = null, autoLight = 2))
        assertEquals(true, HumaxPlatform.nightValue(0, sensor = 1, autoLight = null))
    }

    @Test
    fun autoDayNeedsBothClear() {
        assertEquals(false, HumaxPlatform.nightValue(0, sensor = 0, autoLight = 0))
        assertEquals(false, HumaxPlatform.nightValue(0, sensor = 0, autoLight = 1))
        assertNull(HumaxPlatform.nightValue(0, sensor = 0, autoLight = null))
        assertNull(HumaxPlatform.nightValue(0, sensor = null, autoLight = 0))
    }

    @Test
    fun unreadableOrInvalidIsNull() {
        assertNull(HumaxPlatform.nightValue(0, sensor = null, autoLight = null))
        assertNull(HumaxPlatform.nightValue(0, sensor = 0, autoLight = 3))
        assertNull(HumaxPlatform.nightValue(9, sensor = 1, autoLight = 2))
    }
}

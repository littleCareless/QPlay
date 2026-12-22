package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import org.junit.Assert.*
import org.junit.Test

class HumaxClusterFastUpdateTest {
    private class Writer : HumaxPropertyWriter {
        val ints = mutableListOf<Pair<Int, Int>>()
        var titles = 0
        var strings = 0
        var failAll = false
        var fail: Int? = null
        var failTitle = false
        var afterWrite: (() -> Unit)? = null
        override fun setInt(propertyId: Int, value: Int): Boolean {
            ints += propertyId to value
            afterWrite?.invoke()
            return !failAll && propertyId != fail
        }
        override fun setString(propertyId: Int, value: String): Boolean { strings++; return !failAll }
        override fun sendTp(tpId: Int, payload: ByteArray): Boolean { titles++; return !failAll && !failTitle }
        override fun setBytes(propertyId: Int, value: ByteArray) = true
        fun reset() { ints.clear(); titles = 0; strings = 0 }
    }
    private val first = HumaxClusterGuidance(HumaxMcanTable.LEFT, 80, "Road", 5000, 1_793_440_100)
    @Test fun onlyDistanceIntegerChangesFrom80To79AndExplicitZeroIsPreserved() {
        val writer = Writer()
        val output = HumaxClusterOutput(writer)
        output.update(first)
        writer.reset()
        assertTrue(output.update(first.copy(distanceMeters = 79)))
        assertEquals(listOf(HumaxClusterProperties.TBT_DIST_OVER to 79), writer.ints)
        assertEquals(0, writer.titles)
        assertEquals(0, writer.strings)
        writer.reset()
        output.update(first.copy(distanceMeters = 0))
        assertEquals(listOf(HumaxClusterProperties.TBT_DIST_OVER to 0), writer.ints)
    }
    @Test fun failedDistanceRemainsDirtyAndRetriesOnlyThatPropertyAfterBackoff() {
        val writer = Writer().apply { fail = HumaxClusterProperties.TBT_DIST_OVER }
        var now = 0L
        val output = HumaxClusterOutput(writer) { now }
        output.update(first)
        writer.reset()
        output.update(first)
        assertTrue(writer.ints.isEmpty()) // no rapid retry, successful fields stay cached
        now += 200_000_000L
        writer.fail = null
        assertTrue(output.update(first))
        assertEquals(listOf(HumaxClusterProperties.TBT_DIST_OVER to 80), writer.ints)
        writer.reset()
        assertFalse(output.update(first))
        assertTrue(writer.ints.isEmpty())
    }
    @Test fun failedTitleIsRetriedWithoutRepeatingSuccessfulDistanceOrRoadWrites() {
        val writer = Writer().apply { failTitle = true }
        var now = 0L
        val output = HumaxClusterOutput(writer) { now }
        output.update(first)
        writer.reset()
        now += 200_000_000L
        writer.failTitle = false
        output.update(first)
        assertTrue(writer.ints.isEmpty())
        assertEquals(0, writer.strings)
        assertEquals(1, writer.titles)
    }
    @Test fun supersededBatchStopsBetweenToolCallsAndNextSnapshotFinishes() {
        val writer = Writer()
        val output = HumaxClusterOutput(writer)
        var current = true
        writer.afterWrite = { current = false }
        output.update(first, current = { current })
        assertEquals(1, writer.ints.size)
        assertEquals(0, writer.titles)
        writer.afterWrite = null
        writer.reset()
        output.update(first.copy(mcan = HumaxMcanTable.RIGHT, distanceMeters = 10))
        assertTrue(writer.ints.contains(HumaxClusterProperties.TBT_DISP_TYPE to HumaxMcanTable.RIGHT))
        assertFalse(writer.ints.contains(HumaxClusterProperties.TBT_DISP_TYPE to HumaxMcanTable.LEFT))
        assertTrue(writer.ints.contains(HumaxClusterProperties.TBT_DIST_OVER to 10))
        assertEquals(1, writer.titles)
    }
    @Test fun encodedEquivalentDistancesDoNotSuppressTheKeepaliveForever() {
        val writer = Writer()
        val push = HumaxClusterPush(HumaxClusterOutput(writer))
        push.publish(first.copy(distanceMeters = 1100))
        writer.reset()
        repeat(5) {
            val guidance = first.copy(distanceMeters = 1110 + it)
            push.publish(guidance)
            push.tick(guidance)
        }
        assertEquals(1, writer.ints.count { it == HumaxClusterProperties.NAVI_STATUS to 1 })
        assertEquals(1, writer.titles)
    }
    @Test fun unitBoundaryKeepsAllDistanceFieldsAndEndClearsImmediatelyDespiteRetryBackoff() {
        val writer = Writer()
        val output = HumaxClusterOutput(writer)
        output.update(first.copy(distanceMeters = 999))
        writer.reset()
        output.update(first.copy(distanceMeters = 1100))
        assertEquals(listOf(HumaxClusterProperties.TBT_DIST_OVER to 1,
            HumaxClusterProperties.TBT_DIST_UNDER to 1, HumaxClusterProperties.TBT_SCALE to 1), writer.ints)
        writer.fail = HumaxClusterProperties.NAVI_STATUS
        output.update(first.copy(distanceMeters = 1101), force = true)
        writer.fail = null
        writer.reset()
        output.stop()
        assertTrue(writer.ints.contains(HumaxClusterProperties.NAVI_STATUS to 0))
        assertTrue(writer.ints.contains(HumaxClusterProperties.TBT_DIST_OVER to 0))
    }
    @Test fun changingDistancesStillRefreshNavigationStatusPeriodically() {
        val writer = Writer()
        val push = HumaxClusterPush(HumaxClusterOutput(writer))
        push.publish(first)
        writer.reset()
        repeat(5) {
            val guidance = first.copy(distanceMeters = 79 - it)
            push.publish(guidance)
            push.tick(guidance)
        }
        assertEquals(1, writer.ints.count { it == HumaxClusterProperties.NAVI_STATUS to 1 })
        assertEquals(1, writer.titles)
    }

    @Test fun fullKeepaliveHonorsFailureCooldownButEndAlwaysAttemptsClear() {
        val writer = Writer().apply { failAll = true }
        val output = HumaxClusterOutput(writer) { 0L }
        output.update(first)
        writer.reset()
        assertFalse(output.update(first, force = true))
        assertTrue(writer.ints.isEmpty())
        assertEquals(0, writer.titles)
        assertEquals(0, writer.strings)
        output.stop()
        assertTrue(writer.ints.contains(HumaxClusterProperties.NAVI_STATUS to 0))
    }

}

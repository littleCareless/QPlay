package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

import org.junit.Assert.*
import org.junit.Test

/** Record the actual property/TP calls: a transient navigation-off must not hide in final values. */
class HumaxClusterPushTest {
    private class Recorder : HumaxPropertyWriter {
        val ints = mutableListOf<Pair<Int, Int>>()
        val strings = mutableListOf<Pair<Int, String>>()
        val tp = mutableListOf<ByteArray>()
        override fun setInt(propertyId: Int, value: Int): Boolean { ints += propertyId to value; return true }
        override fun setString(propertyId: Int, value: String): Boolean { strings += propertyId to value; return true }
        override fun setBytes(propertyId: Int, value: ByteArray) = true
        override fun sendTp(tpId: Int, payload: ByteArray): Boolean { tp += payload.copyOf(); return true }
        fun reset() { ints.clear(); strings.clear(); tp.clear() }
    }
    private val writer = Recorder()
    private val output = HumaxClusterOutput(writer)
    private val push = HumaxClusterPush(output)
    private val first = HumaxClusterGuidance(HumaxMcanTable.LEFT, 350, "第一条路", 5200, 1_793_440_100)
    private val clear = byteArrayOf(0xf4.toByte(), 0, 0, 0)

    @Test fun fiveSecondKeepaliveNeverWritesNavigationOffOrEmptyTitle() {
        push.publish(first)
        writer.reset()
        repeat(15) { push.tick(first) }
        assertEquals(3, writer.ints.count { it == HumaxClusterProperties.NAVI_STATUS to 1 })
        assertFalse(writer.ints.any { it == HumaxClusterProperties.NAVI_STATUS to 0 })
        assertFalse(writer.ints.any { it == HumaxClusterProperties.NAVI_APPLIED to 0 })
        assertFalse(writer.ints.any { it == HumaxClusterProperties.TBT_DISP_TYPE to HumaxMcanTable.NONE })
        assertEquals(3, writer.tp.size)
        assertTrue(writer.tp.all { it.contentEquals(HumaxTpText.destination(0, first.road)) })
        assertTrue(output.active)
    }

    @Test fun endClearsArrowDistancesTitleAndStoredEtaAndReallyRetriesThreeTimes() {
        push.publish(first)
        writer.reset()
        assertTrue(push.stop())
        repeat(8) { push.tick(null) }
        assertEquals(4, writer.ints.count { it == HumaxClusterProperties.NAVI_STATUS to 0 })
        for (id in listOf(HumaxClusterProperties.TBT_DIST_OVER, HumaxClusterProperties.TBT_DIST_UNDER,
            HumaxClusterProperties.TBT_SCALE, HumaxClusterProperties.EST_HOUR, HumaxClusterProperties.EST_MIN))
            assertEquals(4, writer.ints.count { it == id to 0 })
        assertEquals(4, writer.ints.count { it == HumaxClusterProperties.TBT_DISP_TYPE to 8 })
        assertEquals(4, writer.strings.count { it == HumaxClusterProperties.TBT_SIDE_STREET to "" })
        assertEquals(4, writer.tp.size)
        writer.tp.forEach { assertArrayEquals(clear, it) }
        assertFalse(output.active)
    }

    @Test fun aNewRouteCancelsAllOldClearRetries() {
        push.publish(first)
        push.stop()
        val next = first.copy(mcan = HumaxMcanTable.RIGHT, road = "新路线", distanceMeters = 100)
        push.publish(next)
        writer.reset()
        repeat(10) { push.tick(next) }
        assertTrue(output.active)
        assertFalse(writer.ints.any { it == HumaxClusterProperties.NAVI_STATUS to 0 })
        assertEquals(2, writer.tp.size)
        writer.tp.forEach { assertArrayEquals(HumaxTpText.destination(0, next.road), it) }
    }

    @Test fun unchangedRouteRestoredBeforeNextTickIsNotErasedByOldEnd() {
        push.publish(first)
        push.stop()
        push.publish(first)
        writer.reset()
        repeat(5) { push.tick(first) }
        assertEquals(listOf(HumaxClusterProperties.NAVI_STATUS to 1),
            writer.ints.filter { it.first == HumaxClusterProperties.NAVI_STATUS })
        assertTrue(output.active)
    }

    @Test fun aMissingEtaDoesNotKeepThePreviousRoutesTime() {
        push.publish(first)
        writer.reset()
        push.publish(first.copy(arrivalEpochSeconds = null))
        assertTrue(writer.ints.contains(HumaxClusterProperties.EST_HOUR to 0))
        assertTrue(writer.ints.contains(HumaxClusterProperties.EST_MIN to 0))
        assertFalse(writer.ints.contains(HumaxClusterProperties.NAVI_STATUS to 0))
    }

    @Test fun staleGuidanceEndsOnceAndCannotBeResurrectedByKeepalive() {
        var now = 0L
        val route = HumaxClusterPush.route(nanoTime = { now })
        route.accept(0x5202, byteArrayOf(0,6,0,1,0,7, 0,5,0,3,1))
        route.accept(0x5201, byteArrayOf(0,5,0,1,1, 0,8,0,10,0,0,0,100, 0,6,0,13,0,7))
        fun current() = route.currentApple()?.let {
            HumaxClusterGuidance(HumaxMcanTable.mcan(it.type), it.distanceMeters, it.road)
        }
        push.publish(checkNotNull(current()))
        repeat(119) { now += 1_000_000_000; push.tick(current()) }
        assertTrue(output.active)
        writer.reset()
        repeat(12) { now += 1_000_000_000; push.tick(current()) }
        assertFalse(output.active)
        assertEquals(4, writer.ints.count { it == HumaxClusterProperties.NAVI_STATUS to 0 })
        assertFalse(writer.ints.contains(HumaxClusterProperties.NAVI_STATUS to 1))
    }

    @Test fun aBriefEmptyManeuverListDuringRerouteDoesNotBlankTheCluster() {
        var now = 0L
        val route = HumaxClusterPush.route { now }
        route.accept(0x5202, byteArrayOf(0,6,0,1,0,7, 0,5,0,3,1))
        val guidance = byteArrayOf(0,5,0,1,1, 0,8,0,10,0,0,0,100, 0,6,0,13,0,7)
        route.accept(0x5201,guidance)
        fun current() = route.currentApple()?.let {
            HumaxClusterGuidance(HumaxMcanTable.mcan(it.type),it.distanceMeters,it.road)
        }
        push.publish(checkNotNull(current()))
        writer.reset()
        route.accept(0x5201,byteArrayOf(0,5,0,1,5, 0,4,0,13))
        repeat(6) { now += 1_000_000_000;push.tick(current()) }
        assertTrue(output.active)
        route.accept(0x5201,guidance)
        push.publish(checkNotNull(current()))
        assertFalse(writer.ints.contains(HumaxClusterProperties.NAVI_STATUS to 0))
    }
}

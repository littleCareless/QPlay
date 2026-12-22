package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.
import org.junit.Assert.*
import org.junit.Test
class HumaxTpTextTest {
    @Test fun destinationAndWaypointsUseActualIndicesRatherThanTurnBits() {
        assertArrayEquals(byteArrayOf(0xf4.toByte(),0,0x53,0x17,0x4e,0xac.toByte()),HumaxTpText.destination(0,"北京"))
        for(i in 1..7) assertEquals(i,HumaxTpText.destination(i,"路")[1].toInt())
    }
    @Test fun clearAndNulAreExactlyTwoZeroTextBytes() {
        assertArrayEquals(byteArrayOf(0xf4.toByte(),0,0,0),HumaxTpText.destination(0,""))
        assertArrayEquals(HumaxTpText.destination(0,""),HumaxTpText.destination(0,"\u0000"))
    }
    @Test fun lengthCapDoesNotSplitSurrogatesOrAddTerminator() {
        val text="a".repeat(126)+"🚗"
        val frame=HumaxTpText.destination(0,text)
        assertEquals(254,frame.size)
        assertEquals("a".repeat(126),frame.copyOfRange(2,frame.size).toString(Charsets.UTF_16BE))
        assertEquals(256,HumaxTpText.destination(0,"a".repeat(500)).size)
    }
    @Test(expected=IllegalArgumentException::class) fun invalidIndexRejected() { HumaxTpText.destination(8,"目的地") }
}

package com.andrerinas.openheadunit.humax
import org.junit.Assert.*
import org.junit.Test

class HumaxKeyRouterTest {
    private val router = HumaxKeyRouter()
    private fun key(code: Int = 231, down: Boolean, at: Long = 10, time: Long = at, repeat: Int = 0,
        long: Boolean = false, cancel: Boolean = false, device: Int = 0) = router.accept(
        HumaxKeyRouter.Input(code, down, at, time, repeat, long, cancel, device))
    @Test fun syntheticLongPressThenRepeatAndUpInvokesSiriOnlyOnce() {
        assertNull(key(down = true))
        assertEquals(HumaxKeyRouter.Action.SIRI, key(down = true, time = 810, long = true, repeat = 1))
        assertNull(key(down = true, time = 910, long = true, repeat = 2))
        assertNull(key(down = false, time = 1010))
    }
    @Test fun shortPressInvokesOnReleaseAndOrphanReleaseDoesNothing() {
        assertNull(key(down = false, time = 80))
        assertNull(key(down = true))
        assertEquals(HumaxKeyRouter.Action.SIRI, key(down = false, time = 80))
        assertNull(key(down = false, time = 80))
    }
    @Test fun timedLongReleaseFallbackDoesNotNeedSyntheticDown() {
        key(down = true)
        assertEquals(HumaxKeyRouter.Action.SIRI, key(down = false, time = 1100))
    }
    @Test fun canceledPressDoesNotInvokeSiri() {
        key(down = true)
        assertNull(key(down = false, time = 1200, cancel = true))
    }
    @Test fun heldMediaAndDuplicateDownsNeverSkipSeveralTracks() {
        assertEquals(HumaxKeyRouter.Action.NEXT, key(274, true))
        assertNull(key(274, true))
        assertNull(key(274, true, repeat = 1))
        assertNull(key(274, false))
        assertEquals(HumaxKeyRouter.Action.NEXT, key(274, true, at = 20))
    }
    @Test fun firmwareChannelKeysArePlayPauseOnlyInThisProfile() {
        assertEquals(HumaxKeyRouter.Action.PLAY_PAUSE, key(166, true))
        assertEquals(HumaxKeyRouter.Action.PLAY_PAUSE, key(167, true))
    }
    @Test fun callKeysAndPreviousHaveExplicitActions() {
        assertEquals(HumaxKeyRouter.Action.ANSWER_OR_DIAL, key(5, true))
        assertEquals(HumaxKeyRouter.Action.END, key(6, true))
        assertEquals(HumaxKeyRouter.Action.PREVIOUS, key(275, true))
    }
    @Test fun nativeVolumeModeHomePowerMuteAreNeverOwned() {
        for (code in listOf(24,25,164,26,110,3)) {
            assertNull(key(code,true)); assertNull(key(code,false))
        }
    }
    @Test fun independentDevicesAndNewPressAfterMissingUpAreNotLost() {
        key(down = true, device = 1)
        key(down = true, device = 2)
        assertEquals(HumaxKeyRouter.Action.SIRI, key(down = false, time = 50, device = 1))
        assertEquals(HumaxKeyRouter.Action.SIRI, key(down = false, time = 50, device = 2))
        key(down = true)
        key(down = true, at = 100)
        assertEquals(HumaxKeyRouter.Action.SIRI, key(down = false, at = 100, time = 150))
    }
    @Test fun resetDropsAnOldSessionPress() {
        key(down = true);router.reset();assertNull(key(down=false,time=900))
    }
    @Test fun aCompleteDelayedBroadcastCannotRepeatAForegroundSiriPress() {
        key(down=true)
        assertEquals(HumaxKeyRouter.Action.SIRI,key(down=false,time=80))
        assertNull(key(down=true))
        assertNull(key(down=false,time=80))
        key(down=true,at=1000)
        assertEquals(HumaxKeyRouter.Action.SIRI,key(down=false,at=1000,time=1080))
    }
    @Test fun longSiriAndMediaPressesAreDeduplicatedAcrossBothDeliveryOrders() {
        assertEquals(HumaxKeyRouter.Action.SIRI,key(down=true,long=true,repeat=1,time=810))
        assertNull(key(down=false,time=1000))
        assertNull(key(down=true))
        assertNull(key(down=true,long=true,repeat=1,time=810))
        assertNull(key(down=false,time=1000))
        assertEquals(HumaxKeyRouter.Action.NEXT,key(274,true,at=2000))
        assertNull(key(274,false,at=2000,time=2080))
        assertNull(key(274,true,at=2000))
        assertNull(key(274,false,at=2000,time=2080))
    }
    @Test fun canceledPressCannotReappearAsALateBroadcast() {
        key(down=true)
        key(down=false,time=80,cancel=true)
        assertNull(key(down=true))
        assertNull(key(down=false,time=80))
    }
    @Test fun vendorZeroDownTimeDoesNotDisableAllPressesAfterTheFirst() {
        for (time in listOf(1000L,2000L,3000L)) {
            assertNull(key(down=true,at=0,time=time))
            assertEquals(HumaxKeyRouter.Action.SIRI,key(down=false,at=0,time=time+80))
            assertNull(key(down=true,at=0,time=time))
            assertNull(key(down=false,at=0,time=time+80))
        }
    }
}

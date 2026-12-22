package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.
import org.junit.Assert.*
import org.junit.Test
class HumaxVhalToolTest {
    @Test fun aStalledToolIsTerminatedWithinTheDeadline() {
        val start=System.nanoTime()
        assertNull(HumaxVhalTool.run(listOf("/bin/sh","-c","exec sleep 5"),60))
        assertTrue("Tool must not wait for HAL forever",(System.nanoTime()-start)/1_000_000<2_000)
    }
    @Test fun positionalArgumentsCannotBecomeShellCommands() {
        val text="$(false); ' literal"
        val result=HumaxVhalTool.run(listOf("/usr/bin/printf","%s",text))!!
        assertEquals(0,result.exitCode);assertEquals(text,result.output)
    }
    @Test fun runawayToolOutputIsRejected() {
        assertNull(HumaxVhalTool.run(listOf("/bin/sh","-c","printf '%20000s' x")))
        assertNull(HumaxVhalTool.execute("/missing/humaxplay-vhal-tool","1","0"))
    }
}

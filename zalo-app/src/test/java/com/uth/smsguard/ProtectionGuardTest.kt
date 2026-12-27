package com.uth.smsguard

import org.junit.Assert.*
import org.junit.Test

class ProtectionGuardTest {
    private val granted = GuardState.ACCESS or GuardState.LINK

    @Test fun neverGrantedOrStoppedIsNotTampering() {
        assertEquals(0,GuardState.loss(0,0))
        assertEquals(0,GuardState.loss(granted,granted))
        assertEquals(0,GuardState.flags(false,true,true,true))
        assertEquals(0,GuardState.loss(0,granted))
    }
    @Test fun lossAndRecoveryDistinguishDisconnectFromRevocation() {
        assertEquals(GuardState.LINK,GuardState.loss(granted,GuardState.ACCESS))
        assertEquals(GuardState.ACCESS,GuardState.loss(granted,0))
        assertEquals(GuardState.OVERLAY,GuardState.loss(granted or GuardState.OVERLAY,granted))
        assertEquals(0,GuardState.loss(GuardState.ACCESS,granted))
        assertEquals(GuardState.ACCESS or GuardState.OVERLAY,
            GuardState.loss(granted or GuardState.OVERLAY,0))
    }
    @Test fun noGuessingFromPackageSubstringsOrUnknownOwnership() {
        assertTrue(GuardState.sensitive("com.vnid"))
        assertTrue(GuardState.sensitive("com.VCB"))
        assertTrue(GuardState.sensitive("com.mservice.momotransfer"))
        assertFalse(GuardState.sensitive("com.VCB.fake"))
        assertFalse(GuardState.sensitive("com.example.bank"))
        assertFalse(GuardState.suspicious(5,4,true,true))
        assertFalse(GuardState.suspicious(5,5,true,true))
        assertFalse(GuardState.suspicious(5,6,false,true))
        assertFalse(GuardState.suspicious(5,6,true,false))
        assertTrue(GuardState.suspicious(5,6,true,true))
    }
    @Test fun suppressDuplicateBurstsButAllowWarningsAfterCooldown() {
        val gate=GuardState.Cooldown()
        assertTrue(gate.allow(100))
        assertFalse(gate.allow(200))
        assertFalse(gate.allow(30099))
        assertTrue(gate.allow(30100))
    }
    @Test fun foregroundCoverMayStealFocusButBackgroundSplitScreenIsNotASignal() {
        assertTrue(GuardState.foreground(true,false,false))
        assertTrue(GuardState.foreground(false,true,false))
        assertFalse(GuardState.foreground(false,true,true))
        assertFalse(GuardState.foreground(false,false,false))
    }
}

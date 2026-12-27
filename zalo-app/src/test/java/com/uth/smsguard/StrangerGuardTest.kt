package com.uth.smsguard

import org.junit.Assert.*
import org.junit.Test

class StrangerGuardTest {
    @Test fun warningIsReadableAndRespectsLongerSystemPreference(){
        assertEquals(20000L,StrangerGate.readingTime(0))
        assertEquals(20000L,StrangerGate.readingTime(6500))
        assertEquals(60000L,StrangerGate.readingTime(60000))
    }
    private val gate=StrangerGate()
    @Test fun noInspectionWithoutBothChoicesOrOutsideZalo(){
        assertFalse(gate.allowed(false,true,"com.zing.zalo"))
        assertFalse(gate.allowed(true,false,"com.zing.zalo"))
        assertFalse(gate.allowed(true,true,"com.zing.zalo.fake"))
        assertFalse(gate.allowed(true,true,null))
        assertTrue(gate.allowed(true,true,"com.zing.zalo"))
    }
    @Test fun chatAndVisibleStrangerControlsAreBothRequired(){
        assertFalse(gate.enter(1,false,true,true))
        assertFalse(gate.enter(1,true,false,true))
        assertFalse(gate.enter(1,true,true,false))
        assertFalse(gate.enter(1,true,false,false))
        assertTrue(gate.enter(1,true,true,true))
    }
    @Test fun avoidRepeatsButWarnAgainAfterLeaving(){
        assertTrue(gate.enter(1,true,true,true))
        repeat(50){assertFalse(gate.enter(1,true,true,true))}
        assertFalse(gate.enter(1,true,false,false))
        assertTrue(gate.enter(1,true,true,true))
        assertTrue(gate.enter(2,true,true,true))
        gate.leave()
        assertTrue(gate.enter(2,true,true,true))
    }
}

package com.uth.smsguard

import com.uth.smsguard.platform.inbox.Decision
import org.junit.Assert.*
import org.junit.Test

class Gate15Test {
    @Test fun domainBoundariesAndIndependentRisk() {
        val d=Decision(null) { true }
        assertFalse(d.apply(null,"https://www.google.com",0).rule.urgent)
        assertTrue(d.apply(null,"https://google.com.invalid",1).rule.urgent)
        assertTrue(d.apply(null,"https://uth.edu.vn https://example.invalid",2).rule.urgent)
        assertTrue(Decision(null){false}.apply(null,"https://example.invalid/a.exe",3).rule.urgent)
        assertTrue(Decision(null){false}.apply(null,"https://vietc0mbank.invalid",4).rule.urgent)
        assertFalse(d.apply(null,"https://vnexpress.net",5).rule.urgent)
    }
    @Test fun bounds() {
        assertTrue(HybridContract.square(75f,100f))
        assertTrue(HybridContract.square(135f,100f))
        assertFalse(HybridContract.square(136f,100f))
        assertFalse(HybridContract.square(0f,0f))
    }
}

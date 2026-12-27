package com.uth.smsguard

import com.uth.smsguard.platform.inbox.Decision
import org.junit.Assert.*
import org.junit.Test

class Security19Test {
    @Test fun maskingKeepsOnlySignalsAndInvalidatesWhenEdited(){
        val editor=MaskedLinkInput()
        editor.beforeMask={host,path->if(host=="a123.invalid" && path=="/456")"v1" else null}
        val text=editor.replace("",0,0,"https://a123.invalid/456")
        assertFalse(text.contains("123"))
        assertTrue(editor.proofs(text,false).single()!!.intel)
        val d=Decision(null,UrlGate({_,_->false},{0.0},{"v1"}))
        val o=com.uth.smsguard.platform.inbox.LocalCheck.evaluate(text,false,d,
            editor.snapshot(text,false),editor.proofs(text,false)).single()
        assertTrue(o.rule.urgent)
        assertTrue(o.url.intel)
        val changed=editor.replace(text,0,text.length,"https://b.invalid")
        assertNull(editor.proofs(changed,false).single())
    }
    @Test fun exactFeedHitPrecedesModelEvenOnRedirect() {
        val seen=mutableListOf<String>()
        val engine=Decision(null,UrlGate({host,path->host=="fixture.invalid" && path=="/a?x=1"},
            {seen.add(it);0.01},{"vX"}))
        val r=engine.apply(null,"https://google.com/?next=https%3A%2F%2Ffixture.invalid%2Fa%3Fx%3D1",0)
        assertTrue(r.rule.urgent)
        assertTrue(r.url.intel)
        assertEquals("vX",r.url.version)
        assertTrue(seen.isEmpty())
        assertFalse(engine.apply(null,"https://fixture.invalid/b",1000).rule.urgent)
        assertEquals(listOf("fixture.invalid"),seen)
    }
    @Test fun feedNotSubjectToModelBudgetOrStaleInference() {
        var live=false
        var calls=0
        val engine=Decision(null,UrlGate({host,_->live && host=="test.invalid"},{calls++;0.0},{"v1"}))
        assertFalse(engine.apply(null,"http://test.invalid/login",0).url.intel)
        live=true
        assertTrue(engine.apply(null,"http://test.invalid/login",1).url.intel)
        val value=engine.apply(null,"https://a.invalid https://b.invalid https://c.invalid https://d.invalid https://test.invalid",2)
        assertTrue(value.rule.urgent)
        assertEquals(5,calls)
        val evidence=Evidence.from(value,"ZALO",1234)
        assertTrue("T1660" in evidence.mitre)
        assertTrue("1.0" in evidence.explain)
        assertFalse(evidence.payload().contains("invalid"))
        assertEquals(64,evidence.digest().length)
        assertNotEquals(evidence.digest(),evidence.copy(time=1235).digest())
    }
    @Test fun gateFallbackAndNoStaleEvidence() {
        val d=Decision(null,UrlGate({_,_->false},{0.9},{"v1"}))
        val r=d.apply(null,"https://safe.invalid",1)
        assertTrue(r.rule.urgent)
        assertEquals(0.9,r.url.score!!,0.00001)
        val clean=d.apply(null,"Chiều nay đi học",2)
        assertNull(clean.url.score)
        assertFalse(clean.url.intel)
        assertFalse(clean.rule.urgent)
        assertTrue(Evidence.guard("OVERLAY","overlap",123).mitre.contains("T1417.002"))
        assertTrue(Evidence.guard("WATCHDOG","lost",123).mitre.contains("T1629.003"))
    }
}

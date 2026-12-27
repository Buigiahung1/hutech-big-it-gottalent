package com.uth.smsguard.platform.inbox

import com.uth.smsguard.kim.LinkInspector
import org.junit.Assert.assertEquals
import org.junit.Test
import uth.antiscam.core.model.Risk

class UrlSafetyTest {
    @Test fun concealedLogin() {
        assertEquals(Risk.HIGH, LinkInspector.rawRisk("https://bank.com.vn.example.invalid/dang%2Dnhap"))
        assertEquals(Risk.HIGH, LinkInspector.rawRisk("https://bank.com.vn.example.invalid/lo\u200Bgin"))
        assertEquals(Risk.HIGH, LinkInspector.rawRisk("https://bank.vn.example.invalid/verify"))
    }
    @Test fun ordinaryDomain() {
        assertEquals(Risk.NO_SIGNAL, LinkInspector.rawRisk("https://example.com.vn/about"))
        assertEquals(Risk.NO_SIGNAL, LinkInspector.rawRisk("https://example.vn/"))
    }
}

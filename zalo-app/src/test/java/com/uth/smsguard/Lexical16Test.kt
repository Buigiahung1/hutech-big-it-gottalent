package com.uth.smsguard
import com.uth.smsguard.platform.inbox.Decision
import org.junit.Assert.*
import org.junit.Test

class Lexical16Test {
    private fun red(url:String) = Decision(null){false}.apply(null,url,0).rule.urgent
    @Test fun structuralEvidence() {
        assertTrue(red("http://example.invalid/update"))
        assertTrue(red("https://192.0.2.1"))
        assertTrue(red("https://login-check-user-bank.xyz"))
        assertTrue(red("https://tinyurl.com/verify"))
    }
    @Test fun isolatedWeakHintsAreNotEnough() {
        assertFalse(red("https://example.xyz"))
        assertFalse(red("https://bit.ly/abc"))
        assertFalse(red("https://a-b-c-d.invalid"))
        assertFalse(red("https://example.invalid/update"))
        assertFalse(red("https://google.com http://example.invalid"))
    }
}

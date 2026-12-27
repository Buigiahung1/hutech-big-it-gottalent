package com.uth.smsguard

import com.uth.smsguard.platform.inbox.Decision
import org.junit.Assert.*
import org.junit.Test

class FieldPackTest {
    @Test fun hostContract() {
        val ids = HybridContract.hostIds("www.a.vn")
        assertEquals(48, ids.size)
        assertArrayEquals(longArrayOf(3,101,50,122,114,0), ids.copyOf(6))
        assertEquals(48, HybridContract.hostIds("a".repeat(90)).size)
    }

    @Test fun rulesBeforeCorroboration() {
        val calls = mutableListOf<String>()
        val d = Decision(null) { calls.add(it); true }
        d.apply(null,"https://www.vietcombank.com.vn",0)
        assertTrue(calls.isEmpty())
        d.apply(null,"https://vietc0mbank.invalid",1)
        d.apply(null,"https://example.invalid/file.APK?x=1",2)
        d.apply(null,"https://example.invalid/a.exe",3)
        assertEquals(listOf("vietc0mbank.invalid","example.invalid","example.invalid"),calls)
    }

    @Test fun noveltyIsSessionOnly() {
        var count = 0
        val d = Decision(null) { count++; false }
        repeat(2) { d.apply(null,"http://example.invalid/login",0) }
        assertEquals(1,count)
        d.clear()
        d.apply(null,"http://example.invalid/login",1)
        assertEquals(2,count)
    }
}

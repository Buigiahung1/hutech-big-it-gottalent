package com.uth.smsguard

import org.junit.Assert.*
import org.junit.Test

class AccountRecoveryTest {
    private val data = mutableMapOf<String,String>()
    private var failNext = false
    private val accounts = Accounts(data::get) { changes ->
        changes.forEach { (key,value) -> if(value == null)data.remove(key) else data[key]=value }
        val commit = !failNext
        failNext = false
        commit
    }
    private val password = "This is a local test password"
    private val replacement = "A different local password"

    @Test fun recoveryRequiresTheUsersCodeAndRotatesIt() {
        val code = checkNotNull(accounts.register("TestUser", password))
        assertFalse(data.toString().contains(code.replace("-", "")))
        assertFalse(data.toString().contains(password))
        assertTrue(accounts.logout())
        val initial = data.toMap()
        assertNull(accounts.register("TESTUSER", replacement))
        assertNull(accounts.recover("Other", code, replacement))
        assertNull(accounts.recover("TestUser", "Q".repeat(23), replacement))
        assertNull(accounts.recover("TestUser", code, "short"))
        assertEquals(initial, data)
        val next = checkNotNull(accounts.recover("testuser", code.lowercase().replace("-", " "), replacement))
        assertNotEquals(code, next)
        assertTrue(accounts.active())
        assertTrue(accounts.logout())
        assertNull(accounts.recover("TestUser", code, password))
        assertFalse(accounts.submit("TestUser", password, false))
        assertTrue(accounts.submit("TestUser", replacement, false))
    }

    @Test fun existingCredentialsAreUnaffectedUntilExplicitSetup() {
        assertNull(accounts.issueRecovery(password))
        assertTrue(accounts.submit("oldAlias", password, true))
        val initial = data.toMap()
        assertNull(accounts.issueRecovery(replacement))
        assertEquals(initial, data)
        val code = checkNotNull(accounts.issueRecovery(password))
        assertTrue(accounts.logout())
        assertNull(accounts.issueRecovery(password))
        assertNotNull(accounts.register("separate", replacement))
        assertNull(accounts.recover("oldAlias", code, replacement))
        assertTrue(accounts.deleteCurrent())
        assertTrue(accounts.submit("OLDALIAS", password, false))
        assertTrue(accounts.deleteCurrent())
        assertTrue(data.isEmpty())
        assertNotNull(accounts.register("oldAlias", replacement))
        assertTrue(accounts.logout())
        assertNull(accounts.recover("oldAlias", code, password))
    }

    @Test fun failedResetDoesNotLoseTheOriginalPasswordOrToken() {
        val code=checkNotNull(accounts.register("local", password))
        assertTrue(accounts.logout())
        val before=data.toMap()
        failNext=true
        assertNull(accounts.recover("local", code, replacement))
        assertEquals(before,data)
        assertFalse(accounts.active())
        assertNotNull(accounts.recover("local", code, replacement))
    }
}

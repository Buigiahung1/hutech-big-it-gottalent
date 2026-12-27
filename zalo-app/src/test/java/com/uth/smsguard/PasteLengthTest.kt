package com.uth.smsguard

import com.uth.smsguard.platform.inbox.LocalCheck
import org.junit.Assert.*
import org.junit.Test

class PasteLengthTest {
    private val max = LocalCheck.MAX_CHARS

    @Test fun rejectWholePasteRatherThanDiscardTheEnd() {
        var warnings = 0
        val input = MaskedLinkInput { warnings++ }
        assertFalse(input.fits(0, 0, 0, max + 1))
        assertTrue(input.rejected)
        assertFalse(input.fits(max, 1, 2, Int.MAX_VALUE))
        assertEquals(2, warnings)
        assertTrue(input.rejected)
        assertTrue(input.fits(0, 0, 0, max))
        assertFalse(input.rejected)
    }

    @Test fun insertionRespectsSelectionAndDeletionAllowsRecovery() {
        val input = MaskedLinkInput()
        assertTrue(input.fits(max, 7, 20, 13))
        assertFalse(input.fits(max, 7, 20, 14))
        assertTrue(input.rejected)
        assertTrue(input.fits(max, 0, max, 0))
        assertFalse(input.rejected)
        assertTrue(input.fits(max - 1, 0, 0, 1))
    }
}

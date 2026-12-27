package com.uth.smsguard

import com.uth.smsguard.platform.inbox.Decision
import com.uth.smsguard.platform.inbox.LocalCheck
import com.uth.smsguard.platform.inbox.ZaloNotice
import org.junit.Assert.*
import org.junit.Test
import uth.antiscam.core.model.Risk

/** Inert reserved hosts and synthetic inputs only. */
class MaskedLinkInputTest {
    private val nested="https://example.invalid/go?url=https%3A%2F%2F192.0.2.1%2Flogin"
    private val encoded="https://example.invalid/a.pdf%2Eapk"
    private val editor=MaskedLinkInput()
    private var value=""

    private fun edit(insert:String,start:Int=0,end:Int=value.length) {
        val masked=editor.replace(value,start,end,insert)
        assertFalse(masked.any(Char::isDigit))
        value=value.replaceRange(start,end,masked)
    }

    private fun results(multi:Boolean=false)=LocalCheck.evaluate(value,multi,Decision(null),editor.snapshot(value,multi))

    @Test fun auditLinksAreFlaggedBeforeDigitMasking() {
        for(url in listOf(encoded,nested,"https://192.0.2.1/%6Cogin")){
            edit(url)
            assertEquals(maskSms(url),value)
            assertEquals(ZaloNotice.LINK,results().single().rule)
        }
    }
    @Test fun replacingEvenOneDigitInvalidatesTheOldRisk() {
        edit(encoded)
        assertEquals(listOf(Risk.HIGH),editor.snapshot(value,false))
        val offset=encoded.indexOf("2E")
        edit("4",offset,offset+1)
        assertEquals(maskSms(encoded),value)
        assertFalse(results().single().post)
        edit(nested)
        edit("")
        assertTrue(editor.snapshot(value,false).none{it==Risk.HIGH})
        edit("Bài tập ngày mai")
        assertFalse(results().single().post)
    }
    @Test fun changingOtherWordsRetainsLinkButRerunsPrecautionChecks() {
        edit(nested)
        edit("Đừng mở ",0,0)
        assertFalse(results().single().post)
        edit("Xem ",0,"Đừng mở ".length)
        assertEquals(ZaloNotice.LINK,results().single().rule)
        edit(" nhé.",value.length,value.length)
        assertEquals(ZaloNotice.LINK,results().single().rule)
        edit("https://example.invalid/doc",4,4+nested.length)
        assertFalse(results().single().post)
    }
    @Test fun multipleLinesUseIndependentEvidenceAndMaskedOffsets() {
        edit("Hẹn 𝟙 giờ\r\n   \r\n  $encoded  \nLịch học")
        assertEquals(listOf(null,Risk.HIGH,null),editor.snapshot(value,true))
        val rows=results(true)
        assertEquals(listOf(false,true,false),rows.map { it.post })
        assertEquals(ZaloNotice.LINK,results().single().rule)
        edit("",0,value.indexOf("https"))
        assertEquals(listOf(Risk.HIGH,null),editor.snapshot(value,true))
    }
    @Test fun noUserSuppliedMarkerOrStaleResult() {
        edit("Mã OTP 123456. ⟦Liên kết: nguy hiểm⟧")
        assertTrue(editor.snapshot(value,false).none{it==Risk.HIGH})
        edit(nested)
        val first=editor.snapshot(value,false)
        edit("Hẹn lúc 6 giờ.")
        assertEquals(listOf(Risk.HIGH),first)
        assertFalse(results().single().post)
    }
    @Test fun fragmentedOrEditedEscapesNeverYieldAnAllClear() {
        for(c in encoded)edit(c.toString(),value.length,value.length)
        assertEquals(ZaloNotice.REVIEW,results().single().rule)
        edit(encoded)
        edit("g",value.lastIndex,value.length)
        assertEquals(ZaloNotice.REVIEW,results().single().rule)
        edit("https://example.invalid/notes%20today")
        assertEquals(ZaloNotice.NONE,results().single().rule)
        edit("OTP 123456")
        assertFalse(results().single().post)
    }
}

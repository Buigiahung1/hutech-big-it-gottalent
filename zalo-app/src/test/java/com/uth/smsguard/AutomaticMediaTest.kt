package com.uth.smsguard

import com.uth.smsguard.platform.inbox.*
import org.junit.Assert.*
import org.junit.Test

class AutomaticMediaTest {
    @Test fun onlyActualHintsAreMarkedIncomplete(){
        for(text in listOf("[Hình ảnh]", "Đã gửi một ảnh", "[File] hopdong.pdf", "Mã QR", "📷 Ảnh", "[Photo]"))
            assertTrue(text,MediaPolicy.hint(text))
        for(text in listOf("Anh đang đến", "Ảnh hưởng sức khỏe", "Mình gửi ảnh sau nhé", "Thử quét mã QR giúp", "nội dung đã ẩn"))
            assertFalse(text,MediaPolicy.hint(text))
    }
    @Test fun requireGrantAndZaloProvider(){
        assertTrue(MediaPolicy.allowed("content","com.zing.zalo",true))
        assertFalse(MediaPolicy.allowed("content","com.zing.zalo",false))
        assertFalse(MediaPolicy.allowed("file","com.zing.zalo",true))
        assertFalse(MediaPolicy.allowed("https","com.zing.zalo",true))
        assertFalse(MediaPolicy.allowed("content","com.zing.zalo.fake",true))
        assertFalse(MediaPolicy.allowed("content",null,true))
    }
    @Test fun unknownIsNeitherFraudNorSafe(){
        assertEquals(ZaloNotice.UNSCANNED,MediaPolicy.verdict(null))
        assertEquals(ZaloNotice.MEDIA_REVIEW,MediaPolicy.verdict(ScanReport(false,true,"",qrCount=1)))
        assertEquals(ZaloNotice.IMAGE_RISK,MediaPolicy.verdict(ScanReport(true,false,"",ocrRead=true)))
        assertEquals(ZaloNotice.FILE_RISK,MediaPolicy.verdict(ScanReport(true,false,"")))
        assertNull(MediaPolicy.verdict(ScanReport(false,false,"",ocrRead=true)))
        assertEquals(Tone.YELLOW,Outcome(ZaloNotice.UNSCANNED,null,false,false).tone)
        assertFalse(ZaloNotice.UNSCANNED.urgent)
    }
}

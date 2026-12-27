package com.uth.smsguard.platform.inbox

import com.uth.smsguard.kim.LinkInspector
import org.junit.Assert.*
import org.junit.Test
import uth.antiscam.core.model.Risk

/** Synthetic regression cases, not evaluation or training data. All domains are inert. */
class PhishingAndContactTest {
    @Test fun encodedRedirectAndFragmentLogin() {
        val nested = "https://example.invalid/out?to=https%3A%2F%2F192.0.2.1%2Flogin"
        assertEquals(Risk.HIGH, LinkInspector.rawRisk(nested))
        assertEquals(ZaloNotice.LINK, Decision(null).apply(null,nested,1).rule)
        assertEquals(Risk.HIGH,LinkInspector.rawRisk("https://bank.com.vn.example.invalid/#/verify"))
        assertEquals(Risk.HIGH,LinkInspector.rawRisk("https://192.0.2.1/#/account?%6ftp=demo"))
        assertEquals(Risk.HIGH,LinkInspector.rawRisk("https://bank.example@other.invalid"))
    }

    @Test fun formattingAndPackageDisguises() {
        assertEquals(Risk.HIGH,LinkInspector.rawRisk("htt\u200Bps://192.0.2.1/%6Cogin"))
        assertEquals(Risk.HIGH,LinkInspector.rawRisk("https://192.0.2.1/app%2Eapk;download"))
        assertEquals(Risk.HIGH,LinkInspector.rawRisk("bank。com。vn。example。invalid/verify"))
        assertEquals(Risk.HIGH,LinkInspector.rawRisk("https://example.invalid/files/bill.pdf.apk"))
        assertEquals(Risk.CAUTION,LinkInspector.rawRisk("https://example.invalid/download.apk"))
    }

    @Test fun noNetworkNoVerdictFromAnOrdinaryLink() {
        listOf("https://example.invalid/intro","https://example.invalid/#/login",
            "https://example.invalid/?next=%2Fhelp",
            "https://example.invalid/?url=https%3A%2F%2Fother.invalid%2Finfo",
            "https://example.invalid/?note=https%3A%2F%2F192.0.2.1%2Flogin"
        ).forEach { assertEquals(it,Risk.NO_SIGNAL,LinkInspector.rawRisk(it)) }
        assertNull(LinkInspector.rawRisk("Thông báo: hop-dong.pdf"))
        assertNull(LinkInspector.rawRisk("hello@example.invalid"))
        assertFalse(Decision(null).apply(null,"Đừng mở https://192.0.2.1/login",1).post)
    }

    @Test fun brokenPhoneExcuseNeedsTransferAndAvoidanceOrUrgency() {
        val d=Decision(null)
        assertFalse(d.apply("a","Tớ bị mất điện thoại rồi",1000).post)
        assertFalse(d.apply("a","Không gọi video được",1300).post)
        assertFalse(d.apply("b","Chuyển khoản giúp tớ",1500).post)
        assertEquals(ZaloNotice.PAYMENT,d.apply("a","Chuyển khoản giúp tớ",1600).rule)
        assertEquals(ZaloNotice.PAYMENT,Decision(null).apply(null,
            "Mình bị mất máy, chuyển tiền gấp giúp mình",1).rule)
        assertEquals(ZaloNotice.PAYMENT,Decision(null).apply(null,
            "Mình dùng nick mới, chỉ nhắn tin thôi, chuyển khoản giúp mình",1).rule)
    }

    @Test fun doNotInferIdentityOrTransferFromExcuseAlone() {
        listOf("Máy mình hỏng camera, không gọi video được.",
            "Chỉ nhắn tin thôi, chuyển tài liệu giúp mình.",
            "Tôi không bị mất điện thoại, chuyển tiền gấp.",
            "Nếu có người nhắn bị mất máy, đừng chuyển tiền gấp.",
            "Đổi điện thoại mới rồi. Chuyển ảnh qua giúp nhé.",
            "Tài khoản mới, chuyển tiền ăn trưa như hôm qua nhé."
        ).forEach { assertFalse(it,Decision(null).apply(null,it,1).post) }
        val d=Decision(null)
        d.apply("a","Mình mất điện thoại rồi",1000)
        assertFalse(d.apply("a","Chuyển khoản ngay",121001).post)
        assertFalse(d.apply(null,"Chuyển khoản ngay",121002).post)
    }
}

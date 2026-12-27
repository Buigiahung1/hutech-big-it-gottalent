package com.uth.smsguard

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.*
import org.junit.Test

class QrPayloadTest {
    @Test fun paymentIsNotAutomaticallyFraudOrVerified() {
        for (value in listOf("00020101021238540010A0000007270120DEMO_ONLY",
            "0002010102115204000053037045802VN6304ABCD", "upi://pay?pa=DEMO_ONLY")) {
            val finding=QrPayload.inspect(value)
            assertTrue(finding.review)
            assertFalse(finding.high)
            assertTrue(finding.explanation.contains("thanh toán"))
            assertFalse(finding.toString().contains("DEMO_ONLY"))
        }
    }

    @Test fun noSecretsOrExecutablePayloadsReachTheOutput() {
        val wifi=QrPayload.inspect("WIFI:T:WPA;S:DEMO_ONLY;P:NEVER_SHOW;;")
        assertTrue(wifi.review)
        assertFalse(wifi.toString().contains("NEVER_SHOW"))
        assertFalse(wifi.toString().contains("DEMO_ONLY"))
        for (scheme in listOf("intent:", "JaVa\u200BScript:", "file:", "data:", "otpauth:")) {
            val finding=QrPayload.inspect(scheme+"NEVER_SHOW")
            assertTrue(finding.high)
            assertFalse(finding.toString().contains("NEVER_SHOW"))
        }
        assertTrue(QrPayload.inspect("sms:123?body=DEMO_ONLY").review)
    }

    @Test fun linksAndProseAreInspectedAndNeverEchoed() {
        val link=QrPayload.inspect("https://bank.example@evil.invalid/login?token=NEVER_SHOW")
        assertTrue(link.high)
        assertFalse(link.toString().contains("evil.invalid"))
        assertFalse(link.toString().contains("NEVER_SHOW"))
        assertTrue(QrPayload.inspect("Gửi mã OTP cho tôi ngay!").high)
        assertFalse(QrPayload.inspect("Chúc bạn một ngày vui.").high)
        assertFalse(QrPayload.inspect("https://example.org/news").high)
        assertTrue(QrPayload.inspect("a".repeat(9000)).review)
        assertTrue(QrPayload.inspect("").review)
    }

    @Test fun decodesNormalAndInvertedQrInOneImage() {
        val size=240
        val values=listOf("https://example.org/demo","https://192.0.2.1/login")
        val pixels=IntArray(2*size*size)
        values.forEachIndexed { index,text ->
            val qr=QRCodeWriter().encode(text,BarcodeFormat.QR_CODE,size,size)
            for(y in 0 until size)for(x in 0 until size){
                val black=qr[x,y] xor (index==1)
                pixels[y*size*2+index*size+x]=if(black)0xff000000.toInt() else -1
            }
        }
        assertEquals(values.toSet(),QrScanner.decodePixels(size*2,size,pixels).toSet())
        assertTrue(QrScanner.decodePixels(180,180,IntArray(180*180){-1}).isEmpty())
        assertTrue(QrScanner.decodePixels(Int.MAX_VALUE,10,IntArray(1)).isEmpty())
    }
}

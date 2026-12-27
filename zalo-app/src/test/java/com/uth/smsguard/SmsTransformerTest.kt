package com.uth.smsguard

import java.io.EOFException
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SmsTransformerTest {
    @Test fun pythonScoresMatchExportedAndroidModel(){
        val expected=checkNotNull(javaClass.getResourceAsStream("/sms_parity.txt"))
            .bufferedReader().useLines { it.map(String::toDouble).toList() }
        val texts=listOf("", "Mai mình đi học nhé.", "Gui ma OTP cho toi ngay [ZL-009]",
            "Bạn trúng thưởng 5000000. Vào https://example.invalid/nhan",
            "He\u0323n ga\u0323\u0306p lu\u0301c 10:30", "Đăng ký ngay ".repeat(20))
        val model=SmsTransformer(weights().inputStream())
        assertEquals(texts.size,expected.size)
        texts.forEachIndexed { index,s->assertEquals(expected[index],model.score(s),0.00001) }
    }
    private fun weights() = File("src/main/res/raw/sms_transformer.bin").readBytes()

    @Test fun malformedWeightsFailClosed() {
        val bytes=weights()
        assertThrows(EOFException::class.java) { SmsTransformer(bytes.copyOf(32).inputStream()) }
        assertThrows(IllegalArgumentException::class.java) {
            SmsTransformer((bytes + byteArrayOf(1)).inputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            SmsTransformer(bytes.clone().also { it[0]=0 }.inputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            SmsTransformer(bytes.clone().also { it[24]=0x7f; it[25]=0xc0.toByte() }.inputStream())
        }
    }

    @Test fun maskingAndDecompositionHaveTheSameTokenSemantics() {
        val model=SmsTransformer(weights().inputStream())
        assertEquals(model.score("Mã 123456"),model.score("ma 0"),1e-9)
        assertEquals(model.score("ở nhà"),model.score("o\u031B\u0309 nha\u0300"),1e-9)
        assertEquals(model.score("https://example.invalid/a"),model.score("WWW.EXAMPLE.INVALID/B"),1e-9)
        assertEquals(model.score("x ".repeat(47)),model.score("x ".repeat(47)+"unknown"),1e-9)
        assertTrue(model.score("123456") in 0.0..1.0)
    }
}

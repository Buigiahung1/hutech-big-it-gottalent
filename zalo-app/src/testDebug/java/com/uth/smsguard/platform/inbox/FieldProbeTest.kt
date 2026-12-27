package com.uth.smsguard.platform.inbox

import org.junit.Assert.*
import org.junit.Test

class FieldProbeTest {
    private fun engine(): Decision {
        val base = java.io.File(System.getProperty("uth.assets") ?: "src/main/assets")
        return Decision(LearnedRisk(base.resolve("uth2_signals.txt").inputStream(),
            base.resolve("uth2_weights.txt").inputStream(),base.resolve("support12.txt").readBytes(),
            base.resolve("intent12.txt").readBytes()))
    }

    @Test fun traceDoesNotChangeOtpDecisionOrControl() {
        for ((body, expected) in listOf("Gui ma OTP cho toi ngay [ZL-009]" to true,
            "Gui ma OTP cho toi ngay" to true, "Gửi mã OTP cho tôi ngay! [ZL-024]" to true,
            "Không chia sẻ mã OTP cho ai. [ZL-025]" to false)) {
            var normalized = 0
            val outcome = engine().evaluate("A",body,1000L) { normalized++ }
            assertEquals(engine().apply("A",body,1000L),outcome)
            assertEquals(1,normalized)
            assertNotNull(outcome.ai)
            assertFalse(outcome.failed)
            assertEquals(expected,outcome.post)
        }
    }

    @Test fun repostIsNotANewOtpRequest() {
        val delivery = Delivery()
        fun receive(key:String, stamp:Long) =
            delivery.accept(key,"A","Gui ma OTP cho toi ngay [ZL-009]",stamp,20,500,1000)
        assertEquals(Dispatch.JOINABLE,receive("first",50))
        assertEquals(Dispatch.DUPLICATE,receive("updated",50))
        assertEquals(Dispatch.JOINABLE,receive("updated",400))
    }

    @Test fun traceNeverCopiesUntrustedBodyOrAcceptsMarkerAlone() {
        assertNull(FieldProbe.child(null,"Gui ma OTP cho toi ngay [ZL-009]"))
        val masked=FieldProbe.child("e1","private [ZL-009]")!!
        assertTrue(masked.matches(Regex("""e1\.\d+:OTHER""")))
        val first=FieldProbe.child("e1","Gui ma OTP cho toi ngay [ZL-009]")!!
        val second=FieldProbe.child("e1","Gui ma OTP cho toi ngay [ZL-009]")!!
        assertTrue(first.matches(Regex("""e1\.\d+:ZL-009""")))
        assertNotEquals(first,second)
    }
}

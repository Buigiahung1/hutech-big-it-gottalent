package com.uth.smsguard.platform.inbox
import org.junit.Assert.*
import org.junit.Test

class VivoClockTest {
    @Test fun historyUsesEachSenderAndLabelsFallbackTime() {
        val result=Decision(null).apply(null,"Gui ma OTP cho toi ngay",1000)
        val zone=java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
        val midnight=java.time.Instant.parse("2026-12-26T00:00:00Z").toEpochMilli()
        val first=SessionAlert(result,"Demo",midnight,true)
        val second=SessionAlert(result,null,midnight+61000,false)
        assertEquals("Giờ gửi theo Zalo: 26/12/2026 07:00:00",first.timeLabel(zone))
        assertEquals("Nhận thông báo: 26/12/2026 07:01:01",second.timeLabel(zone))
        assertEquals("Giờ gửi theo Zalo: 26/12/2026 00:00:00",first.timeLabel(java.util.TimeZone.getTimeZone("UTC")))
        assertEquals("Giờ gửi theo Zalo: 01/01/1970 08:00:00",SessionAlert(result,null,0,true).timeLabel(zone))
        assertTrue(first.senderLabel.contains("Demo"))
        assertFalse(first.toString().contains("Demo"))
        assertEquals("Người gửi: Không xác định",second.senderLabel)
    }
    @Test fun vivoClockAndRepost() {
        val queue=Delivery()
        fun send(stamp:Long, wall:Long, posted:Long, since:Long=1000L)=
            queue.accept("n","chat","Gui ma OTP cho toi ngay [ZL-009]",stamp,since,wall,wall,posted)
        assertEquals(Dispatch.JOINABLE,send(200095,200000,199753))
        assertEquals(Dispatch.DUPLICATE,send(200095,201000,200950))
        assertEquals(Dispatch.STALE,send(201001,200000,200000))
        assertEquals(Dispatch.STALE,send(200096,200000,199753,199900))
        assertEquals(Dispatch.STALE,send(79999,200000,200000))
        assertEquals(Dispatch.STALE,send(200097,200000,200001))
    }
}

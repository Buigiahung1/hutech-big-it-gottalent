package com.uth.smsguard.platform.inbox

import com.uth.smsguard.ScanReport
import org.junit.Assert.*
import org.junit.Test

class BurstSafetyTest {
    @Test fun attachmentHintsNeverHideActionableCaptions() {
        val cases=listOf(
            "[File] bien-lai.pdf - Gui ma OTP cho toi ngay" to ZaloNotice.SECRET,
            "[File] hopdong.pdf - Chuyen tien gap, dung goi lai" to ZaloNotice.PAYMENT,
            "[File] hopdong.pdf - https://bank.example@evil.invalid/login" to ZaloNotice.LINK,
            "[File] bien-lai.pdf.apk" to ZaloNotice.ATTACHMENT
        )
        for((body,rule) in cases){
            assertTrue(MediaPolicy.hint(body))
            assertFalse(MediaPolicy.isLabelOnly(body))
            assertEquals(rule,Decision(null).apply(null,body,1000L).rule)
        }
        assertTrue(MediaPolicy.isLabelOnly("[File]"))
        assertTrue(MediaPolicy.isLabelOnly("Đã gửi một ảnh"))
        assertFalse(MediaPolicy.isLabelOnly("[Tệp] hóa đơn.pdf – Gửi mật khẩu cho tôi"))
        assertFalse(MediaPolicy.isLabelOnly("Chuyển khoản ngay"))
    }

    @Test fun saturatedLaneLeavesRoomForIndependentChatsAndRecovers() {
        val load=BurstBudget()
        val deliveries=Delivery()
        val tickets=List(2*InboxLimits.BATCH){ checkNotNull(load.acquire("A")) }
        assertNull(load.acquire("A"))
        val reserved=List(InboxLimits.PENDING-tickets.size){ checkNotNull(load.acquire("B")) }
        repeat(10000){ assertNull(load.acquire("C")) }
        assertEquals(InboxLimits.PENDING,load.size)
        load.release(tickets.first())
        val retry=checkNotNull(load.acquire("A"))
        assertEquals(Dispatch.JOINABLE,deliveries.accept("k","A","test",30,10,40,100))
        assertEquals(Dispatch.DUPLICATE,deliveries.accept("k","A","test",30,10,40,101))
        load.release(retry)
        (tickets.drop(1)+reserved).forEach(load::release)
        assertEquals(0,load.size)
        assertNotNull(load.acquire("C"))
        load.clear()
        assertEquals(0,load.size)
    }

    @Test fun gapNudgesAreCoalescedWithoutUsingTheUrgentSlot(){
        val gap=GapLimiter()
        assertTrue(gap.allow(5000L))
        repeat(2000){assertFalse(gap.allow(5001L+it))}
        assertTrue(gap.allow(5000L+InboxLimits.GAP_MS))
        gap.reset()
        assertTrue(gap.allow(5000L+InboxLimits.GAP_MS+1))
        assertNotEquals(21,InboxLimits.GAP_ID)
        assertNotEquals(23,InboxLimits.GAP_ID)
    }

    @Test fun incompletePreviewCannotOverrideMoreSeriousFileFindings(){
        val preview=ScanReport(false,false,"",ocrRead=true)
        val badFile=ScanReport(true,false,"")
        assertEquals(ZaloNotice.FILE_RISK,MediaPolicy.stronger(MediaPolicy.verdict(preview),MediaPolicy.verdict(badFile)))
        assertEquals(ZaloNotice.IMAGE_RISK,MediaPolicy.stronger(ZaloNotice.IMAGE_RISK,ZaloNotice.UNSCANNED))
        assertEquals(ZaloNotice.MEDIA_REVIEW,MediaPolicy.stronger(ZaloNotice.UNSCANNED,ZaloNotice.MEDIA_REVIEW))
        assertNull(MediaPolicy.stronger(null,null))
    }

    @Test fun textLatencyAndMediaCountsStayIndependent(){
        val stats=SessionStats().add(Observation.POSTED,35).add(Observation.MEDIA_POSTED,970)
            .add(Observation.MEDIA_CAPPED).add(Observation.TEXT_CAPPED)
        assertEquals(1,stats[Observation.MEDIA_POSTED])
        assertEquals(1,stats[Observation.POSTED])
        assertEquals(35L,stats.percentile(95))
        assertEquals(970L,stats.mediaPercentile(95))
        assertEquals(1,stats[Observation.MEDIA_CAPPED])
        assertEquals(1,stats[Observation.TEXT_CAPPED])
    }
}

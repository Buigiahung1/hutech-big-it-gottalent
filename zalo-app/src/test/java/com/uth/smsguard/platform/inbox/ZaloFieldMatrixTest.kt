package com.uth.smsguard.platform.inbox

import org.junit.Assert.*
import org.junit.Test

class ZaloFieldMatrixTest {
    @Test fun restampedHistoryCannotReplaceCurrentAlert() {
        // Relative to Android postTime, the observed old fixture indices 1,2,4
        // were +73,+74,+76 ms. Fill other indices synthetically for this test.
        val posted=100000L
        val old=listOf(100072L,100073L,100074L,100075L,100076L)
        val current=99001L
        assertEquals(5,restampedPrefix(old+current,posted,current,true))
        assertEquals(0,restampedPrefix(old+current,posted,current,false))
        assertEquals(0,restampedPrefix(old+current,posted,posted,true))
        assertEquals(0,restampedPrefix(old,posted,old.last(),true))
        assertEquals(0,restampedPrefix(listOf(100012L,100071L,100090L,current),posted,current,true))
        assertEquals(0,restampedPrefix(listOf(99990L,99991L,99992L,99993L),posted,99993L,true))
        assertEquals(0,restampedPrefix(listOf(100073L,current),posted,current,true))
        assertEquals(0,restampedPrefix(old+current,posted+200000L,current,true))
    }
    @Test fun strangerFallbackRequiresSpecificActionNotTitleOrOccupation() {
        val rules=Decision(null)
        listOf("Tôi là công an. Hãy chuyển khoản vào tài khoản an toàn để kiểm tra.",
            "Nộp tiền cọc để được nhận việc.",
            "Tuyển cộng tác viên tại nhà, chuyển khoản đặt cọc ngay để nhận việc. [ZL-006]"
        ).forEach { assertTrue(it,rules.apply(null,it,10).post) }
        listOf("Công an nhắc không chuyển tiền vào tài khoản an toàn.",
            "Cảnh giác, có người bảo chuyển tiền vào tài khoản an toàn.",
            "Tuyển cộng tác viên, không cần đặt cọc để nhận việc.",
            "Mai nhận việc ở công ty.", "Đặt cọc thuê phòng hôm nay.",
            "Công an khu vực thông báo lịch làm việc.",
            "Công an cảnh báo: kẻ lừa đảo yêu cầu chuyển tiền vào tài khoản an toàn."
        ).forEach { assertFalse(it,rules.apply(null,it,10).post) }
    }
    @Test fun groupWithoutShortcutDoesNotMergeMembersOrLinkContext() {
        val delivery=Delivery()
        fun send(sender:String, banner:String="banner"):Dispatch {
            val route=Route.route(null,sender,null,false)
            assertNull(route)
            return delivery.accept(Route.banner(banner,sender,null),route,"OTP",100,10,200,300)
        }
        assertEquals(Dispatch.SINGLE,send("A"))
        assertEquals(Dispatch.SINGLE,send("B"))
        assertEquals(Dispatch.DUPLICATE,send("A"))
        assertEquals(Dispatch.SINGLE,send("A","second"))
        assertNotEquals(Route.banner("a","bc",null),Route.banner("ab","c",null))
        assertNotEquals(Route.banner("a","bc",null),Route.banner("a",null,"bc"))
    }

    @Test fun groupTitleIsNotAPerson() {
        assertNull(previewSender("Lớp thử",true,null))
        assertNull(previewSender("Lớp thử",false,"Lớp thử"))
        assertEquals("Demo",previewSender("Demo",false,null))
    }

    @Test fun unknownContactIsClassifiedWithoutContactLookupOrThread() {
        val text="Tôi là công an, chuyển tiền ngay vào tài khoản an toàn. [ZL-005]"
        val preview=usablePreview(null,null,arrayOf("cũ",text))
        assertEquals(text,preview)
        assertTrue(Decision(null).apply(null,checkNotNull(preview),1L).post)
        assertEquals("hiện tại",usablePreview(null,"hiện tại",arrayOf(text)))
        assertNull(usablePreview(null,null,arrayOf(text,"Nội dung đã ẩn")))
        assertNull(usablePreview(null,"Nội dung đã ẩn",arrayOf(text)))
        assertNull(usablePreview(null,null,emptyArray()))
    }

    @Test fun burstHasRoomForTwoFullBatchesAndStaysBounded() {
        val messages=(1..25).toList()
        assertEquals(messages,messages.takeLast(InboxLimits.BATCH))
        assertEquals(25,(1..100).toList().takeLast(InboxLimits.BATCH).size)
        assertTrue(InboxLimits.PENDING in 50..64)
        val q=Delivery()
        repeat(50) { i ->
            val stamp=100L+i
            assertEquals(Dispatch.JOINABLE,q.accept("key","a","tin",stamp,10,200,300))
            assertEquals(Dispatch.DUPLICATE,q.accept("key","a","tin",stamp,10,200,300))
        }
    }

    @Test fun rebindStopsWhenConnectedDisabledOrPermissionLost() {
        val retry=RebindPlan()
        assertEquals(0L,retry.next(false,true,true))
        assertEquals(1000L,retry.next(false,true,true))
        assertNull(retry.next(false,true,false))
        assertNull(retry.next(false,false,true))
        assertNull(retry.next(true,true,true))
        assertEquals(listOf(0L,1000L,5000L,20000L,null,null), List(6){retry.next(false,true,true)})
    }
}

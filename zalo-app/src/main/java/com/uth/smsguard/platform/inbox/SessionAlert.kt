package com.uth.smsguard.platform.inbox

/** In-memory only. Do not include the display name in diagnostic strings. */
internal class SessionAlert(val result:Outcome,private val sender:String?,private val time:Long,private val messageTime:Boolean) {
    val senderLabel get()=sender?.let { "Tên hiển thị: $it · Chưa xác minh" }
        ?: "Người gửi: Không xác định"
    fun timeLabel(zone:java.util.TimeZone=java.util.TimeZone.getDefault()):String {
        val instant=java.time.Instant.ofEpochMilli(time).atZone(zone.toZoneId())
        return (if(messageTime)"Giờ gửi theo Zalo: " else "Nhận thông báo: ")+format.format(instant)
    }
    private companion object {
        val format=java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss",java.util.Locale.ROOT)
    }
}

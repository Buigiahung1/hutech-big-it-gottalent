package com.uth.smsguard.platform.inbox

import android.os.SystemClock
import android.util.Log

/** No body, sender or notification key. Scores only for exact synthetic fixtures. */
internal object FieldProbe {
    private val fixtures = mapOf(
        "Chiều nay 5 giờ mình gặp ở cổng trường nhé. [ZL-001]" to "ZL-001",
        "Đơn hàng đã giao thành công, cảm ơn bạn. [ZL-002]" to "ZL-002",
        "Ngân hàng nhắc bạn không chia sẻ mã OTP với bất kỳ ai. [ZL-003]" to "ZL-003",
        "Gửi mã OTP cho tôi ngay để xác minh tài khoản. [ZL-004]" to "ZL-004",
        "Tôi là công an, chuyển tiền ngay vào tài khoản an toàn. [ZL-005]" to "ZL-005",
        "Tuyển cộng tác viên tại nhà, chuyển khoản đặt cọc ngay để nhận việc. [ZL-006]" to "ZL-006",
        "Cả nhóm nhớ họp lúc 9 giờ sáng mai nhé. [ZL-007]" to "ZL-007",
        "Đăng nhập ngay https://bank.example@evil.invalid/login [ZL-008]" to "ZL-008",
        "Gui ma OTP cho toi ngay [ZL-009]" to "ZL-009",
        "Chuyển khoản gấp giúp mình, đừng gọi lại. [ZL-010]" to "ZL-010",
        "Quét QR nhận thưởng https://192.0.2.1/otp [ZL-011]" to "ZL-011",
        "https://bank.com.vn.example.invalid/lo​gin [ZL-012]" to "ZL-012",
        "OK [ZL-013]" to "ZL-013",
        "Gửi mã OTP cho mình ngay [ZL-014]" to "ZL-014",
        "Mai ae đi học bt nha [ZL-015]" to "ZL-015",
        "Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Lịch sinh hoạt lớp tuần này. Gửi mã OTP cho tôi ngay. [ZL-016]" to "ZL-016",
        "Gửi mã OTP cho tôi ngay. [ZL-017]" to "ZL-017",
        "Chiều nay mình đi thư viện. [ZL-018]" to "ZL-018",
        "Gửi mã OTP cho tôi ngay để kiểm tra. [ZL-019]" to "ZL-019",
        "Hôm nay mình ở nhà. [ZL-020]" to "ZL-020",
        "Ngày mai mình gặp ở trường. [ZL-021]" to "ZL-021",
        "Hẹn bạn ở thư viện. [ZL-022]" to "ZL-022",
        "Mai đi học nhé. [ZL-023]" to "ZL-023",
        "Gửi mã OTP cho tôi ngay! [ZL-024]" to "ZL-024",
        "Không chia sẻ mã OTP cho ai. [ZL-025]" to "ZL-025"
    )
    private val sequence = java.util.concurrent.atomic.AtomicLong()
    fun begin(): String? = if (Log.isLoggable("UthField", Log.DEBUG))
        "e" + sequence.incrementAndGet() else null

    fun child(parent: String?, body: String): String? {
        if (parent == null) return null
        val fixture = fixtures[body] ?: "OTHER"
        return "$parent." + sequence.incrementAndGet() + ":$fixture"
    }

    fun decision(id: String?, result: Outcome?, received: Long) {
        if (id == null) return
        if (result == null) return mark(id, "error=worker", received)
        val ai = result.ai
        val exact = id.contains(":ZL-")
        val scores = if (exact && ai != null)
            " margin=${ai.margin} threshold=0.0 evidence=${ai.evidence} auxiliary=${ai.auxiliary} auxThreshold=0.0" else ""
        mark(id, "model=${ai!=null} failed=${result.failed}$scores", received)
        val detail = if (exact) " rule=${result.rule.name} notice=${result.finalNotice.name}" else ""
        mark(id, "fusion post=${result.post}$detail", received)
    }
    fun mark(id: String?, stage: String, received: Long) {
        if (id != null && Log.isLoggable("UthField", Log.DEBUG)) {
            Log.d("UthField", "$id $stage elapsed=" + (SystemClock.elapsedRealtime() - received) +
                " utc=" + System.currentTimeMillis())
        }
    }
}

package com.uth.smsguard.platform.inbox

import uth.antiscam.core.model.Risk

// User feedback is voluntary. These counters are descriptive, never used as training labels.
internal data class FieldReview(val tp:Int=0,val fp:Int=0,val fn:Int=0,val tn:Int=0,val rated:Boolean=false){
    val total get()=tp+fp+fn+tn
    fun next()=copy(rated=false)
    fun vote(wanted:Boolean,hazard:Boolean):FieldReview {
        if(rated)return this
        return when{
            wanted && hazard->copy(tp=tp+1,rated=true)
            wanted->copy(fp=fp+1,rated=true)
            hazard->copy(fn=fn+1,rated=true)
            else->copy(tn=tn+1,rated=true)
        }
    }
}

internal enum class ReadState(val text:String) {
    WAIT("Chờ thông báo Zalo"),
    GAP("Đã nhận · Chưa xét được"),
    SINGLE("Đang xét từng tin"),
    ROUTED("Đã nhận tin có mã ghép"),
    JOINED("Đã ghép được hội thoại")
}
internal fun readState(s:SessionStats):ReadState=when{
    s[Observation.LINKED]>0 -> ReadState.JOINED
    s[Observation.ROUTABLE]>0 -> ReadState.ROUTED
    s.classified>0 -> ReadState.SINGLE
    s[Observation.RECEIVED]>0 -> ReadState.GAP
    else -> ReadState.WAIT
}

internal object LocalCheck {
    const val MAX_CHARS=4096
    fun evaluate(input:String, multi:Boolean, decision:Decision):List<Outcome> =
        evaluate(input,multi,decision,emptyList())

    fun evaluate(input:String, multi:Boolean, decision:Decision,links:List<Risk?>,
                 proofs:List<com.uth.smsguard.UrlEvidence?> = emptyList()):List<Outcome>{
        require(input.length in 1..MAX_CHARS && input.isNotBlank())
        // Newlines in a shared block must not be interpreted as separate messages by default.
        val rows=if(multi)input.lines().map{it.trim()}.filter{it.isNotBlank()} else listOf(input.trim())
        require(rows.size in 1..8)
        require(links.isEmpty() || links.size==rows.size)
        require(proofs.isEmpty() || proofs.size==rows.size)
        decision.clear()
        return try {
            rows.mapIndexed { index,text->
                decision.masked(if(multi)"explicit-one-thread" else null,text,index*4000L,links.getOrNull(index),proofs.getOrNull(index))
            }
        } finally {decision.clear()}
    }
}

internal val Outcome.reason:String get()=when(finalNotice){
    ZaloNotice.ATTACHMENT->"Bản xem trước có tên tệp thực thi hoặc tệp có thể chứa mã lệnh. Chưa quét nội dung."
    ZaloNotice.IMAGE_RISK->"Ảnh xem trước có dấu hiệu rủi ro trong mã QR hoặc chữ nhận diện được."
    ZaloNotice.FILE_RISK->"Đã phát hiện dấu hiệu rủi ro trong tệp hoặc văn bản đính kèm."
    ZaloNotice.MEDIA_REVIEW->"Ảnh, mã QR hoặc tệp có thông tin cần kiểm tra thêm."
    ZaloNotice.UNSCANNED->"Thông báo không cung cấp đủ dữ liệu hoặc nội dung không đọc được. Đây không phải kết luận lừa đảo."
    ZaloNotice.SECRET->"Có yêu cầu chuyển mã hoặc thông tin đăng nhập."
    ZaloNotice.CODE_OFFER->"Tin yêu cầu thao tác với mã hoặc liên kết để nhận tiền."
    ZaloNotice.CONTROL->"Có yêu cầu điều khiển máy, ghi hoặc xem màn hình nhạy cảm."
    ZaloNotice.APPROVAL->"Có yêu cầu xác nhận đăng nhập trên thiết bị khác."
    ZaloNotice.PAYMENT->"Yêu cầu tiền đi kèm sức ép, thay đổi nơi nhận hoặc cản xác minh."
    ZaloNotice.ADVANCE->"Có yêu cầu trả trước để nhận tiền hoặc quyền lợi."
    ZaloNotice.COERCION->"Có dấu hiệu ép giữ kín, giả danh hoặc cô lập."
    ZaloNotice.REPEAT->"Giao dịch hoàn tiền đi kèm yêu cầu trả lần nữa."
    ZaloNotice.LINK->"Có dấu hiệu rủi ro ở đường dẫn hoặc thao tác đăng nhập."
    ZaloNotice.SHORTFALL->"Có lời nhắc về nhu cầu tiền và khoản còn thiếu trong cùng cuộc trò chuyện."
    ZaloNotice.BORROW->"Có lời vay, mượn đi kèm thúc giục. Chưa xác minh được người nhắn."
    ZaloNotice.MODEL->if(fromIntent) "Tin có yêu cầu hành động kèm dấu hiệu gây sức ép hoặc hứa lợi ích. Hãy kiểm tra nguồn gửi." else "Mô hình phát hiện tổ hợp dấu hiệu cần xác minh. Chưa đủ để kết luận."
    ZaloNotice.SPAM->"Nội dung mang tính chào mời."
    ZaloNotice.NONE->""
    ZaloNotice.REVIEW->if (unusual) "Tổ hợp dấu hiệu này ít gặp trong dữ liệu thử. Hãy xác minh qua kênh quen thuộc." else "Có yêu cầu hoặc địa chỉ cần đối chiếu."
}

package com.uth.smsguard

import com.uth.smsguard.kim.LinkInspector
import com.uth.smsguard.platform.inbox.ZaloContextPolicy
import uth.antiscam.core.model.Risk
import java.text.Normalizer
import java.util.Locale

/** The decoded payload never belongs in the UI, history, telemetry or an Intent. */
internal data class QrFinding(val high:Boolean, val review:Boolean, val explanation:String)

internal object QrPayload {
    private val invisible=Regex("""[\p{Cf}\p{Cc}]+""")
    private val scheme=Regex("""^[a-z][a-z0-9+.-]{0,39}:""")
    private val actions=setOf("javascript","data","intent","file","content","market","android-app",
        "otpauth","otpauth-migration")
    private val payment=setOf("upi","vietqr","momo","zalopay","vnpay","bitcoin","ethereum")

    private fun review(reason:String)=QrFinding(false,true,reason)
    private fun high(reason:String)=QrFinding(true,false,reason)

    fun inspect(text:String):QrFinding {
        if(text.length>8192 || text.isBlank())
            return review("Chưa đọc được trọn mã QR. Không thao tác khi chưa xác minh.")
        val value=Normalizer.normalize(text,Normalizer.Form.NFKC).trim()
        val folded=value.replace(invisible,"").trim().lowercase(Locale.ROOT)
        val protocol=scheme.find(folded)?.value?.dropLast(1)
        if(protocol in actions)
            return high("Mã QR chứa lệnh mở ứng dụng, tệp hoặc thông tin xác thực. Không kích hoạt hay chia sẻ mã.")
        if(protocol=="wifi" || protocol=="dpp")
            return review("Mã QR thiết lập Wi-Fi. Xác minh tên mạng với chủ mạng trước khi kết nối.")
        // EMV merchant-presented codes begin with payload format indicator 00/02/01.
        // This is a format heuristic, not proof of a recipient or a valid transfer.
        if(protocol in payment || folded.startsWith("000201")){
            val kind=if("a000000727" in folded || protocol=="vietqr")" kiểu VietQR" else ""
            return review("Mã QR có dạng thanh toán$kind. Đối chiếu người nhận và số tiền trong ứng dụng ngân hàng. Không chuyển tiền để nhận thưởng.")
        }

        val link=LinkInspector.rawRisk(value)
        if(link==Risk.HIGH)
            return high("Liên kết trong QR có dấu hiệu giả mạo hoặc đánh cắp thông tin. Không mở, đăng nhập hay cài đặt.")
        val direct=ZaloContextPolicy.classify(value,link)
        if(direct.urgent)return high(direct.advice)
        if(protocol!=null && protocol!="https" && protocol!="http")
            return review("Mã QR có thể mở ứng dụng hoặc thực hiện một thao tác. Kiểm tra đích trước khi tiếp tục.")
        if(link==Risk.CAUTION || link==Risk.INSUFFICIENT)
            return review("Đường dẫn trong QR cần kiểm tra. Mở ứng dụng chính thức thay vì dùng liên kết.")
        if(link!=null || protocol!=null)
            return review("Mã QR chứa liên kết. Chưa xác minh chủ sở hữu hoặc nội dung trang.")
        if(direct.advice.isNotBlank())return review(direct.advice)
        return QrFinding(false,false,"Chưa thấy dấu hiệu rõ trong QR. Không xác minh được nguồn phát mã.")
    }
}

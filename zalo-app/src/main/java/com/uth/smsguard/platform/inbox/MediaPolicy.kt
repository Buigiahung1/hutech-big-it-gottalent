package com.uth.smsguard.platform.inbox

import com.uth.smsguard.ScanReport
import java.text.Normalizer

internal object MediaPolicy {
    private val placeholder=Regex(
        """(?i)^(?:📷|📎|🖼️?)?\s*(?:(?:đã gửi|sent)(?: một| an?| \d{1,3})? )?""" +
        """(?:\[?(?:ảnh|hình ảnh|photo|image|photos|images|mã qr|qr code)\]?|""" +
        """(?:\[(?:file|tệp|tập tin|tài liệu|document)\]|(?:file|tệp|tập tin|tài liệu|document)(?=:|$))(?:\s*:?\s*.{0,255})?)\s*[.!]?$"""
    )
    fun hint(text:CharSequence?):Boolean = text!=null && text.length in 1..320 &&
        placeholder.matches(Normalizer.normalize(text.toString().trim(),Normalizer.Form.NFC).lowercase(java.util.Locale.ROOT))
    // A hint can contain a filename and a caption; only a *bare* marker is
    // devoid of text. Do not use the permissive media hint as a text gate.
    private val filePrefix=Regex("""(?:\[(?:file|tệp|tập tin|tài liệu|document)\]|(?:file|tệp|tập tin|tài liệu|document):)""")
    fun isLabelOnly(text:String):Boolean {
        if(!hint(text))return false
        val normalized=Normalizer.normalize(text.trim(),Normalizer.Form.NFC).lowercase(java.util.Locale.ROOT)
        val marker=filePrefix.find(normalized) ?: return true
        return normalized.substring(marker.range.last+1).trim().trim(':','.','!').isBlank()
    }
    fun stronger(a:ZaloNotice?,b:ZaloNotice?):ZaloNotice? = when {
        a?.urgent==true -> a
        b?.urgent==true -> b
        a==ZaloNotice.MEDIA_REVIEW || b==ZaloNotice.MEDIA_REVIEW -> ZaloNotice.MEDIA_REVIEW
        else -> a ?: b
    }
    fun allowed(scheme:String?,provider:String?,granted:Boolean)=
        scheme=="content" && provider=="com.zing.zalo" && granted

    fun verdict(result:ScanReport?):ZaloNotice? = when {
        result==null -> ZaloNotice.UNSCANNED
        result.high && (result.qrCount>0 || result.ocrRead) -> ZaloNotice.IMAGE_RISK
        result.high -> ZaloNotice.FILE_RISK
        result.review && result.qrCount>0 -> ZaloNotice.MEDIA_REVIEW
        result.review && !result.ocrRead -> ZaloNotice.UNSCANNED
        result.review -> ZaloNotice.MEDIA_REVIEW
        else -> null
    }
}

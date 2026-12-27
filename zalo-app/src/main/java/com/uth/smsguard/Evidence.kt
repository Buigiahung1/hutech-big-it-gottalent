package com.uth.smsguard

import com.uth.smsguard.platform.inbox.Outcome
import com.uth.smsguard.platform.inbox.ZaloNotice
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale

internal class UrlGate(val lookup:(String,String)->Boolean,val estimate:(String)->Double?,val version:()->String?)

/** Keep the strongest single destination, never pool unrelated URL features. */
internal data class UrlEvidence(val lexical:Int?=null,val intel:Boolean=false,val score:Double?=null,
                               val version:String?=null,val structural:Boolean=false) {
    val red get()=intel || structural || (score ?: 0.0)>=0.5986
    val rank get()=(if(intel)1000 else if(red)100 else 0)+(lexical ?: -1)
    fun describe()=buildString {
        if(lexical==null)return@buildString
        append(" · URL: $lexical điểm")
        if(structural)append(" (quy tắc)")
        if(intel)append(" · Intel 1.0 (Bloom, có thể trùng nhầm)")
        else {
            if(version!=null)append(" · Intel 0")
            if(score!=null)append(" · ONNX "+fmt(score)+"/0.5986")
        }
    }
}
private fun fmt(v:Double)=String.format(Locale.ROOT,"%.4f",v)

/** Only generated signals, never a message, sender, filename, host or screen data.
 * The digest authenticates no identity; it is a checksum over the UTF-8 evidence string. */
internal data class Evidence(val source:String,val time:Long,val mitre:String,val explain:String,
                             val version:String?=null,val fileHash:String?=null) {
    fun summary()="ATT&CK Mobile · $mitre\n$explain"
    fun payload()=buildString {
        append("AntiScam UTH v19\nUTC: ").append(Instant.ofEpochMilli(time))
        append("\nNguồn: ").append(source).append("\n").append(summary())
        version?.let { append("\nThreat DB: ").append(it) }
        fileHash?.let { append("\nSHA-256 APK: ").append(it) }
        append("\nÁnh xạ tham khảo, không xác nhận tấn công. Điểm không phải xác suất lừa đảo.")
    }
    fun digest()=checksum(payload())
    companion object {
        fun checksum(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
        fun from(o:Outcome,source:String,time:Long=o.decidedAt):Evidence {
            o.media?.let{return it}
            val code=when(o.finalNotice){
                ZaloNotice.UNSCANNED->"Chưa đủ dữ kiện"
                ZaloNotice.ATTACHMENT,ZaloNotice.FILE_RISK->"T1660 · T1476"
                ZaloNotice.CONTROL->"T1660 · T1513"
                else->"T1660 · Phishing"
            }
            val ai=o.ai?.let {"H0 "+fmt(it.margin)+" (ngưỡng 0)"+
                if(o.fromIntent && it.auxiliary!=null)" · phụ "+fmt(it.auxiliary) else ""} ?: "H0: không có điểm"
            return Evidence(source,time,code,"${o.finalNotice.name} · "+ai+o.url.describe(),o.url.version)
        }
        fun guard(source:String,details:String,time:Long=System.currentTimeMillis())=Evidence(source,time,
            if(source=="OVERLAY")"T1417.002 · GUI Input Capture" else "T1629.003 · Disable or Modify Tools",
            "Quy tắc hệ thống · $details")
        fun apk(a:ApkForensicsAnalyzer.Result):Evidence {
            val codes=linkedSetOf("T1476")
            if("BIND_ACCESSIBILITY_SERVICE" in a.permissions || "performGlobalAction" in a.apis)codes+="T1453"
            if("RECEIVE_SMS" in a.permissions)codes+="T1636.004"
            if("SYSTEM_ALERT_WINDOW" in a.permissions)codes+="T1417.002"
            if("MediaProjection" in a.apis)codes+="T1513"
            if("DexClassLoader" in a.apis)codes+="T1407"
            if("setComponentEnabledSetting" in a.apis)codes+="T1628.001"
            return Evidence("APK",System.currentTimeMillis(),codes.joinToString(" · "),a.summary(),fileHash=a.sha256)
        }
    }
}

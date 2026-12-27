package com.uth.smsguard

import android.content.Context

/** Development spam signal only. Never used to override a safety decision. */
internal object Advisory {
    @Synchronized fun spam(c:Context,text:String):Double? {
        if(text.isBlank() || Thread.currentThread().isInterrupted)return null
        return try {
            HybridSecurityEngine.spam(c,maskSms(text.take(4096)).replace('•','0'))
                .takeIf { it.isFinite() && it in 0.0..1.0 }
        } catch(_:Exception){null}
    }
    fun label(value:Double?):String = when {
        !BuildConfig.DEBUG -> ""
        value==null -> "Transformer thử nghiệm: không có kết quả."
        else -> "Transformer đã phân tích thử nghiệm. Điểm spam không dùng để kết luận lừa đảo."
    }
}

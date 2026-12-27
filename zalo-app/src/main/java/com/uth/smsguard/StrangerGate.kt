package com.uth.smsguard

/** Only structural flags, never a conversation identifier, speaker or message. */
internal class StrangerGate {
    companion object {
        const val MIN_READ_MS=20000
        fun readingTime(systemMs:Int)=maxOf(MIN_READ_MS,systemMs).toLong()
    }
    private var warnedWindow:Int?=null
    fun allowed(consent:Boolean,protection:Boolean,pkg:CharSequence?)=
        consent && protection && pkg?.toString()=="com.zing.zalo"

    fun enter(window:Int,chat:Boolean,bar:Boolean,button:Boolean):Boolean {
        if(!chat || !bar || !button){leave();return false}
        if(warnedWindow==window)return false
        warnedWindow=window
        return true
    }
    fun leave(){warnedWindow=null}
}

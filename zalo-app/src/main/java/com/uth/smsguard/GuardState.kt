package com.uth.smsguard

/** Only protection state, never event payloads or user identifiers. */
internal object GuardState {
    const val ACCESS=1
    const val LINK=2
    const val OVERLAY=4

    fun flags(enabled:Boolean,access:Boolean,connected:Boolean,overlay:Boolean):Int {
        if(!enabled)return 0
        var flags=if(access)ACCESS else 0
        if(access && connected)flags=flags or LINK
        if(overlay)flags=flags or OVERLAY
        return flags
    }
    fun loss(before:Int,now:Int):Int {
        val lost=before and now.inv()
        // A permission revocation implies a disconnect: one warning, not two.
        return if(lost and ACCESS!=0)lost and LINK.inv() else lost
    }

    // Official Android package IDs, exact comparisons only. Not a reputation list.
    private val targets=setOf("com.vnid","com.VCB","com.vnpay.bidv","com.mbmobile",
        "vn.com.techcombank.bb.app","com.vietinbank.ipay","com.vnpay.Agribank3g",
        "com.mservice.momotransfer","vn.com.vng.zalopay")
    fun sensitive(id:String)=id in targets
    fun foreground(baseActive:Boolean,frontActive:Boolean,otherAppActive:Boolean)=
        baseActive || (frontActive && !otherAppActive)
    fun suspicious(baseLayer:Int,frontLayer:Int,overlap:Boolean,thirdParty:Boolean)=
        frontLayer>baseLayer && overlap && thirdParty

    class Cooldown {
        private var next=0L
        fun allow(elapsed:Long):Boolean {
            if(elapsed<next)return false
            next=elapsed+30_000
            return true
        }
    }
}

package com.uth.smsguard.platform.inbox

internal object InboxLimits {
    const val BATCH=25
    const val PENDING=64 // at most 64 bounded previews of 4096 characters
    const val PER_LANE=2*BATCH
    const val MEDIA_PENDING=4
    const val GAP_MS=60_000L
    const val GAP_ID=25
}

/** Main-thread admission control, separate from the semantic conversation key. */
internal class BurstBudget {
    private val counts=HashMap<String,Int>()
    var size=0
        private set
    fun acquire(lane:String):String? {
        if(size>=InboxLimits.PENDING)return null
        val count=counts[lane] ?: 0
        if(count>=InboxLimits.PER_LANE)return null
        counts[lane]=count+1
        size++
        return lane
    }
    fun release(lane:String){
        val count=counts[lane] ?: return
        if(count==1)counts.remove(lane) else counts[lane]=count-1
        size--
    }
    fun clear(){ counts.clear();size=0 }
}

/** Elapsed time only; independent of the normal/urgent notification paths. */
internal class GapLimiter {
    private var last:Long?=null
    fun allow(now:Long):Boolean {
        if(last?.let{ now-it in 0 until InboxLimits.GAP_MS }==true)return false
        last=now
        return true
    }
    fun reset(){last=null}
}

// After a restart Zalo can rebuild old rows with consecutive millisecond
// timestamps newer than the actual incoming message. Require both the
// notification preview and its timestamp to identify the current last row.
// A normal burst, even with 1 ms spacing, stays intact.
internal fun restampedPrefix(stamps:List<Long>, posted:Long, whenMs:Long, matchesPreview:Boolean):Int {
    if(!matchesPreview || stamps.size<4 || whenMs<=0 || stamps.last()!=whenMs)return 0
    if(posted-whenMs !in 0L..120000L || stamps.first()-posted !in 1L..1000L)return 0
    if(stamps.first()-whenMs<500L)return 0
    val count=stamps.size-1
    for(index in 1 until count)if(stamps[index]-stamps[index-1]!=1L)return 0
    return count
}

/** One immediate request, then bounded retries. No alarm, wake lock or service start. */
internal class RebindPlan {
    private val delays=longArrayOf(0,1000,5000,20000)
    private var index=0
    fun reset(){index=0}
    fun next(connected:Boolean,enabled:Boolean,access:Boolean):Long? {
        if(connected || !enabled || !access){reset();return null}
        if(index>=delays.size)return null
        return delays[index++]
    }
}

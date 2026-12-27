package com.uth.smsguard

import android.text.InputFilter
import com.uth.smsguard.kim.LinkInspector
import com.uth.smsguard.platform.inbox.LocalCheck
import uth.antiscam.core.model.Risk

/**
 * Main-thread state belonging to one masked editor. Keep only positions and
 * risk levels; never put a URL, digit or evidence marker into a span or log.
 * No token state is shared between editors or persisted across sessions.
 */
internal class MaskedLinkInput(private val onRejected:()->Unit = {}) {
    private data class Signal(val start:Int,val end:Int,val risk:Risk,val proof:UrlEvidence?)
    var beforeMask:((String,String)->String?)?=null
    fun useSnapshot(){
        beforeMask=ThreatIntel::loadedMatch
    }
    private var signals:List<Signal> = emptyList()

    var rejected=false
        private set

    // LengthFilter would silently remove the tail before the security check.
    // Reject the entire edit without copying its contents or dropping a selection.
    fun fits(length:Int,start:Int,end:Int,incoming:Int):Boolean {
        require(start in 0..end && end<=length)
        rejected=incoming !in 0..(LocalCheck.MAX_CHARS-(length-(end-start)))
        if(rejected)onRejected()
        return !rejected
    }

    val filters:Array<InputFilter> get()=arrayOf(
        InputFilter { src,a,b,dest,start,end ->
            if(fits(dest.length,start,end,b-a))replace(dest,start,end,src.subSequence(a,b).toString())
            else dest.subSequence(start,end)
        }
    )

    private fun boundary(c:Char?)=c==null || c.isWhitespace() || c=='<' || c=='>'

    /** Invoked after validating the length, before the framework updates the visible buffer. */
    fun replace(dest:CharSequence,start:Int,end:Int,insert:String):String {
        require(start in 0..end && end<=dest.length)
        require(insert.length<=LocalCheck.MAX_CHARS-(dest.length-(end-start)))
        val masked=maskSms(insert)
        val change=masked.length-(end-start)
        val next=ArrayList<Signal>()
        val visible=dest.toString().replaceRange(start,end,masked)
        // Do not key evidence by masked text: distinct URLs can display identically.
        // Keep a token only if the edit left it and both its boundaries intact.
        for(s in signals){
            val kept=when {
                s.end<=start->s
                s.start>=end->s.copy(start=s.start+change,end=s.end+change)
                else->continue
            }
            if(kept.start>=0 && kept.end<=visible.length && boundary(visible.getOrNull(kept.start-1))
                && boundary(visible.getOrNull(kept.end)))next.add(kept)
        }
        if(masked!=insert){
            var left=start
            var right=end
            while(left>0 && !boundary(dest[left-1]))left--
            while(right<dest.length && !boundary(dest[right]))right++
            val changed=dest.subSequence(left,start).toString()+insert+dest.subSequence(end,right)
            var shrink=0
            for(token in tokens.findAll(changed)){
                val raw=token.value
                val safe=maskSms(raw)
                val size=safe.length
                val at=left+token.range.first-shrink
                shrink+=raw.length-size
                if(raw==safe)continue
                var proof:UrlEvidence?=null
                val risk=LinkInspector.rawRisk(raw,beforeMask?.let { check ->
                    { host,path,points,rule,_ ->
                        if(!HybridSecurityEngine.trustedHost(host)){
                            val version=check(host,path)
                            val signal=UrlEvidence(points,version!=null,null,version,rule)
                            if(signal.rank>(proof?.rank ?: -1))proof=signal
                        }
                    }
                })
                if(risk==Risk.HIGH || risk==Risk.CAUTION || (risk==Risk.NO_SIGNAL && '•' !in raw))
                    next.add(Signal(at,at+size,risk,proof))
            }
        }
        signals=next
        return masked
    }

    fun proofs(masked:String,multi:Boolean):List<UrlEvidence?>{
        fun best(start:Int,end:Int)=signals.asSequence().filter{it.start>=start && it.end<=end}
            .mapNotNull{it.proof}.maxByOrNull{it.rank}
        if(!multi)return listOf(best(0,masked.length))
        return lines.findAll(masked).filterNot{it.value.isBlank()}.take(8)
            .map{best(it.range.first,it.range.last+1)}.toList()
    }

    /** Values can cross the worker boundary; the editable and the evidence list cannot. */
    fun snapshot(masked:String,multi:Boolean):List<Risk?> {
        fun strongest(start:Int,end:Int):Risk? {
            var best:Risk?=null
            val known=mutableSetOf<Int>()
            for(s in signals){
                if(s.start<start || s.end>end)continue
                if(s.risk==Risk.HIGH)return Risk.HIGH
                known.add(s.start)
                if(s.risk==Risk.CAUTION)best=s.risk
            }
            if(best==null && '%' in masked){
                for(token in tokens.findAll(masked.substring(start,end))){
                    if(start+token.range.first in known)continue
                    if(escapedMask.containsMatchIn(token.value) &&
                        ('.' in token.value || "://" in token.value))return Risk.INSUFFICIENT
                }
            }
            return best
        }
        if(!multi)return listOf(strongest(0,masked.length))
        return lines.findAll(masked).filterNot { it.value.isBlank() }.take(8)
            .map { strongest(it.range.first,it.range.last+1) }.toList()
    }

    private companion object {
        val tokens=Regex("""[^\s\p{Z}<>]+""")
        val lines=Regex("""[^\r\n]+""")
        val escapedMask=Regex("""%(?:•|[a-fA-F]•)""")
    }
}

package com.uth.smsguard

import java.security.MessageDigest
import java.util.Locale

/** Exact ASCII host or case-sensitive raw path + query. No DNS, URL resolution or suffix matching. */
internal class ThreatBloom private constructor(private val bits:ByteArray) {
    companion object {
        const val SIZE=499200
        const val PROBES=7
        const val MAX_KEYS=440000
        fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
        fun checked(bytes:ByteArray,expected:String,count:Int):ThreatBloom {
            require(bytes.size==SIZE && digest(bytes)==expected && count in 50000..MAX_KEYS)
            return decode(bytes,count)
        }
        fun canInstall(version:Long,current:Long,highWater:Long,now:Long)=
            version>current && version>=highWater && version<=now+3600
        fun decode(bytes:ByteArray):ThreatBloom=decode(bytes,null)
        private fun decode(bytes:ByteArray,count:Int?):ThreatBloom {
            require(bytes.size==SIZE)
            // Reject empty or saturated filters even when the manifest checksum matches.
            val population=bytes.sumOf { Integer.bitCount(it.toInt() and 255) }
            require(population in 1..(SIZE*8*60/100))
            if(count!=null) {
                // An intact but malformed feed should not silently replace the working snapshot.
                val expected=SIZE*8*(1-Math.exp(-PROBES.toDouble()*count/(SIZE*8)))
                require(kotlin.math.abs(population-expected)<expected*0.05)
            }
            return ThreatBloom(bytes)
        }
        private val sha=object:ThreadLocal<MessageDigest>() {
            override fun initialValue():MessageDigest=MessageDigest.getInstance("SHA-256")
        }
    }

    private fun contains(key:String):Boolean {
        val digest=sha.get()!!.digest(key.toByteArray(Charsets.UTF_8))
        fun u32(start:Int):Long {
            var n=0L
            for(i in start until start+4) n=(n shl 8) or (digest[i].toLong() and 255L)
            return n
        }
        val seed=u32(0)
        val step=u32(4) or 1L
        for (i in 0 until PROBES) {
            val bit=((seed+i*step)%(SIZE*8)).toInt()
            if ((bits[bit ushr 3].toInt() and (1 shl (bit and 7)))==0)return false
        }
        return true
    }
    fun lookup(host:String,pathQuery:String=""):Boolean {
        if(host.length !in 1..254)return false
        val name=host.trimEnd('.').lowercase(Locale.ROOT)
        if(contains("h:$name"))return true
        if(pathQuery.isEmpty() || pathQuery=="/" || pathQuery.length>4096)return false
        val target=if(pathQuery.startsWith('?')) "/$pathQuery" else pathQuery
        return target.startsWith('/') && contains("u:$name$target")
    }
}

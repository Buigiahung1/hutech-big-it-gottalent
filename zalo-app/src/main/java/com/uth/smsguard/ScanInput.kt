package com.uth.smsguard

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.ByteBuffer

internal object ScanInput {
    const val MAX_BYTES=8*1024*1024
    class TooLarge:Exception()
    fun read(input:InputStream,max:Int=MAX_BYTES):ByteArray {
        require(max in 1..MAX_BYTES)
        val data=ByteArrayOutputStream()
        val buffer=ByteArray(16384)
        while(true){
            if(Thread.currentThread().isInterrupted)throw InterruptedIOException()
            val count=input.read(buffer,0,minOf(buffer.size,max+1-data.size()))
            if(count<0)break
            if(count==0)throw java.io.IOException()
            if(data.size()+count>max)throw TooLarge()
            data.write(buffer,0,count)
        }
        return data.toByteArray()
    }
    fun text(bytes:ByteArray):String? {
        // Only UTF-8 plain text; don't interpret arbitrary binary as SMS.
        val count=minOf(bytes.size,16384)
        if(count==0 || (0 until count).any{bytes[it]==0.toByte()})return null
        val block=ByteBuffer.wrap(bytes,0,count)
        val chars=java.nio.CharBuffer.allocate(4096)
        val status=Charsets.UTF_8.newDecoder().decode(block,chars,count==bytes.size)
        if(status.isError)return null
        (chars as java.nio.Buffer).flip()
        return chars.toString().trimStart('\uFEFF').takeIf { it.isNotBlank() }
    }
    fun sample(width:Int,height:Int):Int? {
        if(width !in 1..16384 || height !in 1..16384 || width.toLong()*height>64_000_000L)return null
        var scale=1
        while((width+scale-1)/scale>1600 || (height+scale-1)/scale>1600)scale*=2
        return scale
    }
}

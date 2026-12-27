package com.uth.smsguard

import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Inflater
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/** Read-only evidence. "complete" refers only to selected XML attributes and DEX string tables.
 * Never install, execute, or extract archive members onto the filesystem. */
internal object ApkForensicsAnalyzer {
    private const val ANDROID="http://schemas.android.com/apk/res/android"
    private const val MANIFEST="AndroidManifest.xml"
    private const val MAX_MANIFEST=512*1024
    const val MAX_APK=200L*1024*1024
    private const val MAX_DEX=16*1024*1024
    private const val MAX_EXPANDED=48*1024*1024
    private const val BLOCK=65536
    private val dexFile=Regex("""classes(?:[1-9][0-9]*)?\.dex""")
    private val sensitive=setOf("BIND_ACCESSIBILITY_SERVICE","SYSTEM_ALERT_WINDOW","RECEIVE_SMS")
    private val tokens=mapOf(
        "performGlobalAction" to "performGlobalAction",
        "setComponentEnabledSetting" to "setComponentEnabledSetting",
        "DexClassLoader" to "DexClassLoader",
        "Ldalvik/system/DexClassLoader;" to "DexClassLoader",
        "MediaProjection" to "MediaProjection",
        "Landroid/media/projection/MediaProjection;" to "MediaProjection"
    )
    private val lengths=tokens.keys.map { it.length }.toSet()
    private fun ByteBuffer.u16(offset:Int)=getShort(offset).toInt() and 65535
    private fun ByteBuffer.u8(offset:Int)=get(offset).toInt() and 255
    private fun checkActive(){
        if(Thread.currentThread().isInterrupted)throw InterruptedException()
    }

    data class Result(val permissions:Set<String>,val apis:Set<String>,val complete:Boolean,val sha256:String){
        val combo:Boolean get()=permissions.containsAll(sensitive)
        fun summary()=buildString {
            append(if(combo)"Tổ hợp quyền nhạy cảm" else "Dấu hiệu quyền APK")
            append(" "+permissions.size+"/3")
            if(permissions.isNotEmpty()) append(": "+permissions.joinToString())
            append("\nChuỗi API DEX "+apis.size+"/4")
            if(apis.isNotEmpty()) append(": "+apis.joinToString())
            append("\n")
            if(!complete)append("Chưa đọc đủ cấu trúc. ")
            append("Dấu hiệu tĩnh, không chứng minh hành vi độc hại.")
        }
    }

    private data class Entry(val name:String,val method:Int,val local:Int,val packed:Int,
                             val size:Int,val crc:Int,val flags:Int)

    /** Positional reads are bounded to the granted slice, even if other data shares the fd. */
    private abstract class Source(val length:Int) {
        abstract fun read(position:Int,buffer:ByteBuffer)
        fun range(position:Int,size:Int):ByteBuffer {
            require(position>=0 && size in 0..length-position)
            val bytes=ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
            read(position,bytes)
            bytes.rewind()
            return bytes
        }
        fun digest():String {
            val hash=MessageDigest.getInstance("SHA-256")
            val chunk=ByteBuffer.allocate(BLOCK)
            var offset=0
            while(offset<length){
                checkActive()
                chunk.clear()
                chunk.limit(minOf(BLOCK,length-offset))
                read(offset,chunk)
                hash.update(chunk.array(),0,chunk.limit())
                offset+=chunk.limit()
            }
            chunk.array().fill(0)
            return hash.digest().joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
        }
    }

    fun inspect(fd:FileChannel,start:Long,length:Long):Result {
        if(length>MAX_APK)throw ScanInput.TooLarge()
        val initialSize=fd.size()
        require(length>0 && start in 0..initialSize-length)
        val source=object:Source(length.toInt()){
            override fun read(position:Int,buffer:ByteBuffer){
                require(position>=0 && buffer.remaining()<=this.length-position)
                var offset=start+position
                while(buffer.hasRemaining()){
                    checkActive()
                    val n=fd.read(buffer,offset)
                    require(n>0)
                    offset+=n
                }
            }
        }
        val result=checkNotNull(inspect(source,true))
        check(fd.size()==initialSize)
        return result
    }

    fun inspect(data:ByteArray,declaredApk:Boolean):Result? {
        if(data.size>ScanInput.MAX_BYTES) throw ScanInput.TooLarge()
        return inspect(object:Source(data.size){
            override fun read(position:Int,buffer:ByteBuffer){
                buffer.put(data,position,buffer.remaining())
            }
        },declaredApk)
    }

    private fun inspect(source:Source,declaredApk:Boolean):Result? {
        val permissions=linkedSetOf<String>()
        val apis=linkedSetOf<String>()
        val targets=ArrayList<Entry>()
        var complete=true
        try {
            val directory=directory(source,targets)
            if(targets.isEmpty() && !declaredApk)return null
            var remaining=MAX_EXPANDED
            var packedBudget=MAX_EXPANDED
            val seen=HashSet<String>()
            for(entry in targets) {
                checkActive()
                val manifest=entry.name==MANIFEST
                if(!seen.add(entry.name)) { complete=false;continue }
                val length=entry.size
                val cap=if(manifest)MAX_MANIFEST else MAX_DEX
                if(length !in 1..minOf(remaining,cap) || entry.packed !in 1..minOf(packedBudget,cap+BLOCK)){
                    complete=false
                    continue
                }
                remaining-=length
                packedBudget-=entry.packed
                try {
                    val bytes=extract(source,directory,entry)
                    try {
                        if(manifest)permissions+=readManifest(bytes) else apis+=dexStrings(bytes)
                    } finally { bytes.fill(0) }
                } catch(e:Exception) {
                    if(e is InterruptedException)throw e
                    complete=false
                }
            }
            complete=complete && MANIFEST in seen && "classes.dex" in seen
        } catch(e:Exception) {
            if(e is InterruptedException)throw e
            if(!declaredApk && targets.isEmpty())return null
            complete=false
        }
        return Result(permissions,apis,complete,source.digest())
    }

    // Index bounded central metadata. Never inflate unrelated (possibly huge) ZIP members.
    private fun directory(source:Source,targets:MutableList<Entry>):Int {
        val pos=maxOf(0,source.length-65557)
        val tail=source.range(pos,source.length-pos)
        val eocd=(tail.limit()-22 downTo 0).first {
            tail.getInt(it)==0x06054b50 && tail.u16(it+20)==tail.limit()-it-22
        }
        val count=tail.u16(eocd+10)
        val start=tail.getInt(eocd+16)
        val end=tail.getInt(eocd+12)
        require(count in 1..32768 && tail.getInt(eocd+4)==0 && tail.u16(eocd+8)==count)
        require(start>=0 && end in 1..4*1024*1024 && end==pos+eocd-start)
        val b=source.range(start,end)
        var cursor=0
        repeat(count) {
            if(it%256==0)checkActive()
            require(cursor<=end-46 && b.getInt(cursor)==0x02014b50)
            val size=b.u16(cursor+28)
            val span=size+b.u16(cursor+30)+b.u16(cursor+32)
            require(span<=end-cursor-46)
            if(size in 1..32){
                val name=String(b.array(),cursor+46,size,Charsets.US_ASCII)
                if(name==MANIFEST || dexFile.matches(name)){
                    require(targets.size<17)
                    targets.add(Entry(name,b.u16(cursor+10),b.getInt(cursor+42),b.getInt(cursor+20),
                        b.getInt(cursor+24),b.getInt(cursor+16),b.u16(cursor+8)))
                }
            }
            cursor+=46+span
        }
        require(cursor==end)
        return start
    }

    private fun extract(source:Source,directory:Int,entry:Entry):ByteArray {
        val (name,method,local,packed,size)=entry
        require(local in 0..directory-30-name.length)
        val b=source.range(local,30+name.length)
        require(b.getInt(0)==0x04034b50)
        require(b.u16(8)==method && ((b.u16(6) or entry.flags) and 1)==0)
        val len=b.u16(26)
        val start=local+30+len+b.u16(28)
        require(len==entry.name.length && packed in 1..directory-start)
        for(i in 0 until len)require(b.u8(30+i)==name[i].code)
        val bytes=when(method) {
            0 -> {
                require(size==packed)
                source.range(start,size).array()
            }
            8 -> {
                val inflater=Inflater(true)
                try {
                    val chunk=ByteBuffer.allocate(BLOCK)
                    val out=ByteArray(size)
                    var offset=0
                    var consumed=0
                    val overflow=ByteArray(1)
                    while(!inflater.finished()){
                        checkActive()
                        if(inflater.needsInput()){
                            require(consumed<packed)
                            chunk.clear()
                            chunk.limit(minOf(BLOCK,packed-consumed))
                            source.read(start+consumed,chunk)
                            inflater.setInput(chunk.array(),0,chunk.limit())
                            consumed+=chunk.limit()
                        }
                        val n=if(offset==size)inflater.inflate(overflow)
                            else inflater.inflate(out,offset,minOf(BLOCK,size-offset))
                        require(n>0 || inflater.finished() || inflater.needsInput())
                        offset+=n
                        require(offset<=size)
                    }
                    require(offset==size && consumed==packed && inflater.remaining==0)
                    out
                } finally { inflater.end() }
            }
            else -> throw IllegalArgumentException()
        }
        require(CRC32().apply {update(bytes)}.value.toInt()==entry.crc)
        return bytes
    }

    private fun readManifest(bytes:ByteArray):Set<String> {
        val hits=linkedSetOf<String>()
        fun record(tag:String,attr:String,value:String){
            if(!value.startsWith("android.permission."))return
            val name=value.removePrefix("android.permission.")
            if(name !in sensitive)return
            // Accessibility is normally protected at the service declaration, not requested.
            if(tag=="service" && attr=="permission" && name=="BIND_ACCESSIBILITY_SERVICE" ||
                attr=="name" && (tag=="uses-permission" || tag=="uses-permission-sdk-23" ||
                    tag=="uses-permission-sdk-m"))hits.add(name)
        }
        if(bytes.first().toInt()==3)binaryXml(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN),::record)
        else {
            val xml=String(bytes,Charsets.UTF_8)
            // One decoded character stream; no DTD, entity definitions, or external references.
            require('\u0000' !in xml && "<!DOCTYPE" !in xml && "<!ENTITY" !in xml)
            val parser=SAXParserFactory.newInstance().apply { isNamespaceAware=true }.newSAXParser()
            parser.parse(InputSource(StringReader(xml)),object:DefaultHandler(){
                var depth=0
                override fun resolveEntity(publicId:String?,systemId:String?):InputSource = throw IllegalArgumentException()
                override fun startElement(uri:String,local:String,q:String,attributes:Attributes){
                    require(depth<64 && (depth>0 || local=="manifest"))
                    depth++
                    for(i in 0 until attributes.length)if(attributes.getURI(i)==ANDROID)
                        record(local,attributes.getLocalName(i),attributes.getValue(i))
                }
                override fun endElement(uri:String,local:String,q:String){ depth-- }
            })
        }
        return hits
    }

    /** Read only strings referenced by real element attributes, not unused pool strings. */
    private fun binaryXml(b:ByteBuffer,record:(String,String,String)->Unit) {
        require(b.u16(0)==3 && b.u16(2)==8 && b.getInt(4)==b.limit())
        var at=8
        var pool:((Int)->String)?=null
        val stack=ArrayList<Int>()
        var root=false
        while(at<b.limit()){
            checkActive()
            val header=b.u16(at+2)
            val len=b.getInt(at+4)
            require(header>=8 && len in header..b.limit()-at)
            val end=at+len
            when(b.u16(at)){
                1 -> {
                    require(pool==null && header>=28)
                    val count=b.getInt(at+8)
                    val table=at+header
                    val start=b.getInt(at+20)
                    require(count in 1..65536 && start in (header+count*4)..len)
                    val strings=at+start
                    val utf8=(b.getInt(at+16) and 256)!=0
                    pool={ index ->
                        require(index in 0 until count)
                        val off=b.getInt(table+4*index)
                        require(off in 0 until end-strings)
                        var p=strings+off
                        fun len8():Int {
                            val n=b.u8(p++)
                            return if(n<128)n else ((n and 127) shl 8) or b.u8(p++)
                        }
                        val bytes=if(utf8){ len8();len8() }else {
                            val n=b.u16(p)
                            p+=2
                            require(n<32768)
                            n*2
                        }
                        require(bytes<=end-p-(if(utf8)1 else 2))
                        if(bytes>256)"" else String(b.array(),p,bytes,if(utf8)Charsets.UTF_8 else Charsets.UTF_16LE)
                    }
                }
                0x102 -> {
                    val string=requireNotNull(pool)
                    val ext=at+header
                    require(header>=16 && ext<=end-20 && stack.size<64)
                    val tagId=b.getInt(ext+4)
                    val tag=string(tagId)
                    if(stack.isEmpty()){ require(!root && tag=="manifest");root=true }
                    stack.add(tagId)
                    val start=ext+b.u16(ext+8)
                    val stride=b.u16(ext+10)
                    val count=b.u16(ext+12)
                    require(start>=ext+20 && stride>=20 && start<=end && count<=(end-start)/stride)
                    repeat(count){ i ->
                        val attr=start+i*stride
                        val ns=b.getInt(attr)
                        if(ns>=0 && string(ns)==ANDROID && b.u8(attr+15)==3)
                            record(tag,string(b.getInt(attr+4)),string(b.getInt(attr+16)))
                    }
                }
                0x103 -> {
                    require(header>=16 && len>=header+8)
                    require(stack.removeAt(stack.lastIndex)==b.getInt(at+header+4))
                }
            }
            at=end
        }
        require(root && stack.isEmpty())
    }

    private fun dexStrings(bytes:ByteArray):Set<String>{
        val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(b.limit()>=112 && b.getInt(0)==0x0a786564 && b.u8(7)==0)
        require(b.getInt(32)==b.limit() && b.getInt(36)==112 && b.getInt(40)==0x12345678)
        val count=b.getInt(56)
        val base=b.getInt(60)
        val start=b.getInt(108)
        require(count in 1..400000 && base in 112..b.limit()-count*4)
        require(start in base+count*4..b.limit() && b.getInt(104)==b.limit()-start)
        val result=linkedSetOf<String>()
        repeat(count){ i->
            if(i%1024==0)checkActive()
            val id=b.getInt(base+4*i)
            require(id in start until b.limit())
            // All selected signatures are short ASCII; UTF-16 length is a one-byte ULEB128.
            val n=b.u8(id)
            if(n in lengths && id+n+1<b.limit() && b.u8(id+n+1)==0)
                tokens[String(bytes,id+1,n,Charsets.US_ASCII)]?.let { result.add(it) }
        }
        return result
    }
}

package com.uth.smsguard

import java.util.zip.ZipInputStream

/** Not a general document reader. No rendering, XML entities, URLs or macros are executed. */
internal object DocumentExcerpt {
    private const val LIMIT=512*1024
    private val part=Regex("""(?:word/document|xl/sharedStrings|ppt/slides/slide[1-9][0-9]?)\.xml""")
    private val visibleText=Regex("""<(?:w:|a:)?t(?:\s[^>]{0,256})?>([^<]{1,4096})</(?:w:|a:)?t>""")
    private val literal=Regex("""/URI\s{0,16}\((https?://[^\s()\\]{1,1024})\)|\(([^()\\]{1,1024})\)\s{0,16}Tj\b""")
    fun read(data:ByteArray):String? {
        if(data.size<5)return null
        val head=String(data,0,5,Charsets.ISO_8859_1)
        if(head=="%PDF-"){
            val src=String(data,0,minOf(data.size,LIMIT),Charsets.UTF_8)
            if("/Encrypt" in src)return null
            return literal.findAll(src).take(64).map { it.groupValues[1]+it.groupValues[2] }
                .joinToString(" ").take(4096).takeIf { it.isNotBlank() }
        }
        if(!head.startsWith("PK\u0003\u0004"))return null
        return try { office(data) }catch(_:java.io.IOException){null}
        catch(_:IllegalArgumentException){null}
        catch(_:ScanInput.TooLarge){null}
    }
    private fun office(data:ByteArray):String? {
        val result=StringBuilder()
        var remaining=LIMIT
        ZipInputStream(data.inputStream()).use { zip->
            for(i in 0 until 32){
                if(remaining<=0 || result.length>=4096)break
                val entry=zip.nextEntry ?: break
                if(entry.size>remaining || entry.name.length>256)return null
                // Consume even skipped entries through the same bounded reader. Never
                // use closeEntry to drain untrusted compressed bytes without a budget.
                val block=ScanInput.read(zip,remaining)
                remaining-=block.size
                if(!part.matches(entry.name))continue
                val xml=String(block,Charsets.UTF_8)
                if("<!DOCTYPE" in xml || "<!ENTITY" in xml)return null
                for(match in visibleText.findAll(xml)){
                    if(result.length>=4096)break
                    result.append(match.groupValues[1].replace("&amp;","&")).append(' ')
                }
            }
        }
        return result.take(4096).toString().trim().ifBlank { null }
    }
}

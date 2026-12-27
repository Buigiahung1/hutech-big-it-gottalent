package com.uth.smsguard

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.util.Locale

/** Fixed advice only. Neither a clean-looking header nor a familiar sender proves a file is safe. */
internal data class FileFinding(val high:Boolean, val review:Boolean, val explanation:String,
                                val apk: ApkForensicsAnalyzer.Result? = null)

internal object FileRisk {
    private const val EXEC="apk|xapk|apks|apkm|aab|dex|exe|msi|scr|bat|cmd|ps1|vbs|js|jse|wsf|hta|lnk|jar|dll|dmg|pkg|iso|docm|dotm|xlsm|xlam|pptm"
    // Ambiguous internet suffixes are file indicators only with explicit file metadata.
    private val executable=Regex("""\.(?:$EXEC|com|so|sh)$""")
    private val preview=Regex("""[\p{L}\p{N}_)\]-]\.(?:$EXEC)(?=$|[\s?#,;!)\]}»"']|\.(?:\s|$))""")
    private val bidi=Regex("""[\u202a-\u202e\u2066-\u2069]""")
    private val hidden=Regex("""[\p{Cf}\p{Cc}]""")
    private val office=setOf("docx","xlsx","pptx")
    private val archiveTypes=setOf("zip","7z","rar","gz","tar","bz2","xz")
    private val activePdf=Regex("""/(?:JavaScript|JS|Launch)(?![A-Za-z0-9])""",RegexOption.IGNORE_CASE)
    private val activeMime=setOf("application/vnd.android.package-archive","application/x-msdownload",
        "application/x-dosexec","application/x-msdos-program","application/java-archive","application/x-executable")
    private val installer=high("Có dấu hiệu tệp cài đặt hoặc mã thực thi. Không mở hoặc cài từ tin nhắn. Hãy xác minh qua kênh khác.")
    private val oddName=high("Tên tệp có ký tự đổi hướng hiển thị, có thể che đuôi thật. Không mở trước khi xác minh.")
    private val mismatch=review("Loại tệp và dấu hiệu bên trong không khớp. Không mở trước khi xác minh nguồn.")
    private val unknown=review("Chưa nhận diện được hoặc chưa kiểm tra hết tệp. Không mở nếu chưa xác minh nguồn.")
    private val partialZip=review("Không kiểm tra hết cấu trúc gói nén. Không giải nén hoặc mở tệp con trước khi xác minh.")

    private fun high(message:String)=FileFinding(true,false,message)
    private fun review(message:String)=FileFinding(false,true,message)
    private fun limited(message:String)=FileFinding(false,false,message)
    private fun normalize(value:String)=Normalizer.normalize(value,Normalizer.Form.NFKC)
        .replace(hidden,"").lowercase(Locale.ROOT).trimEnd(' ','.')

    /** For notification text: a filename indicator, not a scan of the attachment. */
    fun riskyAttachmentPreview(body:String):Boolean =
        preview.containsMatchIn(normalize(body.take(4096).replace('\n',' ').replace('\r',' ')))

    fun declaredApk(name:String?,mime:String?)=
        normalize(name.orEmpty().takeLast(1024)).endsWith(".apk") ||
            mime?.take(128)?.substringBefore(';')?.trim().equals("application/vnd.android.package-archive",true)

    fun apkFinding(name:String?,apk:ApkForensicsAnalyzer.Result):FileFinding {
        val warning=if(bidi.containsMatchIn(name.orEmpty().takeLast(1024)))oddName else installer
        return warning.copy(explanation=warning.explanation+"\n"+apk.summary(),apk=apk)
    }

    fun inspect(name:String?, mime:String?, bytes:ByteArray):FileFinding {
        val raw=name.orEmpty().takeLast(1024)
        val filename=normalize(raw)
        val type=mime.orEmpty().take(128).substringBefore(';').trim().lowercase(Locale.ROOT)
        val declaredApk=declaredApk(raw,type)
        if(declaredApk || bytes.starts("PK\u0003\u0004")) {
            ApkForensicsAnalyzer.inspect(bytes,declaredApk)?.let { apk ->
                return apkFinding(raw,apk)
            }
        }
        if(bidi.containsMatchIn(raw))return oddName
        if(executable.containsMatchIn(filename) || type in activeMime ||
            bytes.starts("MZ") || bytes.starts("\u007fELF") || bytes.starts("dex\n") ||
            bytes.starts("#!"))return installer
        if(bytes.isEmpty())return unknown
        val ext=filename.substringAfterLast('.',"")
        val expectsZip=ext in office || ext=="zip" || type=="application/zip" ||
            type.startsWith("application/vnd.openxmlformats-officedocument.")
        val expectsPdf=ext=="pdf" || type=="application/pdf"
        val expectsImage=ext in setOf("jpg","jpeg","png","webp","gif","bmp") || type.startsWith("image/")
        if(bytes.starts("PK\u0003\u0004") || bytes.starts("PK\u0005\u0006")){
            val risk=archive(bytes)
            return if(!risk.high && (expectsPdf || expectsImage))mismatch else risk
        }
        if(bytes.starts("%PDF-")){
            // Inspect a bounded header region, never evaluate scripts, open links or inflate streams.
            val prefix=String(bytes,0,minOf(bytes.size,512*1024),Charsets.ISO_8859_1)
            if(activePdf.containsMatchIn(prefix))return high("PDF có dấu hiệu mã lệnh hoặc yêu cầu mở chương trình. Không mở hoặc cho phép chạy.")
            if(expectsZip || expectsImage)return mismatch
            if("/EmbeddedFile" in prefix || "/OpenAction" in prefix)
                return review("PDF có dấu hiệu đính kèm hoặc hành động tự động. Hãy xác minh nguồn trước khi mở.")
            return limited("Chỉ kiểm tra sơ bộ phần đầu PDF, không quét toàn bộ tài liệu hay mã độc. Hãy xác minh người gửi.")
        }
        if(expectsZip || expectsPdf)return mismatch
        if(bytes.starts("\u00ff\u00d8\u00ff") || bytes.starts("\u0089PNG\r\n\u001a\n") ||
            bytes.starts("GIF87a") || bytes.starts("GIF89a") || bytes.starts("BM") ||
            (bytes.starts("RIFF") && bytes.starts("WEBP",8)))
            return limited("Nhận diện tiêu đề ảnh, không xác minh được nguồn hoặc độ an toàn của ảnh.")
        if(bytes.starts("\u00d0\u00cf\u0011\u00e0\u00a1\u00b1\u001a\u00e1") || ext in setOf("doc","xls","ppt"))
            return review("Tài liệu Office kiểu cũ có thể chứa macro. Không bật nội dung hoặc mã lệnh.")
        if(ext in archiveTypes)return partialZip
        return unknown
    }

    private fun ByteArray.starts(signature:String,offset:Int=0):Boolean =
        size-offset>=signature.length && signature.indices.all { (this[offset+it].toInt() and 255)==signature[it].code }

    /**
     * Read only the ZIP directory and matching local names, not entry data. A streaming reader
     * may inflate the previous entry just to advance. Reject unsupported offsets and Zip64.
     */
    private fun archive(data:ByteArray):FileFinding {
        val b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        fun u16(i:Int)=b.getShort(i).toInt() and 65535
        val end=(data.size-22 downTo maxOf(0,data.size-65557)).firstOrNull {
            b.getInt(it)==0x06054b50 && u16(it+20)==data.size-it-22
        } ?: return partialZip
        val count=u16(end+10)
        var pos=b.getInt(end+16)
        if(count !in 1..65534 || b.getInt(end+4)!=0 || u16(end+8)!=count ||
            pos !in 0..end || b.getInt(end+12)!=end-pos)return partialZip
        val directory=pos
        for(index in 0 until minOf(count,256)){
            if(pos>end-46 || b.getInt(pos)!=0x02014b50)return partialZip
            val length=u16(pos+28)
            val rest=length+u16(pos+30)+u16(pos+32)
            if(length !in 1..1024 || rest>end-pos-46)return partialZip
            val raw=String(data,pos+46,length,Charsets.UTF_8)
            val path=normalize(raw.replace('\\','/'))
            if(bidi.containsMatchIn(raw))return oddName
            if('\u0000' in raw || path.startsWith('/') || path.getOrNull(1)==':' || ".." in path.split('/'))
                return high("Gói nén có đường dẫn bất thường. Không giải nén hoặc mở tệp bên trong.")
            if(path.endsWith("vbaproject.bin") || "/activex/" in path)
                return high("Tài liệu có dấu hiệu macro hoặc thành phần điều khiển. Không bật nội dung hoặc cho phép chạy.")
            if(executable.containsMatchIn(path) || path=="androidmanifest.xml")
                return high("Gói nén có dấu hiệu ứng dụng hoặc tệp thực thi. Không giải nén để cài đặt.")
            val local=b.getInt(pos+42)
            if(local<0 || local>directory-30-length || b.getInt(local)!=0x04034b50 ||
                u16(local+26)!=length || ((u16(local+6) or u16(pos+8)) and 1)!=0)return partialZip
            for(j in 0 until length)if(data[local+30+j]!=data[pos+46+j])return partialZip
            pos+=46+rest
        }
        if(count>256 || pos!=end)return partialZip
        return review("Đã kiểm tra tên tệp trong gói ZIP hoặc Office, chưa kiểm tra nội dung tệp con. Không bật macro hoặc chạy tệp lạ.")
    }
}

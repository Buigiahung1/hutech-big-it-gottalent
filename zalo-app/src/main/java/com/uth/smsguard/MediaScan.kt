package com.uth.smsguard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import com.uth.smsguard.platform.inbox.*
import java.util.Locale

/** Exposes fixed findings only. Never attach preview text, OCR or raw QR payloads. */
internal data class ScanReport(val high:Boolean,val review:Boolean,val summary:String,
    val qrCount:Int=0,val ocrRead:Boolean=false,val yoloRan:Boolean=false,val transformerRan:Boolean=false,
    val evidence:Evidence?=null) {
    fun audit():Evidence=evidence ?: Evidence(if(qrCount>0)"QR" else "TỆP",System.currentTimeMillis(),
        if(high)"T1660 · Tệp hoặc liên kết" else "Chưa đủ dữ kiện",
        "QR: $qrCount · OCR: "+(if(ocrRead)"có" else "không")+" · "+(if(high)"Cảnh báo theo quy tắc" else "Cần xác minh"))
    fun render():String = (when {
        high->"Đỏ · Dừng lại và xác minh"
        review->"Vàng · Cần kiểm tra thêm"
        else->"Chưa thấy dấu hiệu rõ"
    })+"\n\n"+summary+"\n\nKhông bảo đảm an toàn. Không mở liên kết hoặc chuyển tiền khi chưa xác minh."
}

internal object MediaScan {
    private fun checkActive(){
        if(Thread.currentThread().isInterrupted)throw InterruptedException()
    }
    fun shared(c:Context,uri:Uri,signal:CancellationSignal):ScanReport {
        require(uri.scheme=="content" && !uri.authority.isNullOrBlank())
        val cr=c.contentResolver
        val columns=arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        var reportedSize=-1L
        val name=cr.query(uri,columns,null,null,null,signal)?.use { cursor->
            if(!cursor.moveToFirst())return@use null
            val size=cursor.getColumnIndex(OpenableColumns.SIZE)
            if(size>=0 && !cursor.isNull(size))reportedSize=cursor.getLong(size)
            val i=cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if(i>=0)cursor.getString(i)?.takeLast(1024) else null
        }
        signal.throwIfCanceled()
        val mime=cr.getType(uri)
        val apk=FileRisk.declaredApk(name,mime)
        if(!apk && reportedSize>ScanInput.MAX_BYTES)throw ScanInput.TooLarge()
        fun unscannedApk()=ScanReport(true,false,
            "Không đọc được toàn bộ APK. Chỉ nhận tệp đến 200 MiB có thể đọc theo vị trí. Không cài đặt.")
        val bytes=checkNotNull(cr.openAssetFileDescriptor(uri,"r",signal)).use { file->
            val length=file.length
            if(length>ScanInput.MAX_BYTES){
                if(!apk)throw ScanInput.TooLarge()
                if(length>ApkForensicsAnalyzer.MAX_APK)return unscannedApk()
                // Read the original granted slice, not an offset-normalising stream wrapper.
                // No storage permission, temporary copy, memory mapping or file path required.
                val result=try {
                    val fd=android.os.ParcelFileDescriptor.dup(file.fileDescriptor)
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { raw->
                        signal.setOnCancelListener { runCatching {raw.close()} }
                        try { ApkForensicsAnalyzer.inspect(raw.channel,file.startOffset,length) }
                        finally {signal.setOnCancelListener(null)}
                    }
                } catch(e:Exception) {
                    signal.throwIfCanceled()
                    if(e is InterruptedException)throw e
                    return unscannedApk()
                }
                signal.throwIfCanceled()
                val finding=FileRisk.apkFinding(name,result)
                return ScanReport(true,false,finding.explanation,evidence=Evidence.apk(result))
            }
            file.createInputStream().use { stream->
                signal.setOnCancelListener { runCatching { stream.close() } }
                try { ScanInput.read(stream) }
                catch(tooLarge:ScanInput.TooLarge){ if(apk)return unscannedApk() else throw tooLarge }
                finally { signal.setOnCancelListener(null) }
            }
        }
        try {
            signal.throwIfCanceled()
            return MediaScan.bytes(c,name,mime,bytes)
        } finally { bytes.fill(0) }
    }
    fun bytes(c:Context,name:String?,mime:String?,data:ByteArray):ScanReport {
        if(data.size>ScanInput.MAX_BYTES)throw ScanInput.TooLarge()
        val file=FileRisk.inspect(name,mime,data)
        if(file.high)return ScanReport(true,false,file.explanation,evidence=file.apk?.let(Evidence::apk))
        val options=BitmapFactory.Options().apply {inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(data,0,data.size,options)
        if(options.outMimeType in setOf("image/png","image/jpeg","image/webp","image/bmp","image/gif")){
            options.inSampleSize=ScanInput.sample(options.outWidth,options.outHeight)
                ?:return ScanReport(false,true,"Ảnh vượt giới hạn xử lý trên máy.")
            options.inJustDecodeBounds=false
            options.inPreferredConfig=Bitmap.Config.ARGB_8888
            val bitmap=BitmapFactory.decodeByteArray(data,0,data.size,options)
                ?:return ScanReport(false,true,"Ảnh hỏng hoặc không đọc được.")
            try {
                val report=image(c,bitmap)
                val extra=if(file.review)file.explanation+"\n" else ""
                return report.copy(review=file.review || report.review,summary=extra+report.summary)
            } finally {bitmap.recycle()}
        }
        val excerpt=DocumentExcerpt.read(data)
        if(excerpt!=null){
            val text=analyzeText(c,excerpt)
            return text.copy(review=!text.high,summary="Chỉ xét một phần chữ hoặc liên kết đọc được trong tài liệu. Không kiểm tra toàn bộ tệp hay mã độc.\n"+text.summary)
        }
        if(mime?.substringBefore(';') in setOf("text/plain","text/csv") ||
            name?.substringAfterLast('.')?.lowercase(Locale.ROOT) in setOf("txt","csv")){
            val text=ScanInput.text(data)
            if(text!=null){
                val analysis=analyzeText(c,text)
                return analysis.copy(summary="Văn bản UTF-8 · Xét tối đa 4.096 ký tự đầu.\n"+analysis.summary)
            }
        }
        return ScanReport(false,true,file.explanation)
    }
    private fun analyzeText(c:Context,text:String):ScanReport {
        val decision=Decision(runCatching { loadH0(c) }.getOrNull(),HybridSecurityEngine.urlCheck(c))
        val o=decision.apply(null,text.take(4096),0L)
        val spam=Advisory.spam(c,text)
        val advice=listOf(o.label,o.reason,o.detail,Advisory.label(spam)).filter(String::isNotBlank)
        return ScanReport(o.rule.urgent,!o.rule.urgent && (o.post || o.failed || o.rule==ZaloNotice.REVIEW),
            advice.joinToString("\n"),transformerRan=spam!=null,evidence=Evidence.from(o,"TỆP"))
    }
    fun image(c:Context,bitmap:Bitmap):ScanReport {
        require(bitmap.width.toLong()*bitmap.height<=3_200_000L)
        checkActive()
        val found=QrScanner.decode(bitmap).toMutableSet()
        var yolo=false
        if(found.isEmpty()){
            val boxes=try {
                HybridSecurityEngine.proposals(c,bitmap).also { yolo=true }
            }catch(_:Exception){emptyList()}
            for(box in boxes.take(3)){
                checkActive()
                if(!box.intersect(0,0,bitmap.width,bitmap.height))continue
                val crop=Bitmap.createBitmap(bitmap,box.left,box.top,box.width(),box.height())
                try {found.addAll(QrScanner.decode(crop))}
                finally {if(crop!==bitmap)crop.recycle()}
            }
        }
        val advice=mutableListOf<String>()
        var high=false
        var review=false
        var transformer=false
        var evidence:Evidence?=null
        for(payload in found.take(8)){
            checkActive()
            val qr=QrPayload.inspect(payload)
            high=high || qr.high
            review=review || qr.review
            advice.add("QR · "+qr.explanation)
            if(qr.high || qr.review && evidence==null)evidence=Evidence("QR",System.currentTimeMillis(),
                "T1660 · Phishing","QR · "+qr.explanation)
            // A URL inside QR was previously always a review and bypassed the URL model.
            if(payload.length<=4096 && ((!qr.high && !qr.review) ||
                com.uth.smsguard.kim.LinkInspector.rawRisk(payload)!=null)){
                val extra=analyzeText(c,payload)
                if(extra.high || (!high && extra.review))evidence=extra.evidence?.copy(source="QR")
                transformer=transformer || extra.transformerRan
                high=high || extra.high
                review=review || extra.review
                if(extra.high || extra.review)advice.add(extra.summary)
            }
        }
        if(found.isEmpty())advice.add("Chưa giải mã được QR. Có thể không có mã hoặc ảnh không đủ rõ.")
        checkActive()
        val ocr=try {
            val white=Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)
            try {
                Canvas(white).apply {drawColor(Color.WHITE);drawBitmap(bitmap,0f,0f,null)}
                VietnameseOcr.read(c,white)
            }finally{white.recycle()}
        }catch(_:Exception){null}catch(_:LinkageError){null}
        checkActive()
        if(!ocr.isNullOrBlank()){
            val text=analyzeText(c,ocr)
            if(!high && (text.high || text.review))evidence=text.evidence?.copy(source="OCR")
            transformer=transformer || text.transformerRan
            high=high || text.high
            review=review || text.review
            advice.add("Chữ trong ảnh · OCR có thể đọc sai.\n"+text.summary)
        }else{
            advice.add(if(ocr==null)"OCR chưa sẵn sàng." else "Không nhận được chữ rõ trong ảnh.")
            if(found.isEmpty())review=true
        }
        return ScanReport(high,!high && review,advice.distinct().joinToString("\n\n"),found.size,
            !ocr.isNullOrBlank(),yolo,transformer,evidence)
    }
}

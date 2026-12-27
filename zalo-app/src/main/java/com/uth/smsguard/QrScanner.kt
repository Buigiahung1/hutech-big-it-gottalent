package com.uth.smsguard

import android.graphics.Bitmap
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.ResultPointCallback
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader

/** Run on a worker with a downsampled, locally selected image. Never opens decoded URLs. */
internal object QrScanner {
    private const val EDGE=1600
    private const val MAX_CODES=8
    private const val MAX_CANDIDATES=48
    private class LimitReached:RuntimeException()

    fun decode(bitmap:Bitmap):List<String> {
        if(bitmap.isRecycled || Thread.currentThread().isInterrupted)return emptyList()
        val width=bitmap.width
        val height=bitmap.height
        if(width.toLong()*height>16_777_216L || minOf(width,height)<21)return emptyList()
        val scale=minOf(1.0,EDGE.toDouble()/maxOf(width,height))
        val w=(width*scale).toInt()
        val h=(height*scale).toInt()
        if(minOf(w,h)<21)return emptyList()
        val scaled=if(scale<1.0)Bitmap.createScaledBitmap(bitmap,w,h,true) else bitmap
        try {
            val image=if(scaled.config==Bitmap.Config.HARDWARE)
                scaled.copy(Bitmap.Config.ARGB_8888,false) ?: return emptyList() else scaled
            try {
                val pixels=IntArray(w*h)
                image.getPixels(pixels,0,w,0,0,w,h)
                if(image.hasAlpha()){
                    for(i in pixels.indices)if((pixels[i] ushr 24)==0)pixels[i]=-1
                }
                return decodePixels(w,h,pixels)
            }finally{if(image!==scaled)image.recycle()}
        }finally{if(scaled!==bitmap)scaled.recycle()}
    }

    // Kept independent of Android image APIs so normal and inverted layouts can
    // be exercised with deterministic, generated QR pixels in JVM tests.
    internal fun decodePixels(width:Int,height:Int,pixels:IntArray):List<String> {
        if(width !in 21..EDGE || height !in 21..EDGE || pixels.size!=width*height)return emptyList()
        val source=RGBLuminanceSource(width,height,pixels)
        val found=linkedSetOf<String>()
        for(pass in 0..1){
            if(Thread.currentThread().isInterrupted || found.size>=MAX_CODES)break
            val binary=BinaryBitmap(HybridBinarizer(if(pass==0)source else source.invert()))
            var points=0
            val hints=mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.NEED_RESULT_POINT_CALLBACK to ResultPointCallback {
                    // Bound candidate combinations before the multi-detector groups triples.
                    if(++points>MAX_CANDIDATES || Thread.currentThread().isInterrupted)throw LimitReached()
                }
            )
            try {
                val results=QRCodeMultiReader().decodeMultiple(binary,hints)
                for(result in results){
                    if(found.size>=MAX_CODES)break
                    result.text?.takeIf { it.isNotBlank() }?.let(found::add)
                }
                if(results.isEmpty())readSingle(binary,hints)?.let(found::add)
            }catch(_:ReaderException){
                try {readSingle(binary,hints)?.let(found::add)}
                catch(_:LimitReached){continue}
            }catch(_:LimitReached){continue}
        }
        return found.toList()
    }

    private fun readSingle(bitmap:BinaryBitmap,hints:Map<DecodeHintType,*>):String? = try {
        QRCodeReader().decode(bitmap,hints).text?.takeIf { it.isNotBlank() }
    }catch(_:ReaderException){null}
}

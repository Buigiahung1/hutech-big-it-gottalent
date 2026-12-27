package com.uth.smsguard

import android.graphics.Bitmap
import android.graphics.Rect
import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.ceil
import kotlin.math.floor

/**
 * QR candidate locator only: one forward pass, one objectness logit + four
 * box coordinates per cell. A proposal is NOT evidence of a QR or of fraud.
 * Only the actual decoder may supply payloads to the risk engine.
 */
internal class QrYolo(input:InputStream) {
    private class Layer(val channels:Int,val outputs:Int,val kernel:Int,val stride:Int,src:DataInputStream) {
        private val weights=FloatArray(channels*outputs*kernel*kernel){src.readFloat().also{require(it.isFinite())}}
        private val bias=FloatArray(outputs){src.readFloat().also{require(it.isFinite())}}

        // CHW inputs, OIHW checkpoint. Batch normalization was fused before export.
        fun apply(x:FloatArray,side:Int):FloatArray {
            val size=side/stride
            val y=FloatArray(outputs*size*size)
            for(o in 0 until outputs){
                val first=o*channels*kernel*kernel
                for(r in 0 until size)for(c in 0 until size){
                    var sum=bias[o]
                    val top=r*stride-kernel/2
                    val left=c*stride-kernel/2
                    for(i in 0 until channels)for(dy in 0 until kernel) {
                        val row=top+dy
                        if(row !in 0 until side)continue
                        val source=(i*side+row)*side+left
                        val k=first+(i*kernel+dy)*kernel
                        for(dx in 0 until kernel){
                            if(left+dx in 0 until side)sum+=x[source+dx]*weights[k+dx]
                        }
                    }
                    y[(o*size+r)*size+c]=if(kernel==1)sum else maxOf(0f,sum)
                }
            }
            return y
        }
    }
    private val layers=DataInputStream(input.buffered()).use { src ->
        require(src.readInt()==0x51593031) // QY01
        val sequence=listOf(Layer(1,6,3,2,src),Layer(6,10,3,2,src),Layer(10,16,3,2,src),
            Layer(16,24,3,2,src),Layer(24,24,3,1,src),Layer(24,5,1,1,src))
        require(src.read()==-1)
        sequence
    }

    internal fun predict(gray:FloatArray):FloatArray {
        var side=128
        require(gray.size==side*side)
        var x=gray
        for(layer in layers){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            x=layer.apply(x,side)
            side/=layer.stride
        }
        return x
    }

    fun boxes(bitmap:Bitmap):List<Rect> = locate(bitmap,::predict,{ .4054651f })
}

private class Proposal(val l:Float,val t:Float,val r:Float,val b:Float) {
        fun overlaps(other:Proposal):Boolean {
            val w=(minOf(r,other.r)-maxOf(l,other.l)).coerceAtLeast(0f)
            val h=(minOf(b,other.b)-maxOf(t,other.t)).coerceAtLeast(0f)
            val union=(r-l)*(b-t)+(other.r-other.l)*(other.b-other.t)-w*h
            return w*h>=.35f*union
        }
        fun padded(width:Int,height:Int):Rect {
            // Leave a margin for the decoder, including the QR quiet zone.
            val dx=(r-l)*.22f
            val dy=(b-t)*.22f
            return Rect(maxOf(0,floor((l-dx)*width).toInt()),maxOf(0,floor((t-dy)*height).toInt()),
                minOf(width,ceil((r+dx)*width).toInt()),minOf(height,ceil((b+dy)*height).toInt()))
        }
    }

/** Both engines share the same luma conversion, box threshold, NMS and decoder margin. */
internal fun locate(bitmap:Bitmap,predict:(FloatArray)->FloatArray, cutoff:()->Float, filterSquare:()->Boolean = { false }):List<Rect>{
        if(bitmap.isRecycled || minOf(bitmap.width,bitmap.height)<21)return emptyList()
        val small=Bitmap.createScaledBitmap(bitmap,128,128,true)
        val pixels=IntArray(128*128)
        try{
            val software=if(small.config==Bitmap.Config.HARDWARE)
                small.copy(Bitmap.Config.ARGB_8888,false) ?: return emptyList() else small
            try{software.getPixels(pixels,0,128,0,0,128,128)}
            finally{if(software!==small)software.recycle()}
        }finally{if(small!==bitmap)small.recycle()}
        val raw=predict(FloatArray(pixels.size){
            val p=pixels[it]
            val alpha=(p ushr 24)/255f
            val lum=(((p ushr 16) and 255)*.299f+((p ushr 8) and 255)*.587f+(p and 255)*.114f)/255f
            1f-alpha*(1f-lum)
        })
        val kept=mutableListOf<Proposal>()
        val threshold=cutoff() // logit(.65) field INT8, logit(.60) baseline
        for(i in (0 until 64).sortedByDescending{raw[it]}){
            if(raw[i]<threshold)break
            val x=(i%8+.5f+raw[64+i])/8
            val y=(i/8+.5f+raw[128+i])/8
            val dx=(raw[192+i]/2).coerceIn(.05f,.9f)/2
            val dy=(raw[256+i]/2).coerceIn(.05f,.9f)/2
            val b=Proposal(maxOf(0f,x-dx),maxOf(0f,y-dy),minOf(1f,x+dx),minOf(1f,y+dy))
            if(filterSquare() && !HybridContract.square(
                (b.r-b.l)*bitmap.width, (b.b-b.t)*bitmap.height)) continue
            if(b.l<b.r && b.t<b.b && kept.none{it.overlaps(b)})kept+=b
            if(kept.size==3)break
        }
        return kept.map { it.padded(bitmap.width,bitmap.height) }.filter { minOf(it.width(),it.height())>=21 }
}

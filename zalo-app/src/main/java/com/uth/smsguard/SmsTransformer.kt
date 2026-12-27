package com.uth.smsguard

import java.io.DataInputStream
import java.io.InputStream
import java.text.Normalizer
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Development SMS spam score only. Not a fraud verdict. The packaged UST1
 * encoder has one attention head, learned positions and two residual norms.
 * No message, token sequence or derived feature is retained between calls.
 */
class SmsTransformer(input: InputStream) {
    internal companion object {
        const val VOCAB = 4096
        const val LENGTH = 48
        const val DIM = 16
        const val HIDDEN = 32
        private val marks = Regex("""\p{M}+""")
        private val space = Regex("""[ \r\n\u000c\u000b\t]+""")
        private val word = Regex("""[a-z]+|[0-9]+""")

        fun tokens(text:String):IntArray {
            val src=Normalizer.normalize(text.take(4096),Normalizer.Form.NFKD)
                .replace('đ','d').replace('Đ','D').replace(marks,"")
            val folded=buildString(src.length){
                for(c in src)append(if(c in 'A'..'Z') c.lowercaseChar() else c)
            }
            val ids=IntArray(LENGTH)
            ids[0]=3
            var n=1
            for(chunk in space.splitToSequence(folded)){
                if('@' in chunk || chunk.startsWith("https://") ||
                    chunk.startsWith("http://") || chunk.startsWith("www.")){
                    ids[n++]=2
                }else{
                    for(match in word.findAll(chunk)){
                        val piece=match.value
                        var hash=0
                        if(piece[0] in '0'..'9')ids[n++]=1
                        else{
                            for(c in piece)hash=(31*hash+c.code)%(VOCAB-4)
                            ids[n++]=4+hash
                        }
                        if(n==LENGTH)break
                    }
                }
                if(n==LENGTH)break
            }
            return ids.copyOf(n)
        }
    }

    private class Projection(val w:FloatArray,val b:FloatArray) {
        fun apply(x:DoubleArray):DoubleArray=DoubleArray(b.size){ i ->
            var value=b[i].toDouble()
            val offset=i*x.size
            for(j in x.indices)value+=x[j]*w[offset+j]
            value
        }
    }

    private class Norm(val scale:FloatArray,val bias:FloatArray) {
        fun residual(x:DoubleArray,other:DoubleArray):DoubleArray {
            for(i in x.indices)other[i]+=x[i]
            val mean=other.average()
            var sum=0.0
            for(i in other.indices){
                other[i]-=mean
                sum+=other[i]*other[i]
            }
            val divisor=sqrt(sum/other.size+1e-5)
            for(i in other.indices)other[i]=other[i]/divisor*scale[i]+bias[i]
            return other
        }
    }

    private val token:FloatArray
    private val position:FloatArray
    private val qkv:Projection
    private val mix:Projection
    private val norm1:Norm
    private val ff1:Projection
    private val ff2:Projection
    private val norm2:Norm
    private val output:Projection

    init {
        DataInputStream(input.buffered()).use { data ->
            for(expected in intArrayOf(0x55535431,1,VOCAB,LENGTH,DIM,HIDDEN)){
                require(data.readInt()==expected){"Invalid SMS encoder header"}
            }
            fun floats(n:Int)=FloatArray(n){
                data.readFloat().also { require(it.isFinite() && it in -100f..100f) }
            }
            fun projection(n:Int,m:Int)=Projection(floats(n*m),floats(m))
            token=floats(VOCAB*DIM)
            position=floats(LENGTH*DIM)
            qkv=projection(DIM,DIM*3)
            mix=projection(DIM,DIM)
            norm1=Norm(floats(DIM),floats(DIM))
            ff1=projection(DIM,HIDDEN)
            ff2=projection(HIDDEN,DIM)
            norm2=Norm(floats(DIM),floats(DIM))
            output=projection(DIM,1)
            require(data.read()==-1){"Trailing SMS encoder data"}
        }
    }

    /** Returns the sigmoid of the spam logit. Omitting pads implements the train-time mask. */
    fun score(text:String):Double {
        val ids=tokens(text)
        val x=Array(ids.size){i ->
            DoubleArray(DIM){j -> (token[ids[i]*DIM+j]+position[i*DIM+j]).toDouble()}
        }
        val projected=Array(ids.size){qkv.apply(x[it])}
        val logits=DoubleArray(ids.size)
        val pooled=DoubleArray(DIM)
        for(i in ids.indices){
            var max=Double.NEGATIVE_INFINITY
            for(j in ids.indices){
                var dot=0.0
                for(k in 0 until DIM)dot+=projected[i][k]*projected[j][DIM+k]
                logits[j]=dot/sqrt(DIM.toDouble())
                max=maxOf(max,logits[j])
            }
            var total=0.0
            for(j in ids.indices){
                logits[j]=exp(logits[j]-max)
                total+=logits[j]
            }
            val values=DoubleArray(DIM)
            for(j in ids.indices){
                val prob=logits[j]/total
                for(k in 0 until DIM)values[k]+=prob*projected[j][2*DIM+k]
            }
            val z=norm1.residual(x[i],mix.apply(values))
            val hidden=ff1.apply(z)
            for(k in hidden.indices)hidden[k]=maxOf(0.0,hidden[k])
            val encoded=norm2.residual(z,ff2.apply(hidden))
            for(k in encoded.indices)pooled[k]+=encoded[k]
        }
        for(k in pooled.indices)pooled[k]=pooled[k]/ids.size
        return 1.0/(1.0+exp(-output.apply(pooled)[0]))
    }
}

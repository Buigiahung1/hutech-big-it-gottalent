package com.uth.smsguard

import org.junit.Assert.*
import org.junit.Test

class HybridContractTest {
    @Test fun encoderReusesTheOriginalHashAndPadRules() {
        val ids=HybridContract.ids("Mã 123 https://example.invalid")
        assertEquals(48,ids.size)
        assertArrayEquals(longArrayOf(3,3480,1,2),ids.copyOf(4))
        assertTrue(ids.drop(4).all { it==0L })
        assertArrayEquals(ids,HybridContract.ids("ma 0 www.invalid"))
        assertArrayEquals(HybridContract.ids("x ".repeat(47)),HybridContract.ids("x ".repeat(50)))
    }

    @Test fun signedInputRespectsScaleAndZeroPoint() {
        val values=floatArrayOf(0f,128f/255f,1f)
        val bytes=HybridContract.quantize(values,1f/255f,-128)
        assertEquals(-128,bytes[0].toInt())
        assertEquals(0,bytes[1].toInt())
        assertEquals(127,bytes[2].toInt())
        assertEquals(127,HybridContract.quantize(floatArrayOf(1f),.001f,4).single().toInt())
    }

    @Test fun qrOutputIsDequantizedAndTransposedWithoutMixingCells() {
        val nhwc=ByteArray(8*8*5){-3}
        nhwc[17*5+3]=1
        nhwc[63*5]=-12
        val expected=FloatArray(320)
        expected[3*64+17]=.5f
        expected[63]=-1.125f
        assertArrayEquals(expected,HybridContract.planes(nhwc,.125f,-3),0f)
    }

    @Test fun malformedQuantizationNeverProducesAnAllClear() {
        for(scale in listOf(0f,-1f,Float.NaN,Float.POSITIVE_INFINITY)){
            assertThrows(IllegalArgumentException::class.java){ HybridContract.planes(ByteArray(320),scale,0) }
        }
        assertThrows(IllegalArgumentException::class.java){ HybridContract.planes(ByteArray(319),.5f,0) }
        assertThrows(IllegalArgumentException::class.java){ HybridContract.quantize(floatArrayOf(Float.NaN),.5f,0) }
        assertThrows(IllegalArgumentException::class.java){ HybridContract.quantize(floatArrayOf(.1f),.5f,128) }
    }
}

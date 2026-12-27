package com.uth.smsguard

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class QrYoloTest {
    @Test fun fusedConvolutionsMatchPythonOnAllCells() {
        val weights=File("src/main/res/raw/qr_yolo.bin")
        val net=QrYolo(weights.inputStream())
        val sample=FloatArray(128*128){ ((it*37+(it/128)*53)%256)/255f }
        val expected=checkNotNull(javaClass.getResourceAsStream("/qr_yolo_parity.txt"))
            .bufferedReader().useLines { rows -> rows.map(String::toFloat).toList().toFloatArray() }
        assertEquals(5*8*8,expected.size)
        assertArrayEquals(expected,net.predict(sample),.0002f)
    }
    @Test fun weightsRejectTruncationAndUnknownFormat() {
        for(bytes in listOf("QY01".toByteArray(),"NOPE".toByteArray())){
            val failure=runCatching { QrYolo(bytes.inputStream()) }.exceptionOrNull()
            assertTrue(failure is java.io.EOFException || failure is IllegalArgumentException)
        }
    }
}

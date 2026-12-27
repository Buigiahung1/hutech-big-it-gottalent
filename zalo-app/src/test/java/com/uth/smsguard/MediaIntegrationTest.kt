package com.uth.smsguard

import com.uth.smsguard.platform.inbox.Decision
import org.junit.Assert.*
import org.junit.Test

class MediaIntegrationTest {
    @Test fun officeAndPdfTextAreBoundedWithoutFollowingLinks(){
        fun zip(xml:String):ByteArray {
            val stream=java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(stream).use {
                it.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
                it.write(xml.toByteArray())
                it.closeEntry()
            }
            return stream.toByteArray()
        }
        val office=zip("<w:document><w:p><w:t>Gui ma OTP</w:t><w:t>cho toi ngay</w:t></w:p></w:document>")
        assertEquals("Gui ma OTP cho toi ngay",DocumentExcerpt.read(office))
        assertNull(DocumentExcerpt.read(zip("<!DOCTYPE x><w:t>not processed</w:t>")))
        assertNull(DocumentExcerpt.read(zip("x".repeat(600000))))
        assertEquals("https://192.0.2.1/login",DocumentExcerpt.read("%PDF-1.7 /URI (https://192.0.2.1/login)".toByteArray()))
        assertNull(DocumentExcerpt.read("%PDF-1.7 /Encrypt 1 0".toByteArray()))
    }
    @Test fun limitIncludesFinalByteAndRejectsTruncation(){
        assertEquals(8,ScanInput.read(ByteArray(8).inputStream(),8).size)
        assertThrows(ScanInput.TooLarge::class.java){ScanInput.read(ByteArray(9).inputStream(),8)}
        assertNull(ScanInput.sample(Int.MAX_VALUE,Int.MAX_VALUE))
        assertNull(ScanInput.sample(0,100))
        assertEquals(4,ScanInput.sample(4000,3000))
        assertNull(ScanInput.text(byteArrayOf(0,-1)))
        assertNull(ScanInput.text(byteArrayOf(-1,-1)))
        assertEquals("Cảnh báo",ScanInput.text("Cảnh báo".toByteArray()))
    }
    @Test fun installerPreviewAlertsButDoesNotAssumeAFileWasOpened(){
        val engine=Decision(null)
        assertTrue(engine.apply(null,"[File] hoa-don.pdf.apk",0).post)
        assertFalse(engine.apply(null,"Đừng cài file test.apk",1).post)
        assertFalse(engine.apply(null,"[File] bai-tap.pdf",2).post)
        assertFalse(engine.apply(null,"https://example.invalid/intro",3).post)
    }
}

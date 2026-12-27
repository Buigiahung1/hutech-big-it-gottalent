package com.uth.smsguard

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

/** Generated, inert fixtures only. No APK, executable payload or real document. */
class FileRiskTest {
    private fun archive(vararg names:String):ByteArray {
        val data=ByteArrayOutputStream()
        ZipOutputStream(data).use { zip ->
            for(name in names){
                zip.putNextEntry(ZipEntry(name))
                zip.write(1)
                zip.closeEntry()
            }
        }
        return data.toByteArray()
    }

    @Test fun dangerousNameIsNotProofOfFileContents(){
        for(name in listOf("bill.PDF.ApK", "bản sao．ＥＸＥ", "photo.jpg.a\u200Bpk", "tệp.scr. ", "x.xlsm", "x.pdf\u202Egpj")){
            val result=FileRisk.inspect(name,null,byteArrayOf())
            assertTrue(name,result.high)
            assertFalse(result.review)
            assertFalse(result.explanation.contains(name))
        }
        assertTrue(FileRisk.inspect(null,"application/vnd.android.package-archive",byteArrayOf()).high)
        assertFalse(FileRisk.inspect("phiếu.12.2026.pdf","application/pdf","%PDF-1.7".toByteArray()).high)
    }

    @Test fun previewsRequireSpecificAttachmentEvidence(){
        listOf("Hóa đơn.pdf.apk","[File] Cập nhật.APK (3 MB)","Đã gửi tệp: BIÊN LAI.zip.exe",
            "Tài liệu.pdf.a\u200bpk", "https://example.invalid/setup.apk?x=y","file.apk\nKích thước: 2 MB").forEach {
            assertTrue(it,FileRisk.riskyAttachmentPreview(it))
        }
        listOf("Bài giảng: tệp APK", "Không cài file .apk", "Đã gửi một ảnh", "lịch họp.pdf",
            "báo cáo.v2.xlsx", "example.apk.vn", "https://image.example/a.apk.jpg", "https://example.com",
            "https://example.sh", "https://example.so").forEach {
            assertFalse(it,FileRisk.riskyAttachmentPreview(it))
        }
    }

    @Test fun executableSignaturesTakePriorityOverDisplayMetadata(){
        for(magic in listOf("MZ", "\u007fELF", "dex\n035\u0000")){
            assertTrue(FileRisk.inspect("ảnh.jpg","image/jpeg",magic.toByteArray()).high)
        }
        val apk=archive("res/icon.png","AndroidManifest.xml","classes.dex")
        assertTrue(FileRisk.inspect("báo cáo.pdf","application/pdf",apk).high)
        val largeApk=archive("classes.dex",*(1..300).map{"$it.txt"}.toTypedArray())
        assertTrue(FileRisk.inspect("báo cáo.pdf","application/pdf",largeApk).high)
    }

    @Test fun zipDirectoryAndOfficePartsAreCheckedWithoutExtraction(){
        for(n in listOf("folder/receipt.pdf.APK", "xl/vbaProject.bin","word/activeX/activeX1.bin",
            "../escape.txt", "folder\\..\\bad.txt","/absolute.txt")){
            val result=FileRisk.inspect("tệp.zip","application/zip",archive("a.txt",n))
            assertTrue(n,result.high)
            assertFalse(result.explanation.contains(n))
        }
        val plain=archive("[Content_Types].xml","word/document.xml","word/media/logo.png")
        assertFalse(FileRisk.inspect("demo.docx",null,plain).high)
        assertTrue(FileRisk.inspect("demo.pdf","application/pdf",plain).review)
        assertTrue(FileRisk.inspect("demo.zip",null,archive("nested.zip")).review)
    }

    @Test fun unknownEncryptedAndMalformedInputsAreNotCleared(){
        val zip=archive("hello.txt")
        for(i in 0 until zip.size)assertTrue("truncated $i",FileRisk.inspect("sample.zip",null,zip.copyOf(i)).review)
        val end=zip.size-22
        val bogusOffset=zip.clone().apply { for(i in end+16..end+19)this[i]=0xff.toByte() }
        assertTrue(FileRisk.inspect("sample.zip",null,bogusOffset).review)
        val encrypted=zip.clone().apply { this[6]=(this[6].toInt() or 1).toByte() }
        assertTrue(FileRisk.inspect("sample.zip",null,encrypted).review)
        assertTrue(FileRisk.inspect("x.bin",null,byteArrayOf(1,2,3)).review)
        assertTrue(FileRisk.inspect(null,null,byteArrayOf()).review)
        assertTrue(FileRisk.inspect("a.doc",null,ByteArray(9)).review)
        assertTrue(FileRisk.inspect("x.zip",null,archive(*(1..300).map{"$it.txt"}.toTypedArray())).review)
    }

    @Test fun pdfUsesLimitedStructuralChecksOnly(){
        val risky="%PDF-1.7\n<< /S /JavaScript /JS (synthetic) >>\n"
        val result=FileRisk.inspect("private.pdf","application/pdf",risky.toByteArray())
        assertTrue(result.high)
        assertFalse(result.explanation.contains("synthetic"))
        assertFalse(result.explanation.contains("private"))
        assertFalse(FileRisk.inspect("demo.pdf",null,"%PDF-1.7\n/JSON".toByteArray()).high)
        assertTrue(FileRisk.inspect("demo.zip",null,"%PDF-1.7".toByteArray()).review)
    }
}

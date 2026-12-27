package com.uth.smsguard

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ApkForensicsTest {
    // Built using scripts/BuildApkFixture.java, with no signing key, class or executable code.
    private fun fixture()=requireNotNull(javaClass.getResourceAsStream("/inert-axml.fixture")).use { it.readBytes() }
    private val ns="http://schemas.android.com/apk/res/android"
    private fun sampleDex():ByteArray=ZipInputStream(fixture().inputStream()).use { input ->
        check(input.nextEntry.name=="AndroidManifest.xml")
        check(input.nextEntry.name=="classes.dex")
        val dex=input.readBytes()
        check(input.nextEntry==null)
        dex
    }
    private fun zip(vararg entries:Pair<String,ByteArray>):ByteArray {
        val bytes=ByteArrayOutputStream()
        ZipOutputStream(bytes).use { stream->
            entries.forEach { (name,data)->
                stream.putNextEntry(ZipEntry(name))
                stream.write(data)
                stream.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test fun reportExplainsBothSourcesInsteadOfStoppingAtFileExtension() {
        val report=FileRisk.inspect("demo.apk",null,fixture())
        assertTrue(report.high)
        assertTrue(report.explanation, "RECEIVE_SMS" in report.explanation)
        assertTrue(report.explanation, "DexClassLoader" in report.explanation)
    }

    @Test fun inertBinaryXmlFixtureHasNoExecutableClassesOrMethods() {
        val bytes=fixture()
        val file=FileRisk.inspect("private-photo.jpg","image/jpeg",bytes)
        val apk=requireNotNull(file.apk)
        assertTrue(file.high)
        assertTrue(apk.complete)
        assertTrue(apk.combo)
        assertEquals(setOf("BIND_ACCESSIBILITY_SERVICE","SYSTEM_ALERT_WINDOW","RECEIVE_SMS"),apk.permissions)
        assertEquals(setOf("performGlobalAction","setComponentEnabledSetting","DexClassLoader","MediaProjection"),apk.apis)
        assertEquals("28e1c1fcb0823cd7883e7705ad7ddd32ffde3c349e97d699b6767bac2f6e0332",apk.sha256)
        assertFalse(file.explanation.contains("private-photo"))
        assertFalse(file.explanation.contains("fixturedemo"))
        val header=ByteBuffer.wrap(sampleDex()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(4,header.getInt(56))
        assertEquals(0,header.getInt(88))
        assertEquals(0,header.getInt(96))
    }

    @Test fun serviceProtectionAndDexIndicatorsAreNotPlainSubstringMatches() {
        val xml="""<manifest xmlns:a="$ns" xmlns:other="urn:test">
          <uses-permission a:name="android.permission.RECEIVE_SMS"/>
          <uses-permission other:name="android.permission.SYSTEM_ALERT_WINDOW"/>
          <application a:label="android.permission.SYSTEM_ALERT_WINDOW">
            <service a:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"/>
          </application>
        </manifest>"""
        val report=FileRisk.inspect("note.zip",null,zip(
            "assets/sample.txt" to "MediaProjection".toByteArray(),
            "AndroidManifest.xml" to xml.toByteArray(),
            "classes.dex" to "performGlobalAction".toByteArray()))
        val apk=requireNotNull(report.apk)
        assertEquals(setOf("BIND_ACCESSIBILITY_SERVICE","RECEIVE_SMS"),apk.permissions)
        assertFalse(apk.combo)
        assertFalse(apk.complete)
        assertTrue(apk.apis.isEmpty())
    }

    @Test fun secondaryDexStillScannedIfPrimaryUnreadableAndNamesAreNotDuplicated() {
        val data=zip(
            "classes.dex" to byteArrayOf(1),
            "AndroidManifest.xml" to "<manifest/>".toByteArray(),
            "classes2.dex" to sampleDex(),
            "classes3.dex" to sampleDex())
        val apk=requireNotNull(FileRisk.inspect(null,null,data).apk)
        assertFalse(apk.complete)
        assertEquals(4,apk.apis.size)
        assertTrue(apk.permissions.isEmpty())
    }

    @Test fun unsafeOrTooLargeManifestGivesNoInventedPermissions() {
        val xml="""<!DOCTYPE manifest [<!ENTITY custom "android.permission.RECEIVE_SMS">]>
            <manifest xmlns:a="$ns"><uses-permission a:name="&custom;"/></manifest>"""
        for(bytes in listOf(xml.toByteArray(),ByteArray(512*1024+1),byteArrayOf(3,0,8,0))){
            val report=FileRisk.inspect("app.apk",null,zip(
                "AndroidManifest.xml" to bytes,
                "classes.dex" to sampleDex()))
            val apk=requireNotNull(report.apk)
            assertTrue(report.high)
            assertTrue(apk.permissions.isEmpty())
            assertFalse(apk.complete)
            assertEquals(4,apk.apis.size)
        }
    }

    @Test fun impossibleLengthsLocalNameMismatchAndEarlyTruncationStayHighButPartial() {
        val malicious=fixture()
        val b=ByteBuffer.wrap(malicious).order(ByteOrder.LITTLE_ENDIAN)
        val dir=b.getInt(malicious.size-6)
        b.putInt(dir+24,Int.MAX_VALUE)
        for(data in listOf(malicious,fixture().apply{this[30]=0},fixture().copyOf(16))){
            val report=FileRisk.inspect("apk.bin","application/vnd.android.package-archive",data)
            assertTrue(report.high)
            val apk=requireNotNull(report.apk)
            assertFalse(apk.complete)
            assertTrue(apk.permissions.isEmpty())
        }
    }

    @Test fun unrelatedArchiveDoesNotProduceApkEvidence() {
        val data=zip("notes.txt" to "AndroidManifest.xml\nclasses.dex\nRECEIVE_SMS".toByteArray())
        assertNull(FileRisk.inspect("note.zip",null,data).apk)
    }

    @Test fun seekableApkReadsOnlyTheGrantedSliceAndRejectsExcessSize() {
        val path=Files.createTempFile("uth-inert-",".fixture")
        try {
            val data=fixture()
            Files.write(path,byteArrayOf(42,0)+data+byteArrayOf(23))
            FileChannel.open(path).use { fd->
                val report=ApkForensicsAnalyzer.inspect(fd,2L,data.size.toLong())
                assertEquals(FileRisk.inspect("demo.apk",null,data).apk,report)
                assertThrows(ScanInput.TooLarge::class.java){
                    ApkForensicsAnalyzer.inspect(fd,0L,200L*1024*1024+1)
                }
                assertThrows(IllegalArgumentException::class.java){
                    ApkForensicsAnalyzer.inspect(fd,Long.MAX_VALUE,400L)
                }
            }
        } finally { Files.delete(path) }
    }

    @Test fun largeApkStreamsPastUnrelatedDataWithoutChangingOtherFilesLimit() {
        val path=Files.createTempFile("uth-large-",".fixture")
        try {
            ZipOutputStream(Files.newOutputStream(path)).use { writer ->
                writer.setLevel(0)
                writer.putNextEntry(ZipEntry("assets/padding"))
                val page=ByteArray(65536)
                repeat(130){writer.write(page)}
                writer.closeEntry()
                ZipInputStream(fixture().inputStream()).use { src ->
                    repeat(2) {
                        writer.putNextEntry(ZipEntry(src.nextEntry.name))
                        src.copyTo(writer)
                        writer.closeEntry()
                    }
                }
            }
            assertTrue(Files.size(path)>ScanInput.MAX_BYTES)
            val digest=MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path).use { input ->
                val block=ByteArray(8192)
                while(true){
                    val n=input.read(block)
                    if(n<0)break
                    digest.update(block,0,n)
                }
            }
            FileChannel.open(path).use { fd ->
                val report=ApkForensicsAnalyzer.inspect(fd,0L,fd.size())
                assertEquals(digest.digest().joinToString(""){"%02x".format(it)},report.sha256)
                assertTrue(report.combo)
                assertTrue(report.complete)
                assertEquals(4,report.apis.size)
                assertEquals(0L,fd.position())
            }
            assertEquals(8*1024*1024, ScanInput.MAX_BYTES)
        } finally { Files.delete(path) }
    }
}

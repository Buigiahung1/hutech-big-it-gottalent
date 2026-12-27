package com.uth.smsguard

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.security.MessageDigest

/** Only the bundled language weights are copied. Images and OCR output stay in RAM. */
internal object VietnameseOcr {
    private const val HASH="79df64caf7bcfb2a27df5042ecb6121e196eada34da774956995747636d5bfa1"
    private fun valid(file:File):Boolean {
        if(!file.isFile || file.length()!=531275L)return false
        val digest=MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        return digest.joinToString(""){"%02x".format(it)}==HASH
    }
    private fun weights(c:Context):File {
        val root=File(c.noBackupFilesDir,"ocr-v1")
        val dir=File(root,"tessdata")
        check(dir.isDirectory || dir.mkdirs())
        val model=File(dir,"vie.traineddata")
        if(!valid(model)){
            val tmp=File.createTempFile("vie",".part",dir)
            try {
                c.resources.openRawResource(R.raw.vie).use { src->tmp.outputStream().use { src.copyTo(it) } }
                check(valid(tmp) && tmp.renameTo(model))
            } finally { if(tmp.exists())tmp.delete() }
        }
        return root
    }
    @Synchronized fun read(c:Context,bitmap:Bitmap):String {
        require(bitmap.width.toLong()*bitmap.height<=3_200_000L)
        val tess=TessBaseAPI()
        return try {
            check(tess.init(weights(c).absolutePath,"vie"))
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
            tess.setImage(bitmap)
            tess.getUTF8Text().orEmpty().take(4096).trim()
        } finally { tess.recycle() }
    }
}

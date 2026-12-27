package com.uth.smsguard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Looper
import java.util.concurrent.ExecutorService
import kotlin.math.roundToInt

internal fun interface InferenceJob { fun cancel() }

/** No file-system overrides: only read assets covered by the APK signature. */
internal object HybridSecurityEngine {
    const val NLP = "scam_nlp.onnx"
    const val TOKENIZER = "tokenizer.json"
    const val QR = "qr_yolo.tflite"

    // Activities own cancellation. Automatic Zalo checks already run on the bounded
    // OfflineZalo/ZaloTopics/ZaloMedia handlers: don't bypass their admission policy.
    fun submit(worker: ExecutorService, work: () -> Unit): InferenceJob =
        HybridRuntime.submit(worker, work)

    private val trusted = setOf("google.com", "vnexpress.net", "vietcombank.com.vn", "uth.edu.vn")
    fun trustedHost(host: String) = host.removePrefix("www.") in trusted

    private val flaggedTlds = setOf("xyz", "top", "click", "tk", "vip", "icu", "cfd")
    private val sensitive = Regex("login|verify|update|bank|vneid|otp|secure|account|wallet|signin|password|confirm", RegexOption.IGNORE_CASE)

    private val serial = Regex("[0-9]{4,}")
    private val mixed = Regex("(?:[a-z]+[0-9]+){3}")

    // Score each parsed destination separately. HTTP is not a certificate check.
    fun lexicalScore(host: String, pathQuery: String, http: Boolean, ip: Boolean, short: Boolean): Int {
        val keyword = sensitive.containsMatchIn(host) || sensitive.containsMatchIn(pathQuery)
        var points = if (ip) 3 else 0
        if (short) points += 2
        if (host.substringAfterLast('.') in flaggedTlds) points += 2
        val labels = host.split('.')
        if (labels.any { it.count { c -> c == '-' } >= 3 }) points += 2
        if (labels.size >= 4) points++
        if (labels.any { it.length >= 20 && it.any(Char::isDigit) }) points++
        if (serial.containsMatchIn(host) || mixed.containsMatchIn(host)) points += 2
        if (keyword) points += if (http) 3 else 1
        return points
    }

    fun urlCheck(c: Context): UrlGate = UrlGate(
        { host,path ->
            requireWorker()
            ThreatIntel.lookup(c,host,path)
        },
        { host ->
            requireWorker()
            if(BuildConfig.FIELD_PACK) HybridRuntime.host(c,host) else null
        }, ThreatIntel::version
    )

    private var previousSms: SmsTransformer? = null
    private var previousQr: QrYolo? = null

    private fun requireWorker() {
        check(Looper.myLooper() == null || Looper.myLooper() !== Looper.getMainLooper())
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
    }

    // Both SMS engines estimate spam, never fraud. They cannot clear a rule or an alert.
    fun spam(c: Context, masked: String): Double {
        requireWorker()
        HybridRuntime.spam(c, masked)?.let { return it }
        val engine = synchronized(SmsTransformer::class.java) {
            previousSms ?: c.resources.openRawResource(R.raw.sms_transformer)
                .use { SmsTransformer(it) }.also { previousSms = it }
        }
        return engine.score(masked)
    }

    // Run only if whole-image decoding failed. No box is treated as a decoded QR.
    fun proposals(c: Context, bitmap: Bitmap): List<Rect> {
        requireWorker()
        var field = false
        return locate(bitmap, { gray ->
            HybridRuntime.qr(c, gray)?.also { field = BuildConfig.FIELD_PACK } ?: run {
                val engine = synchronized(QrYolo::class.java) {
                    previousQr ?: c.resources.openRawResource(R.raw.qr_yolo)
                        .use { QrYolo(it) }.also { previousQr = it }
                }
                engine.predict(gray)
            }
        }, { if (field) .6190392f else .4054651f }, { field })
    }
}

/** Pure conversion code shared by production and JVM tests. */
internal object HybridContract {
    fun square(width: Float, height: Float) =
        height > 0f && width / height in .75f..1.35f

    fun hostIds(host: String): LongArray {
        val name = host.removePrefix("www.")
        return LongArray(48) { i -> when {
            i == 0 -> 3L
            i <= name.length -> 4L + name[i - 1].code
            else -> 0L
        } }
    }

    fun ids(text: String): LongArray {
        val words = SmsTransformer.tokens(text)
        return LongArray(SmsTransformer.LENGTH) { if (it < words.size) words[it].toLong() else 0L }
    }

    fun quantize(gray: FloatArray, scale: Float, zero: Int): ByteArray {
        require(scale.isFinite() && scale > 0 && zero in -128..127)
        return ByteArray(gray.size) { i ->
            require(gray[i].isFinite())
            ((gray[i] / scale).roundToInt().coerceIn(-128 - zero, 127 - zero) + zero).toByte()
        }
    }

    fun planes(nhwc: ByteArray, scale: Float, zero: Int): FloatArray {
        require(nhwc.size == 64 * 5 && scale.isFinite() && scale > 0 && zero in -128..127)
        return FloatArray(nhwc.size) { i ->
            ((nhwc[(i % 64) * 5 + i / 64].toInt() - zero) * scale).also { require(it.isFinite()) }
        }
    }
}

package com.uth.smsguard

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutorService
import kotlin.math.exp

/** Compiled only with the complete, signed-in-APK model pack or the CI runtime flag. */
internal object HybridRuntime {
    private const val TAG = "UthModels"
    private val nlp = Slot<OrtSession>("ONNX")
    private val url = Slot<OrtSession>("Host")
    private val detector = Slot<Interpreter>("LiteRT")

    fun submit(worker: ExecutorService, work: () -> Unit): InferenceJob {
        // Preserve each screen's serial executor and cancellation/timeout behaviour.
        val job = CoroutineScope(worker.asCoroutineDispatcher()).launch {
            runInterruptible { work() }
        }
        return InferenceJob { job.cancel() }
    }

    // A LiteRT interpreter cannot be used concurrently. Isolate the two locks so
    // an image can never delay the text model. Cache at most one session per model.
    private class Slot<T : AutoCloseable>(private val name: String) {
        private var session: T? = null
        private var disabled = false

        @Synchronized fun <R> predict(load: () -> T, infer: (T) -> R): R? {
            if (disabled) return null
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            try {
                val current = session ?: load().also { session = it }
                return infer(current)
            } catch (e: InterruptedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (_: LinkageError) {
                disable()
            } catch (_: Exception) {
                disable()
            }
            return null
        }

        private fun disable() {
            disabled = true
            try { session?.close() } catch (_: Exception) { /* already disabled */ }
            catch (_: LinkageError) { /* unavailable ABI */ }
            session = null
            // Never include exception messages, text, tokens, URLs or scores in logs.
            Log.w(TAG, "$name unavailable; using embedded baseline")
        }
    }

    private fun map(c: Context, asset: String): ByteBuffer = c.assets.openFd(asset).use { fd ->
        require(fd.length in 1L..(8L * 1024 * 1024))
        FileInputStream(fd.fileDescriptor).channel.use {
            it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length).order(ByteOrder.nativeOrder())
        }
    }

    private fun openText(c: Context): OrtSession {
        val config = map(c, HybridSecurityEngine.TOKENIZER)
        require(config.remaining() <= 16384)
        val tokenizer = JSONObject(Charsets.UTF_8.decode(config).toString())
        require(tokenizer.getString("format") == "uth-hash-v1")
        require(tokenizer.getInt("vocab_size") == SmsTransformer.VOCAB)
        require(tokenizer.getInt("max_length") == SmsTransformer.LENGTH)
        return OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(1)
            options.setInterOpNumThreads(1)
            OrtEnvironment.getEnvironment().createSession(map(c, HybridSecurityEngine.NLP), options)
        }
    }

    fun spam(c: Context, text: String): Double? =
        if (BuildConfig.FIELD_PACK) null else nlp.predict({ openText(c) }) { infer(it, HybridContract.ids(text)) }

    fun host(c: Context, host: String): Double? = url.predict({
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(1)
            options.setInterOpNumThreads(1)
            OrtEnvironment.getEnvironment().createSession(map(c, "url_host.onnx"), options)
        }
    }) { infer(it, HybridContract.hostIds(host)) }

    private fun infer(session: OrtSession, ids: LongArray): Double {
        val input = session.inputInfo.entries.single()
        val spec = input.value.info as TensorInfo
        require(input.key == "ids" && spec.type == OnnxJavaType.INT64)
        val shape = longArrayOf(1, SmsTransformer.LENGTH.toLong())
        require(spec.shape.contentEquals(shape))
        val output = session.outputInfo.entries.single()
        val result = output.value.info as TensorInfo
        require(output.key == "logit" && result.type == OnnxJavaType.FLOAT)
        require(result.shape.contentEquals(longArrayOf(1)))
        return try {
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), LongBuffer.wrap(ids), shape).use { tensor ->
                session.run(mapOf("ids" to tensor)).use { values ->
                    val logit = (values[0] as OnnxTensor).floatBuffer.get(0).toDouble()
                    require(logit.isFinite())
                    1.0 / (1.0 + exp(-logit))
                }
            }
        } finally { ids.fill(0L) }
    }

    private fun openQr(c: Context): Interpreter {
        val options = Interpreter.Options().setNumThreads(1)
        return Interpreter(map(c, HybridSecurityEngine.QR), options)
    }

    fun qr(c: Context, gray: FloatArray): FloatArray? = detector.predict({ openQr(c) }) { model ->
        require(model.inputTensorCount == 1 && model.outputTensorCount == 1)
        val input = model.getInputTensor(0)
        val output = model.getOutputTensor(0)
        require(input.dataType() == DataType.INT8 && output.dataType() == DataType.INT8)
        require(input.shape().contentEquals(intArrayOf(1, 128, 128, 1)))
        require(output.shape().contentEquals(intArrayOf(1, 8, 8, 5)))
        require(gray.size == input.numBytes())
        val x = input.quantizationParams()
        val y = output.quantizationParams()
        val pixels = HybridContract.quantize(gray, x.scale, x.zeroPoint)
        val logits = ByteArray(output.numBytes())
        try {
            model.run(ByteBuffer.wrap(pixels), ByteBuffer.wrap(logits))
            HybridContract.planes(logits, y.scale, y.zeroPoint)
        } finally { pixels.fill(0) }
    }
}

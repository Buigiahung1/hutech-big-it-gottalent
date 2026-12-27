package com.uth.smsguard

import android.content.Context
import java.util.concurrent.ExecutorService

/** No promoted assets yet. Use the original models, without shipping native runtimes. */
internal object HybridRuntime {
    fun submit(worker: ExecutorService, work: () -> Unit): InferenceJob {
        val task = worker.submit { work() }
        return InferenceJob { task.cancel(true) }
    }

    fun host(c: Context, host: String): Double? = null
    fun spam(c: Context, text: String): Double? = null
    fun qr(c: Context, gray: FloatArray): FloatArray? = null
}

package com.uth.smsguard.platform.inbox

/** Production never records field diagnostics. */
@Suppress("UNUSED_PARAMETER")
internal object FieldProbe {
    fun begin(): String? = null
    fun child(parent: String?, body: String): String? = null
    fun decision(id: String?, result: Outcome?, received: Long) = Unit
    fun mark(id: String?, stage: String, received: Long) = Unit
}

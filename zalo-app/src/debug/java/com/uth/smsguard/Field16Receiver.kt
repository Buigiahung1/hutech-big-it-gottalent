package com.uth.smsguard

import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.*
import android.service.notification.StatusBarNotification
import android.util.Log
import com.uth.smsguard.platform.inbox.ZaloInbox
import com.uth.smsguard.platform.inbox.ZaloMonitor
import java.util.concurrent.atomic.AtomicBoolean

/** Shell-only debug probe. No caller-provided message, file, host or permission changes. */
class Field16Receiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "UthField16"
        private val busy = AtomicBoolean()
        private fun pss() = Debug.getPss()
        private fun bench(name: String, call: () -> Unit) {
            val before = pss()
            val first = SystemClock.elapsedRealtimeNanos()
            call()
            val initial = SystemClock.elapsedRealtimeNanos() - first
            repeat(5) { call() }
            val times = LongArray(50) {
                val start = SystemClock.elapsedRealtimeNanos()
                call()
                SystemClock.elapsedRealtimeNanos() - start
            }
            times.sort()
            Log.i(TAG,"model=$name n=50 firstNs=$initial meanNs=${times.sum()/50} p50Ns=${times[24]} p95Ns=${times[47]} p99Ns=${times[49]} beforeKiB=$before afterKiB=${pss()}")
        }
    }
    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.FIELD_PACK || !busy.compareAndSet(false,true)) return
        val c = context.applicationContext
        val done = goAsync()
        fun finish() { busy.set(false); done.finish() }
        val handler = Handler(Looper.getMainLooper())
        if (intent.action == "uth.FIELD16_ALERT") {
            try {
                val enabled = ZaloMonitor.enabled(c)
                val access = ZaloMonitor.hasAccess(c)
                val connected = ZaloMonitor.connected
                Log.i(TAG,"fixture enabled=$enabled access=$access connected=$connected")
                if (!enabled || !access || !connected) { finish(); return }
                val nm = c.getSystemService(NotificationManager::class.java)
                if (nm.activeNotifications.any { it.id == 21 }) {
                    Log.i(TAG,"blocked=existing_alert"); finish(); return
                }
                val now = System.currentTimeMillis()
                val n = Notification.Builder(c,"fixture").setSmallIcon(R.drawable.ic_sms_alert)
                    .setContentTitle("UTH Demo").setContentText("Kiểm thử http://example.invalid/update")
                    .setWhen(now).build()
                val record = StatusBarNotification("com.zing.zalo","com.zing.zalo",1601,"QA",
                    Process.myUid(),Process.myPid(),0,n,Process.myUserHandle(),now)
                val prev = ZaloMonitor.latestAlert
                ZaloInbox(c).receive(record)
                handler.postDelayed({
                    try {
                        val changed = prev !== ZaloMonitor.latestAlert && ZaloMonitor.sender == "UTH Demo"
                        val active = nm.activeNotifications.any { it.id == 21 && it.postTime >= now }
                        Log.i(TAG,"simulated=true matched=$changed urgent=${changed && ZaloMonitor.last?.rule?.urgent == true} active21=$active")
                    } finally { finish() }
                },2500)
            } catch (_: Exception) { Log.e(TAG,"fixture failed"); finish() }
            return
        }
        if (intent.action != "uth.FIELD16_BENCH") { finish(); return }
        Thread({
            try {
                val image = c.assets.open("field_qr.png").use { BitmapFactory.decodeStream(it) }
                val small = Bitmap.createScaledBitmap(image,128,128,true)
                val gray = FloatArray(16384) { (small.getPixel(it%128,it/128) and 255)/255f }
                small.recycle()
                if (image !== small) image.recycle()
                bench("URL") { checkNotNull(HybridRuntime.host(c,"example.invalid")) }
                bench("QR") { checkNotNull(HybridRuntime.qr(c,gray)) }
                ThreatIntel.matches(c,"example.invalid")
                checkNotNull(ThreatIntel.version())
                Log.i(TAG,"offline threat version="+ThreatIntel.version())
                bench("Bloom") { ThreatIntel.lookup(c,"example.invalid","/demo") }
                val decision=com.uth.smsguard.platform.inbox.Decision(
                    com.uth.smsguard.platform.inbox.loadH0(c), HybridSecurityEngine.urlCheck(c))
                bench("Text") {
                    val out=decision.apply(null,"Kiểm thử http://example.invalid/update",0)
                    check(out.rule.urgent && out.ai!=null && !out.failed)
                }
                Log.i(TAG,"benchmark complete")
            } catch (e:Exception) { Log.e(TAG,"failure="+e.javaClass.simpleName) }
            finally { finish() }
        },"QA16").start()
    }
}

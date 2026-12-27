package com.uth.smsguard

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.uth.smsguard.platform.inbox.ZaloMonitor

/**
 * Event-driven while the process is alive. No wake locks, persistent service, privilege
 * escalation, or attempt to reverse a user's choices. Reconcile again on process start.
 */
internal object AntiTamperingWatchdog {
    private const val GRACE=10_000L
    private const val RECHECK=60_000L
    private val main=Handler(Looper.getMainLooper())
    private var observer:ContentObserver?=null
    private var appOps:AppOpsManager.OnOpChangedListener?=null
    private var pending:Runnable?=null
    private var poll:Runnable?=null

    fun refresh(c:Context) {
        val app=c.applicationContext
        if(Looper.myLooper()!=Looper.getMainLooper()){ main.post {refresh(app)};return }
        checkState(app,false)
    }

    private fun checkState(c:Context,afterGrace:Boolean) {
        val prefs=c.getSharedPreferences("guard_v19",Context.MODE_PRIVATE)
        val before=prefs.getInt("observed",0)
        val enabled=ZaloMonitor.enabled(c)
        if(!enabled) {
            if(before!=0)prefs.edit().remove("observed").apply()
            if(poll!=null) {
                stop(c)
                c.getSystemService(NotificationManager::class.java)?.cancel(GuardNotice.LOST)
            }
            return
        }
        if(poll==null)start(c)
        val overlay=try { Settings.canDrawOverlays(c) }
            catch(_:SecurityException){before and GuardState.OVERLAY!=0}
        val now=GuardState.flags(true,ZaloMonitor.hasAccess(c),ZaloMonitor.connected,overlay)
        val lost=GuardState.loss(before,now)
        // Rebinds and cold starts can temporarily lack a connection. Permission loss is immediate.
        val wait=lost and GuardState.LINK!=0 && !afterGrace
        if(wait && pending==null){
            pending=Runnable{ pending=null; checkState(c,true) }.also {main.postDelayed(it,GRACE)}
        }else if(!wait){
            pending?.let{main.removeCallbacks(it)}
            pending=null
        }
        val notify=if(wait)lost and GuardState.LINK.inv() else lost
        var recorded=if(wait)now or GuardState.LINK else now
        if(notify!=0) {
            val details=buildString {
                if(notify and GuardState.ACCESS!=0)append("Quyền đọc thông báo đã tắt. ")
                if(notify and GuardState.LINK!=0)append("Mất kết nối dịch vụ thông báo. ")
                if(notify and GuardState.OVERLAY!=0)append("Quyền hiển thị trên ứng dụng khác đã tắt. ")
                append("Nếu bạn không thay đổi, hãy kiểm tra cài đặt. Đây chưa phải bằng chứng có mã độc.")
            }
            val settings=if(notify==GuardState.OVERLAY)
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+c.packageName))
            else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            // Preserve a missed transition for retry if notifications themselves were disabled.
            if(!GuardNotice.send(c,GuardNotice.LOST,details,settings))recorded=recorded or notify
        }
        if(before!=recorded)prefs.edit().putInt("observed",recorded).apply()
    }

    private fun start(c:Context) {
        val callback=object:ContentObserver(main){
            override fun onChange(selfChange:Boolean){refresh(c)}
        }
        try {
            c.contentResolver.registerContentObserver(Settings.Secure.getUriFor("enabled_notification_listeners"),
                false,callback)
            observer=callback
        } catch(_:SecurityException){ /* Listener callbacks and non-waking checks remain available. */ }
        val op=AppOpsManager.OnOpChangedListener { _,pkg ->
            if(pkg==null || pkg==c.packageName)main.post{refresh(c)}
        }
        try {
            c.getSystemService(AppOpsManager::class.java)?.startWatchingMode(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,c.packageName,op)
            appOps=op
        } catch(_:SecurityException){ /* Never request overlay access just to watch its state. */ }
        poll=object:Runnable {
            override fun run(){
                checkState(c,false)
                if(poll===this)main.postDelayed(this,RECHECK)
            }
        }.also{main.postDelayed(it,RECHECK)}
    }
    private fun stop(c:Context) {
        poll?.let{main.removeCallbacks(it)}
        pending?.let{main.removeCallbacks(it)}
        poll=null
        pending=null
        observer?.let{runCatching { c.contentResolver.unregisterContentObserver(it) }}
        appOps?.let{runCatching { c.getSystemService(AppOpsManager::class.java)?.stopWatchingMode(it) }}
        observer=null
        appOps=null
    }
}

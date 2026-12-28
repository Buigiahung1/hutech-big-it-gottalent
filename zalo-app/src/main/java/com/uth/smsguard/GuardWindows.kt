package com.uth.smsguard

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.Window

internal object GuardWindows {
    private const val SECURE = android.view.WindowManager.LayoutParams.FLAG_SECURE
    private val windows = java.util.WeakHashMap<Window, Boolean>()
    private val banners = java.util.WeakHashMap<android.view.View, android.view.WindowManager>()
    private fun prefs(c:Context) = c.getSharedPreferences("privacy_screen", Context.MODE_PRIVATE)
    fun enabled(c:Context) = prefs(c).getBoolean("enabled", true)
    private fun applyFlag(window:Window, on:Boolean) {
        if(on) window.addFlags(SECURE) else window.clearFlags(SECURE)
    }
    fun setEnabled(c:Context, on:Boolean) {
        prefs(c).edit().putBoolean("enabled", on).apply()
        windows.keys.toList().forEach { applyFlag(it, on) }
        banners.entries.toList().forEach { (view, manager) ->
            if(view.isAttachedToWindow) {
                val params = view.layoutParams as android.view.WindowManager.LayoutParams
                params.flags = if(on) params.flags or SECURE else params.flags and SECURE.inv()
                manager.updateViewLayout(view, params)
            }
        }
    }
    fun attachBanner(view:android.view.View, manager:android.view.WindowManager, params:android.view.WindowManager.LayoutParams) {
        if(enabled(view.context)) params.flags = params.flags or SECURE
        manager.addView(view, params)
        banners[view] = manager
    }
    fun protect(activity:Activity)=protect(activity.window)
    fun protect(window:Window) {
        windows[window] = true
        applyFlag(window, enabled(window.context))
        window.decorView.filterTouchesWhenObscured=true
        if(Build.VERSION.SDK_INT>=31){
            try { window.setHideOverlayWindows(true) }
            catch(_:SecurityException){ /* Keep filtering obscured touches on restricted ROMs. */ }
        }
    }
}

internal fun android.app.AlertDialog.Builder.showShielded():android.app.AlertDialog =
    create().also { dialog ->
        dialog.window?.let(GuardWindows::protect)
        dialog.show()
    }

internal object GuardNotice {
    private const val CHANNEL="uth_guard_v19"
    const val LOST=191
    const val COVER=192
    fun send(c:Context,id:Int,details:String,settings:Intent?=null):Boolean {
        return try {
            val manager=c.getSystemService(NotificationManager::class.java) ?: return false
            if(!manager.areNotificationsEnabled())return false
            if(manager.getNotificationChannel(CHANNEL)==null)
                manager.createNotificationChannel(NotificationChannel(CHANNEL,
                    "Bảo vệ thiết bị",NotificationManager.IMPORTANCE_HIGH).apply{
                    lockscreenVisibility=Notification.VISIBILITY_PRIVATE
                })
            if(manager.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE)return false
            val overlay=id==COVER
            val title=if(overlay)"Cẩn thận: cửa sổ che ứng dụng" else "Bảo vệ bị gián đoạn"
            val source=if(overlay)"OVERLAY" else "WATCHDOG"
            val report=SecurityReport.pending(c,source,details)
            val text=details+"\n"+SecurityReport.summary(source,details)
            val notice=Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.ic_sms_alert)
                .setContentTitle(title).setContentText(details).setStyle(Notification.BigTextStyle().bigText(text))
                .setColor(0xffdc2626.toInt()).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.ic_sms_alert)
                    .setContentTitle("AntiScam UTH").setContentText("Mở khóa để kiểm tra cảnh báo.").build())
                .setContentIntent(report)
                .addAction(Notification.Action.Builder(null,"Báo cáo",report).build())
            if(settings!=null){
                val action=PendingIntent.getActivity(c,id,settings,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                notice.addAction(Notification.Action.Builder(null,"Kiểm tra quyền",action).build())
            }
            if(overlay)notice.setTimeoutAfter(120_000)
            manager.notify(id,notice.build())
            true
        } catch(_:RuntimeException){false}
    }
}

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
    fun protect(activity:Activity)=protect(activity.window)
    fun protect(window:Window) {
        window.decorView.filterTouchesWhenObscured=true
        if(Build.VERSION.SDK_INT>=31){
            try { window.setHideOverlayWindows(true) }
            catch(_:SecurityException){ /* Keep filtering obscured touches on restricted ROMs. */ }
        }
    }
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

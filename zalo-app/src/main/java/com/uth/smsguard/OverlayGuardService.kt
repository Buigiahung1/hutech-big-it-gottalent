package com.uth.smsguard

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import java.lang.ref.WeakReference

/**
 * Separate from Zalo. No event text, event source, title, node traversal, gesture or screenshot.
 * Android reports interactive windows only and does not expose raw LayoutParams window types.
 * This is an overlap warning, not evidence that an app has stolen anything.
 */
class OverlayGuardService:AccessibilityService() {
    companion object {
        private var bound=WeakReference<OverlayGuardService>(null)
        private fun prefs(c:Context)=c.getSharedPreferences("guard_v19",Context.MODE_PRIVATE)
        private fun consent(c:Context)=prefs(c).getBoolean("overlap_opt_in",false)
        fun label(c:Context)=when {
            !consent(c)->"Cảnh báo cửa sổ phủ"
            bound.get()==null->"Cửa sổ phủ · Chờ cấp quyền"
            else->"Cửa sổ phủ · Đang bật"
        }
        fun off(c:Context){
            prefs(c).edit().putBoolean("overlap_opt_in",false).apply()
            bound.get()?.apply {
                clear()
                try { disableSelf() } catch(_:RuntimeException) {
                    // The local consent gate remains closed even if the binder disappeared.
                }
            }
        }
        private fun open(c:Activity){
            prefs(c).edit().putBoolean("overlap_opt_in",true).apply()
            if(bound.get()!=null)return
            try{ c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            catch(_:RuntimeException){
                off(c)
                Toast.makeText(c,"Không mở được cài đặt Trợ năng.",Toast.LENGTH_LONG).show()
            }
        }
        fun configure(c:Activity){
            val active=consent(c)
            val enabled=active && bound.get()!=null
            val dialog=AlertDialog.Builder(c).setTitle(R.string.overlay_guard_name)
                .setMessage("Trợ năng cho phép truy cập màn hình. AntiScam chỉ xét mã ứng dụng và vị trí, loại, lớp cửa sổ trên máy. Không đọc chữ, OTP, lưu ảnh hay gửi dữ liệu.\n\n"+
                    "Hỗ trợ VNeID, MoMo, Zalopay, VCB, BIDV, MB, Techcombank, VietinBank và Agribank. Android có thể ẩn cửa sổ; cảnh báo không đồng nghĩa có mã độc.")
                .setNegativeButton("Đóng",null)
            if(enabled)dialog.setPositiveButton("Tắt cảnh báo"){_,_->off(c);c.recreate()}
            else {
                dialog.setPositiveButton("Đồng ý · Trợ năng"){_,_->open(c);if(bound.get()!=null)c.recreate()}
                if(active)dialog.setNeutralButton("Hủy yêu cầu"){_,_->off(c);c.recreate()}
            }
            dialog.show().window?.let { GuardWindows.protect(it) }
        }
    }

    private val main=Handler(Looper.getMainLooper())
    private val throttle=GuardState.Cooldown()
    private var targetId=-1
    private var target:String?=null
    private var queued=false
    private val scan=Runnable {
        queued=false
        try { inspect() } catch(_:RuntimeException) { clear() }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        bound=WeakReference(this)
    }
    override fun onAccessibilityEvent(event:AccessibilityEvent) {
        if(!consent(this) || !Accounts.local(this).active()){clear();return}
        if(event.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED){
            val owner=event.packageName?.toString().orEmpty()
            if(event.windowId>=0 && GuardState.sensitive(owner)){
                targetId=event.windowId
                target=owner
            }else if(event.windowId==targetId && owner!=target){clear()}
        }
        if(targetId<0 || queued)return
        queued=true
        main.postDelayed(scan,65L)
    }
    private fun inspect(){
        if(!consent(this) || !Accounts.local(this).active() ||
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false){clear();return}
        val current=windows ?: return
        try {
            val base=current.firstOrNull { it.id==targetId && it.type==AccessibilityWindowInfo.TYPE_APPLICATION }
                ?: return clear()
            val otherActive=current.any{it.id!=base.id && it.type==AccessibilityWindowInfo.TYPE_APPLICATION &&
                (it.isActive || it.isFocused)}
            val area=Rect().also(base::getBoundsInScreen)
            if(area.isEmpty)return
            for(top in current){
                if(top.layer<=base.layer || top.isInPictureInPictureMode)continue
                if(top.type!=AccessibilityWindowInfo.TYPE_SYSTEM &&
                    top.type!=AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY)continue
                if(!GuardState.foreground(base.isActive || base.isFocused,top.isActive || top.isFocused,otherActive))continue
                val bounds=Rect().also(top::getBoundsInScreen)
                val overlap=Rect.intersects(area,bounds)
                if(!overlap)continue
                // Skip system chrome, our own reminders, and unknown or package-visibility-filtered owners.
                val external=thirdParty(top)
                if(GuardState.suspicious(base.layer,top.layer,overlap,external)){
                    if(throttle.allow(SystemClock.elapsedRealtime()))GuardNotice.send(this,GuardNotice.COVER,
                        "Cửa sổ ứng dụng khác đang che một phần màn hình nhạy cảm. Đóng cửa sổ lạ trước khi nhập mật khẩu hoặc OTP.")
                    return
                }
            }
        }finally{
            if(Build.VERSION.SDK_INT<33)for(item in current){
                @Suppress("DEPRECATION")
                item.recycle()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun thirdParty(window:AccessibilityWindowInfo):Boolean {
        // No lookup on the banking app's UI. Only the candidate's root owner is used.
        val ownerNode=(if(Build.VERSION.SDK_INT>=33)window.getRoot(0) else window.root) ?: return false
        val owner=try {ownerNode.packageName?.toString()}finally {
            if(Build.VERSION.SDK_INT<33)ownerNode.recycle()
        } ?: return false
        if(owner==packageName || owner==target || owner=="android")return false
        val app=try {packageManager.getApplicationInfo(owner,0)}
            catch(_:PackageManager.NameNotFoundException){return false}
            catch(_:SecurityException){return false}
        return app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)==0
    }
    private fun clear(){
        targetId=-1
        target=null
        main.removeCallbacks(scan)
        queued=false
    }
    override fun onInterrupt(){clear()}
    override fun onUnbind(intent:Intent):Boolean {
        clear()
        bound.clear()
        return super.onUnbind(intent)
    }
    override fun onDestroy(){
        clear()
        bound.clear()
        super.onDestroy()
    }
}

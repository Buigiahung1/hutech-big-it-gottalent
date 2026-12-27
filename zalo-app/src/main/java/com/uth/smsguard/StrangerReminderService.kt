package com.uth.smsguard

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.uth.smsguard.platform.inbox.ZaloMonitor
import java.lang.ref.WeakReference

/** Local opt-in reminder. Never inspect text, descriptions, event source or conversation rows. */
class StrangerReminderService:AccessibilityService() {
    companion object {
        private const val KEY="stranger_reminder_v1"
        private var bound=WeakReference<StrangerReminderService>(null)
        fun connected()=bound.get()!=null
        fun consent(c:Context)=c.getSharedPreferences("zalo",Context.MODE_PRIVATE).getBoolean(KEY,false)
        fun setConsent(c:Context,on:Boolean){
            c.getSharedPreferences("zalo",Context.MODE_PRIVATE).edit().putBoolean(KEY,on).apply()
            if(!on)bound.get()?.apply { stopWatching();disableSelf() }
        }
    }

    private val main=Handler(Looper.getMainLooper())
    private val gate=StrangerGate()
    private var banner:TextView?=null
    private var expires=0L
    private var scheduled=false
    private val scan=Runnable { scheduled=false;inspect() }
    private val visibleCheck=object:Runnable {
        override fun run(){
            if(banner==null)return
            if(SystemClock.elapsedRealtime()>=expires){hide();return}
            val current=banner
            inspect()
            if(banner!=null && banner===current)main.postDelayed(this,400L)
        }
    }
    override fun onServiceConnected(){
        bound=WeakReference(this)
        trace("connected")
        // Service may rebind after the window-open event was delivered.
        scheduleScan()
    }
    override fun onAccessibilityEvent(event:AccessibilityEvent){
        if(event.packageName?.toString()=="com.zing.zalo")scheduleScan()
    }
    private fun scheduleScan(){
        if(scheduled || !consent(this))return
        scheduled=true
        main.postDelayed(scan,75L)
    }

    private fun inspect(){
        if(!consent(this) || !ZaloMonitor.enabled(this) ||
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false){
            stopWatching();return
        }
        try {
            val root=rootInActiveWindow ?: return stopWatching()
            try {
                if(!gate.allowed(consent(this),ZaloMonitor.enabled(this),root.packageName))return stopWatching()
                val bar=visible(root,"chat_layout_function_privacy_old")
                val button=visible(root,"tv_function_privacy")
                val chat=visible(root,"chat_input_bar_container") || visible(root,"main_chat_view")
                    || visible(root,"chatinput_text")
                trace("chat=$chat bar=$bar button=$button")
                if(gate.enter(root.windowId,chat,bar,button))showReminder()
                else if(!chat || !bar || !button)hide()
            }finally{root.releaseNode()}
        }catch(_:RuntimeException){
            trace("window_unavailable")
            stopWatching()
        }
    }
    private fun AccessibilityNodeInfo.releaseNode(){
        // Only older Android versions use pooled accessibility nodes.
        if(android.os.Build.VERSION.SDK_INT<33)recycle()
    }
    private fun visible(root:AccessibilityNodeInfo,id:String):Boolean {
        for(pkg in arrayOf("app","com.zing.zalo")){
            val nodes=root.findAccessibilityNodeInfosByViewId("$pkg:id/$id") ?: continue
            try {
                if(nodes.any { it.isVisibleToUser && it.packageName?.toString()=="com.zing.zalo" })return true
            }finally{nodes.forEach { it.releaseNode() }}
        }
        return false
    }
    private fun showReminder(){
        hide()
        val dp=resources.displayMetrics.density
        val pad=(16*dp).toInt()
        val view=TextView(this).apply {
            setText(R.string.stranger_warning)
            setTextColor(Color.WHITE)
            textSize=19f
            uthText(UthFont.SEMIBOLD)
            setPadding(pad,pad,pad,pad)
            background=GradientDrawable().apply{cornerRadius=10*dp;setColor(Color.rgb(185,28,28))}
        }
        val flags=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_SECURE
        val params=WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,PixelFormat.TRANSLUCENT).apply {
            gravity=Gravity.TOP
            y=(100*dp).toInt()
        }
        val wm=getSystemService(WindowManager::class.java) ?: return
        wm.addView(view,params)
        banner=view
        val preferred=if(android.os.Build.VERSION.SDK_INT>=29)
            getSystemService(AccessibilityManager::class.java)?.getRecommendedTimeoutMillis(
                StrangerGate.MIN_READ_MS,AccessibilityManager.FLAG_CONTENT_TEXT) ?: 0
            else 0
        expires=SystemClock.elapsedRealtime()+StrangerGate.readingTime(preferred)
        trace("shown")
        main.postDelayed(visibleCheck,400L)
    }
    private fun hide(){
        main.removeCallbacks(visibleCheck)
        val view=banner ?: return
        banner=null
        try{getSystemService(WindowManager::class.java)?.removeViewImmediate(view)}
        catch(_:IllegalArgumentException){ /* already detached */ }
        trace("hidden")
    }
    private fun stopWatching(){
        main.removeCallbacks(scan)
        scheduled=false
        gate.leave()
        hide()
    }
    override fun onInterrupt()=stopWatching()
    override fun onUnbind(intent:Intent):Boolean {
        stopWatching()
        if(bound.get()===this)bound.clear()
        return super.onUnbind(intent)
    }
    override fun onDestroy(){
        stopWatching()
        if(bound.get()===this)bound.clear()
        super.onDestroy()
    }
    private fun trace(state:String){
        if(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE!=0 && Log.isLoggable("UthGuard",Log.DEBUG))
            Log.d("UthGuard",state)
    }
}

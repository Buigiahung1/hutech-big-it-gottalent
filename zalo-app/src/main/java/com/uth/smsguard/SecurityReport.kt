package com.uth.smsguard

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.work.Configuration
import org.json.JSONObject

class SecurityApplication:Application(), Configuration.Provider {
    // The existing BulletinJob uses platform JobScheduler ID 4401.
    override val workManagerConfiguration:Configuration
        get()=Configuration.Builder().setJobSchedulerJobIdRange(10_000,19_999).build()

    override fun onCreate(){
        super.onCreate()
        ThreatIntel.prepare(this)
        AntiTamperingWatchdog.refresh(this)
    }
}

internal object SecurityReport {
    fun summary(source:String,details:String)=Evidence.guard(source,details).mitre+" · Quy tắc hệ thống"
    private fun intent(c:Context,e:Evidence)=Intent(c,ReportActivity::class.java)
        .putExtra("record",e.payload()).putExtra("time",e.time)
    fun pending(c:Context,source:String,details:String)=pending(c,Evidence.guard(source,details))
    fun pending(c:Context,e:Evidence):PendingIntent {
        val i=intent(c,e).setAction("uth.report."+e.source+"."+e.time)
        return PendingIntent.getActivity(c,0,i,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    fun open(a:Activity,e:Evidence){a.startActivity(intent(a,e))}
}

/** No storage permission. The only persistent output is a document chosen by the user. */
@Suppress("DEPRECATION")
class ReportActivity:Activity(){
    private var waiting=false
    override fun onCreate(state:Bundle?){
        AppColors.applyTo(this)
        super.onCreate(state)
        GuardWindows.protect(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val payload=intent.getStringExtra("record")
        if(!Accounts.local(this).active() || payload.isNullOrBlank() || payload.length>8192){
            finish();return
        }
        waiting=state?.getBoolean("waiting")==true
        val page=ScanPage(this,getString(R.string.forensic_report))
        page.result(payload)
        page.label("SHA-256 · "+Evidence.checksum(payload),13,top=14)
        page.label("Không kèm tin nhắn, tên người gửi hay liên kết. Mã băm kiểm tra nội dung báo cáo, không phải chữ ký số.",14,top=10)
        page.action(R.string.save_evidence,true){
            if(waiting)return@action
            try {
                waiting=true
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type="application/json"
                    putExtra(Intent.EXTRA_LOCAL_ONLY,true)
                    putExtra(Intent.EXTRA_TITLE,"UTH-"+intentTime()+".json")
                },19)
            }catch(_:RuntimeException){waiting=false;message("Không mở được trình lưu.")}
        }
        page.action(R.string.scan_close){finish()}
    }
    private fun intentTime()=intent.getLongExtra("time",0)
    private fun message(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    override fun onSaveInstanceState(out:Bundle){out.putBoolean("waiting",waiting);super.onSaveInstanceState(out)}
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        if(request!=19 || !waiting)return
        waiting=false
        val uri=data?.data ?: return
        if(result!=RESULT_OK || uri.scheme!="content" || !Accounts.local(this).active())return
        val payload=intent.getStringExtra("record") ?: return
        val json=JSONObject().put("schema",1).put("time_ms",intentTime()).put("evidence",payload)
            .put("sha256",Evidence.checksum(payload)).toString(2).toByteArray(Charsets.UTF_8)
        Thread {
            val ok=try{
                requireNotNull(contentResolver.openOutputStream(uri,"wt")).use{it.write(json)}
                true
            }catch(_:Exception){false}
            runOnUiThread{if(!isDestroyed)message(if(ok)"Đã lưu báo cáo" else "Không lưu được báo cáo")}
        }.start()
    }
}

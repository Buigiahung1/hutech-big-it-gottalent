package com.uth.smsguard

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.*
import android.view.WindowManager
import android.widget.*
import java.util.concurrent.Executors

/** One temporary, explicit content grant; no storage, contacts or camera permission. */
class AttachmentActivity:Activity(){
    private val signal=CancellationSignal()
    private val main=Handler(Looper.getMainLooper())
    private lateinit var status:TextView
    private var work:InferenceJob?=null
    private var finished=false
    private val timeout=Runnable {
        cancelScan()
        status.setText(R.string.scan_timeout)
    }
    private companion object {
        // Only one native OCR operation at a time, even after rapid activity switches.
        val worker=Executors.newSingleThreadExecutor()
    }
    @Suppress("DEPRECATION")
    private fun input():Uri? {
        if(intent.action!=Intent.ACTION_SEND ||
            intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION==0)return null
        val clip=intent.clipData ?: return null
        if(clip.itemCount!=1)return null
        val raw=clip.getItemAt(0).uri?.toString() ?: return null
        if(raw.length>8192 || !raw.startsWith("content://"))return null
        val uri=Uri.parse(raw)
        val authority=uri.encodedAuthority ?: return null
        if(!authority.matches(Regex("[a-zA-Z0-9._-]{1,255}")) || uri.path.isNullOrBlank())return null
        if(checkUriPermission(uri,Process.myPid(),Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)
            !=PackageManager.PERMISSION_GRANTED)return null
        return uri
    }
    override fun onCreate(saved:Bundle?){
        AppColors.applyTo(this)
        super.onCreate(saved)
        GuardWindows.protect(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if(!Accounts.local(this).active()){
            startActivity(Intent(this,MainActivity::class.java))
            finish();return
        }
        val uri=try{input()}catch(_:RuntimeException){null}
        setIntent(Intent())
        val page=ScanPage(this,"Kiểm tra ảnh, QR và tệp")
        status=page.result("Đang phân tích trên máy…")
        var evidence:Evidence?=null
        val audit=page.action(R.string.forensic_report){
            evidence?.let { SecurityReport.open(this,it) }
        }.apply { visibility=android.view.View.GONE }
        page.action(R.string.scan_close,true){finish()}
        if(uri==null){
            status.setText(R.string.scan_permission)
            return
        }
        val app=applicationContext
        main.postDelayed(timeout,30000)
        work=HybridSecurityEngine.submit(worker) {
            val report=try { MediaScan.shared(app,uri,signal) }
            catch(_:ScanInput.TooLarge){ScanReport(false,true,"Chỉ nhận tệp đến 8 MiB. Chưa kiểm tra tệp này.")}
            catch(_:Exception){null}
            catch(_:OutOfMemoryError){null}
            catch(_:LinkageError){null}
            main.post {
                if(finished || isFinishing || isDestroyed)return@post
                main.removeCallbacks(timeout)
                val colors=AppColors.from(this)
                if(report!=null && (report.high || report.review)){
                    evidence=report.audit()
                    audit.visibility=android.view.View.VISIBLE
                }
                status.revealResult()
                status.text=when {
                    report==null -> "Không đọc được tệp. Không mở hoặc chuyển tiền khi chưa xác minh."
                    report.high -> colors.verdict(report.render(),Tone.RED)
                    report.review -> colors.verdict(report.render(),Tone.YELLOW)
                    else -> report.render()
                }
                evidence?.let { status.append("\n\n"+it.summary()) }
            }
        }
    }
    private fun cancelScan(){
        finished=true
        main.removeCallbacks(timeout)
        work?.cancel()
        signal.cancel()
    }
    override fun onStop(){
        cancelScan()
        if(::status.isInitialized)status.text=""
        super.onStop()
    }
    override fun onDestroy(){cancelScan();super.onDestroy()}
}

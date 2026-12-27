@file:Suppress("DEPRECATION")
package com.uth.smsguard

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.text.SpannableStringBuilder
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import com.uth.smsguard.platform.inbox.*

/** Process only intentionally shared plain text. Do not open URI payloads or read the clipboard. */
class CheckActivity:Activity(){
    private lateinit var edit:EditText
    private lateinit var result:TextView
    private lateinit var reportAction:Button
    private var currentEvidence:Evidence?=null
    private lateinit var lines:CheckBox
    private val linkInput=MaskedLinkInput {
        seq++
        task?.cancel()
        if(::result.isInitialized)result.setText(R.string.paste_too_long)
    }
    private var seq=0
    private val worker=java.util.concurrent.Executors.newSingleThreadExecutor()
    private var task:InferenceJob?=null
    private fun source():String? {
        val i=intent
        return try{
            if(i.type!="text/plain")return null
            val key=when(i.action){
                Intent.ACTION_SEND->Intent.EXTRA_TEXT
                Intent.ACTION_PROCESS_TEXT->Intent.EXTRA_PROCESS_TEXT
                else->return null
            }
            i.getCharSequenceExtra(key)?.let{
                if(it.length>LocalCheck.MAX_CHARS)null else it.toString().takeIf{v->v.isNotBlank()}
            }
        }catch(_:RuntimeException){null}
    }
    override fun onCreate(b:Bundle?){
        AppColors.applyTo(this)
        super.onCreate(b)
        GuardWindows.protect(this)
        if(!Accounts.local(this).active()){
            startActivity(Intent(this,MainActivity::class.java))
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val shared=intent.action==Intent.ACTION_SEND || intent.action==Intent.ACTION_PROCESS_TEXT
        val input=source()
        linkInput.useSnapshot()
        setIntent(Intent())
        val page=ScanPage(this,"Kiểm tra tin nhắn")
        page.label(if(shared)"Chỉ xét phần đã chọn · Không nhập mã thật."
            else "Dán để kiểm tra ngay · Không nhập mã thật.",top=6)
        edit=EditText(this).apply{
            hint="Dán hoặc nhập tin cần kiểm tra"
            val pad=page.dp(14)
            setPadding(pad,pad,pad,pad)
            background=page.surface()
            setHintTextColor(page.muted)
            textSize=17f;setTextColor(page.ink);minLines=4;maxLines=6;gravity=Gravity.START or Gravity.TOP
            isSaveEnabled=false;importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            uthText()
            imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            // Never place shared digits (including an OTP) in the visible editor.
            filters=linkInput.filters
            if(input!=null)text.replace(0,length(),input)
        }
        page.add(edit,16)
        lines=page.add(CheckBox(this).apply{
            text=getString(R.string.same_sender);textSize=15f;setTextColor(page.ink);minimumHeight=page.dp(48)
            uthText()
            buttonTintList=ColorStateList.valueOf(page.teal)
            isSaveEnabled=false
        },4)
        page.action(R.string.check_now,true){evaluate()}
        result=page.result().apply {
            visibility=View.GONE
            addTextChangedListener(object:android.text.TextWatcher{
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {
                    visibility=if(s.isNullOrEmpty())View.GONE else View.VISIBLE
                    currentEvidence=null
                    if(::reportAction.isInitialized)reportAction.visibility=View.GONE
                }
                override fun afterTextChanged(s:android.text.Editable?) {}
            })
        }
        reportAction=page.action(R.string.forensic_report){
            currentEvidence?.let { SecurityReport.open(this,it) }
        }.apply{visibility=View.GONE}
        page.action(R.string.close_clear){wipe();finish()}
        page.label("Kết quả chỉ để tham khảo.",14,top=12).gravity=Gravity.CENTER
        lines.setOnCheckedChangeListener{_,_->seq++;result.text=""}
        edit.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                val version=++seq
                if(linkInput.rejected){result.setText(R.string.paste_too_long);return}
                result.text=""
                // Only use a block the user inserted in the empty, masked field.
                // Never poll the clipboard or count this as a listener event.
                if(!shared && before==0 && start==0 && count>1 && count==s?.length){
                    edit.post { if(version==seq && !isFinishing && !isDestroyed && edit.text.isNotBlank())evaluate() }
                }
            }
            override fun afterTextChanged(s:android.text.Editable?){}
        })
        if(input!=null)evaluate()
        else if(shared)result.text=getString(R.string.invalid_share)
    }
    private fun evaluate(){
        if(linkInput.rejected){result.setText(R.string.paste_too_long);return}
        val raw=edit.text.toString()
        val multi=lines.isChecked
        val version=++seq
        if(raw.length>LocalCheck.MAX_CHARS || raw.isBlank()){
            result.text=getString(R.string.length_error);return
        }
        if(multi && raw.lines().count{it.isNotBlank()}>8){result.text=getString(R.string.line_limit);return}
        result.text=getString(R.string.checking_local)
        val links=linkInput.snapshot(raw,multi)
        val proofs=linkInput.proofs(raw,multi)
        val ctx=applicationContext
        val colors=AppColors.from(this)
        task?.cancel()
        task=HybridSecurityEngine.submit(worker) {
            var evidence:Evidence?=null
            val output=try{
                val model=try{loadH0(ctx)}catch(_:Exception){null}
                val engine=Decision(model,com.uth.smsguard.HybridSecurityEngine.urlCheck(ctx))
                val outcomes=LocalCheck.evaluate(raw,multi,engine,links,proofs)
                val warning=if(model==null || outcomes.any{it.failed})"AI chưa sẵn sàng. Chỉ kiểm tra theo quy tắc.\n" else ""
                val spam=Advisory.spam(ctx,raw)
                val reports=outcomes.mapIndexedNotNull { j,o ->
                    if(!o.post && o.tone!=Tone.YELLOW)null else Evidence.from(o,"VĂN BẢN").let {
                        if(!multi)it else it.copy(explain="Lượt ${j+1}: "+it.explain)
                    }
                }
                evidence=reports.firstOrNull()?.copy(mitre=reports.map{it.mitre}.distinct().joinToString(" · "),
                    explain=reports.joinToString("\n"){it.explain})
                SpannableStringBuilder(warning).apply {
                    outcomes.forEachIndexed { j,o->
                        if(j>0)append("\n\n")
                        val prefix=if(multi)"Lượt "+(j+1)+" · " else ""
                        append(colors.verdict(prefix+o.label+" · "+o.tone.label,o.tone))
                        if(o.post || j==outcomes.lastIndex)
                            append("\n").append(listOf(o.reason,o.detail).filter{it.isNotBlank()}.joinToString("\n"))
                    }
                    evidence?.let{append("\n\n").append(it.summary())}
                    if(BuildConfig.DEBUG)append("\n\n").append(Advisory.label(spam))
                }
            }catch(_:Exception){"Chưa kiểm tra được. Đừng làm theo yêu cầu khi chưa xác minh."}
            runOnUiThread { if(!isFinishing && !isDestroyed && seq==version){
                result.text=output
                currentEvidence=evidence
                reportAction.visibility=if(evidence!=null)View.VISIBLE else View.GONE
                result.revealResult()
            } }
        }
    }
    private fun wipe(){task?.cancel();seq++;edit.text.clear();result.text=""}
    override fun onDestroy(){worker.shutdownNow();super.onDestroy()}
    override fun onStop(){if(::edit.isInitialized) wipe();super.onStop()}
}

package com.uth.smsguard

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.method.PasswordTransformationMethod
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The account store is local to this installation. No email, SMS or Zalo credentials. */
internal class AccountScreen(private val host:Activity, private val accounts:Accounts) {
    private enum class Mode { LOGIN, REGISTER, RECOVER }
    private var mode=Mode.LOGIN
    private var busy=false
    private val colors=AppColors.from(host)
    private val dark=colors.hero
    private val ink=colors.ink
    private val teal=colors.accent
    private val muted=colors.muted
    private val border=if(colors.night)Color.rgb(100,116,139) else Color.rgb(148,163,184)
    private val full=ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap=ViewGroup.LayoutParams.WRAP_CONTENT
    private fun dp(n:Int)=(host.resources.displayMetrics.density*n+0.5f).toInt()
    private fun box(color:Int,radius:Int)=GradientDrawable().apply {
        setColor(color)
        cornerRadius=dp(radius).toFloat()
    }
    private fun LinearLayout.place(view:View,top:Int=0) {
        addView(view,LinearLayout.LayoutParams(full,wrap).apply{topMargin=dp(top)})
    }
    private fun label(value:CharSequence,size:Int,color:Int=ink,bold:Boolean=false)=TextView(host).apply {
        text=value
        textSize=size.toFloat()
        setTextColor(color)
        uthText(UthFont.label(size,bold))
        isSaveEnabled=false
    }
    private fun wordmark():CharSequence = SpannableString("AntiScam UTH").apply {
        setSpan(ForegroundColorSpan(Color.rgb(94,234,212)),9,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    private fun row()=LinearLayout(host).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL }
    private fun column()=LinearLayout(host).apply { orientation=LinearLayout.VERTICAL }
    private fun margin()=dp(24)

    private fun LinearLayout.formField(title:String,placeholder:String,secret:Boolean,limit:Int):EditText {
        val frame=FrameLayout(host)
        val field=EditText(host).apply {
            id=View.generateViewId()
            inputType=InputType.TYPE_CLASS_TEXT or (if(secret)InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            isSingleLine=true
            if(secret)transformationMethod=PasswordTransformationMethod.getInstance()
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSaveEnabled=false
            filters=arrayOf(InputFilter.LengthFilter(limit))
            minimumHeight=dp(58)
            hint=placeholder
            setTextColor(ink);setHintTextColor(muted)
            textSize=16f
            uthText()
            setPadding(dp(14),dp(10),if(secret)dp(52) else dp(14),dp(10))
            background=box(colors.card,8).apply{setStroke(dp(1),border)}
            setOnFocusChangeListener { _,focus->
                (background as GradientDrawable).setStroke(dp(1),if(focus)teal else border)
            }
        }
        frame.addView(field,FrameLayout.LayoutParams(full,wrap).apply{topMargin=dp(10)})
        frame.addView(label(title,12,muted).apply {
            labelFor=field.id
            setBackgroundColor(colors.card)
            setPadding(dp(4),0,dp(4),0)
        },FrameLayout.LayoutParams(wrap,wrap).apply{leftMargin=dp(11)})
        if(secret){
            val eye=object:View(host){
                private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color=muted;style=Paint.Style.STROKE;strokeWidth=1.7f
                    strokeCap=Paint.Cap.ROUND
                }
                private val shape=Path().apply{
                    moveTo(1f,12f)
                    cubicTo(7f,2f,17f,2f,23f,12f)
                    cubicTo(17f,22f,7f,22f,1f,12f)
                }
                override fun onDraw(canvas:Canvas){
                    super.onDraw(canvas)
                    canvas.save()
                    canvas.translate((width-dp(22))/2f,(height-dp(22))/2f)
                    canvas.scale(dp(22)/24f,dp(22)/24f)
                    canvas.drawPath(shape,pen)
                    canvas.drawCircle(12f,12f,3.1f,pen)
                    if(isSelected)canvas.drawLine(3f,3f,21f,21f,pen)
                    canvas.restore()
                }
            }
            eye.contentDescription="Hiện "+title.lowercase()
            eye.isFocusable=true
            eye.setOnClickListener {
                val cursor=field.selectionEnd
                eye.isSelected=!eye.isSelected
                field.transformationMethod=if(eye.isSelected)null else PasswordTransformationMethod.getInstance()
                field.setSelection(cursor.coerceIn(0,field.length()))
                eye.contentDescription=(if(eye.isSelected)"Ẩn " else "Hiện ")+title.lowercase()
                eye.invalidate()
            }
            frame.addView(eye,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.END or Gravity.CENTER_VERTICAL).apply{topMargin=dp(10)})
        }
        place(frame,7)
        return field
    }

    private fun link(title:CharSequence,alignment:Int=Gravity.CENTER,onTap:()->Unit)=label(title,14,teal,true).apply {
        minimumHeight=dp(48)
        gravity=alignment or Gravity.CENTER_VERTICAL
        isFocusable=true
        setOnClickListener { if(!busy)onTap() }
    }

    private fun notice():LinearLayout = row().apply {
        val icon=object:View(host){
            private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{
                color=Color.WHITE;style=Paint.Style.STROKE;strokeWidth=1.8f
            }
            override fun onDraw(canvas:Canvas){
                super.onDraw(canvas)
                canvas.save()
                canvas.scale(width/36f,height/36f)
                canvas.drawRoundRect(9f,15f,27f,27f,3f,3f,pen)
                canvas.drawArc(13f,7f,23f,17f,180f,180f,false,pen)
                canvas.drawLine(13f,12f,13f,15f,pen)
                canvas.drawLine(23f,12f,23f,15f,pen)
                canvas.restore()
            }
        }.apply {background=box(Color.rgb(13,148,136),10)}
        addView(icon,dp(38),dp(38))
        addView(label("Tài khoản chỉ lưu trên thiết bị. Không dùng mật khẩu Zalo.",14,muted),
            LinearLayout.LayoutParams(0,wrap,1f).apply{leftMargin=dp(12)})
    }

    fun render(body:LinearLayout) {
        body.removeAllViews()
        body.setBackgroundColor(colors.card)
        val login=mode==Mode.LOGIN
        val recovery=mode==Mode.RECOVER
        val title=when(mode){
            Mode.LOGIN->"Đăng nhập"
            Mode.REGISTER->"Đăng ký"
            Mode.RECOVER->"Quên mật khẩu"
        }
        val hero=column().apply{
            setBackgroundColor(dark)
            setPadding(margin(),dp(if(login)40 else 24),margin(),dp(if(login)56 else 24))
            place(row().apply{
                addView(ImageView(host).apply{setImageResource(R.drawable.uth_launcher)},dp(48),dp(48))
                addView(label(wordmark(),18,Color.WHITE,true).apply{uthText(UthFont.BOLD)},LinearLayout.LayoutParams(0,wrap,1f).apply{leftMargin=dp(9)})
                addView(themeButton(host,true),dp(48),dp(48))
            })
            place(label(title,30,Color.WHITE,true),16)
            val intro=when(mode){
                Mode.LOGIN->"Sử dụng tài khoản AntiScam trên thiết bị này."
                Mode.REGISTER->"Tạo tài khoản mới trên máy này."
                Mode.RECOVER->"Dùng mã khôi phục đã lưu khi đăng ký."
            }
            place(label(intro,15,Color.rgb(218,229,245)),12)
        }
        body.place(hero)
        val form=column().apply{setPadding(margin(),dp(12),margin(),dp(32))}
        body.place(form)
        fun change(next:Mode){
            mode=next
            render(body)
            (body.parent as? View)?.scrollTo(0,0)
        }
        val alias=form.formField("Tài khoản",if(mode==Mode.REGISTER)"3–32 chữ không dấu, số, _" else "Nhập tài khoản",false,32)
        val code=if(recovery)form.formField("Mã khôi phục","24 ký tự",true,64) else null
        val password=form.formField(if(recovery)"Mật khẩu mới" else "Mật khẩu",
            if(login)"Nhập mật khẩu" else "8–128 ký tự",true,128)
        val confirm=if(!login)form.formField("Xác nhận mật khẩu","Nhập lại mật khẩu",true,128) else null
        if(login)form.place(link("Quên mật khẩu?",Gravity.END){change(Mode.RECOVER)})
        val message=label("",14,colors.red).apply {
            visibility=View.GONE
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        form.place(message)
        val submit=Button(host).apply {
            val action=if(recovery)"Đặt lại mật khẩu" else title
            text=action
            minimumHeight=dp(52)
            isAllCaps=false
            textSize=16f
            setTextColor(colors.onPrimary)
            uthText(UthFont.SEMIBOLD)
            background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),box(colors.primary,8),null)
            stateListAnimator=null
        }
        form.place(submit,if(login)2 else 18)
        fun status(value:String) {
            message.text=value
            message.visibility=View.VISIBLE
        }
        submit.setOnClickListener {
            if(busy)return@setOnClickListener
            val name=alias.text.toString().trim()
            val pass=password.text.toString()
            val token=code?.text?.toString().orEmpty()
            if(!name.matches(Regex("[A-Za-z0-9_]{3,32}"))){
                status("Dùng 3–32 chữ không dấu, số hoặc dấu _.")
                return@setOnClickListener
            }
            if(pass.isBlank() || pass.length<8){
                status("Mật khẩu cần ít nhất 8 ký tự.")
                return@setOnClickListener
            }
            if(confirm!=null && confirm.text.toString()!=pass){
                status("Hai mật khẩu chưa khớp.")
                return@setOnClickListener
            }
            if(recovery && token.isBlank()){
                status("Vui lòng nhập mã khôi phục.")
                return@setOnClickListener
            }
            val operation=mode
            busy=true
            submit.isEnabled=false
            password.text.clear();confirm?.text?.clear();code?.text?.clear()
            status(host.getString(R.string.checking_account))
            Thread {
                val result=runCatching {
                    when(operation){
                        Mode.LOGIN->if(accounts.submit(name,pass,false))"" else null
                        Mode.REGISTER->accounts.register(name,pass)
                        Mode.RECOVER->accounts.recover(name,token,pass)
                    }
                }
                host.runOnUiThread {
                    busy=false
                    if(host.isDestroyed || host.isFinishing)return@runOnUiThread
                    submit.isEnabled=true
                    val issued=result.getOrNull()
                    when {
                        result.isFailure->status("Không thể lưu. Hãy thử lại.")
                        issued==null->status(when(operation){
                            Mode.LOGIN->"Sai tài khoản hoặc mật khẩu."
                            Mode.REGISTER->"Không thể đăng ký. Thử tên khác hoặc đăng nhập."
                            Mode.RECOVER->"Mã hoặc tài khoản không đúng. Kiểm tra mã gần nhất."
                        })
                        issued.isEmpty()->host.recreate()
                        else->showCode(issued){host.recreate()}
                    }
                }
            }.start()
        }
        val last=confirm ?: password
        last.imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_DONE
        last.setOnEditorActionListener { _,action,_->
            if(action==EditorInfo.IME_ACTION_DONE){submit.performClick();true}else false
        }
        if(login){
            val signUp=SpannableString("Chưa có tài khoản? Đăng ký")
            val split=signUp.toString().indexOf("Đăng ký")
            signUp.setSpan(ForegroundColorSpan(muted),0,split,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            signUp.setSpan(StyleSpan(Typeface.NORMAL),0,split,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            form.place(link(signUp){change(Mode.REGISTER)}.apply{
                uthText()
                typeface=resources.getFont(R.font.be_vietnam_pro)
                signUp.setSpan(StyleSpan(Typeface.BOLD),split,signUp.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                text=signUp
            },8)
        } else {
            form.place(link("Quay lại đăng nhập"){change(Mode.LOGIN)})
            if(recovery){
                form.place(label("Chưa có mã? Nếu còn đăng nhập, tạo mã ở Cài đặt. Hoặc dùng tên khác để giữ nguyên tài khoản cũ.",14,muted))
                form.place(link("Đăng ký lại bằng tên khác"){change(Mode.REGISTER)})
            }
        }
        form.place(View(host).apply{setBackgroundColor(border);minimumHeight=dp(1)},5)
        form.place(notice(),16)
    }

    private fun showCode(code:String,onSaved:()->Unit) {
        val display=label(code.split('-').chunked(3).joinToString("\n"){it.joinToString("-")},20,ink,true)
        display.typeface=Typeface.MONOSPACE
        display.gravity=Gravity.CENTER
        display.setPadding(margin(),dp(14),margin(),dp(14))
        val dialog=AlertDialog.Builder(host)
            .setTitle("Lưu mã khôi phục")
            .setMessage("Ghi lại mã này và cất ở nơi an toàn. Mã chỉ hiện một lần, thay thế mọi mã cũ. Không gửi cho người khác.")
            .setView(display)
            .setCancelable(false)
            .setPositiveButton("Đã lưu"){_,_->onSaved()}
            .create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
    }

    fun setupRecovery(){
        if(busy || !accounts.active())return
        val form=column().apply{setPadding(margin(),dp(8),margin(),0)}
        val password=form.formField("Mật khẩu hiện tại","Nhập mật khẩu",true,128)
        val dialog=AlertDialog.Builder(host)
            .setTitle("Mã khôi phục")
            .setMessage("Mã mới sẽ thay thế mã cũ. Xác nhận mật khẩu để tiếp tục.")
            .setView(form)
            .setNegativeButton("Hủy",null)
            .setPositiveButton("Tạo mã",null)
            .create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { button->
            if(busy)return@setOnClickListener
            val pass=password.text.toString()
            password.text.clear()
            busy=true
            button.isEnabled=false
            dialog.setCancelable(false)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=false
            Thread {
                val code=runCatching{accounts.issueRecovery(pass)}.getOrNull()
                host.runOnUiThread {
                    busy=false
                    if(host.isDestroyed || host.isFinishing)return@runOnUiThread
                    if(code==null){
                        button.isEnabled=true
                        dialog.setCancelable(true)
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=true
                        password.error="Không thể tạo mã. Kiểm tra mật khẩu."
                    }else{
                        dialog.dismiss()
                        showCode(code){}
                    }
                }
            }.start()
        }
    }
}

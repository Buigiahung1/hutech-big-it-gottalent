package com.uth.smsguard

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.util.TypedValue
import android.view.View
import android.widget.ImageButton
import android.widget.TextView

/** The visual preference is per installation, not an account or a granted permission. */
internal class AppColors(val night:Boolean){
    private fun color(day:Int,dark:Int)=if(night)dark else day
    val card=color(0xffffffff.toInt(),0xff1e293b.toInt())
    val ink=color(0xff0f294a.toInt(),0xfff8fafc.toInt())
    val muted=color(0xff475569.toInt(),0xffcbd5e1.toInt())
    val accent=color(0xff0f766e.toInt(),0xff5eead4.toInt())
    val paper=color(0xfff8fafc.toInt(),0xff0f172a.toInt())
    val hero=color(0xff0f294a.toInt(),0xff162f50.toInt())
    val divider=color(0xffe2e8f0.toInt(),0xff384961.toInt())
    val green=color(0xff04756b.toInt(),0xff5eead4.toInt())
    val amber=color(0xff92400e.toInt(),0xfffcd68a.toInt())
    val red=color(0xffdc2626.toInt(),0xfffda4a4.toInt())
    val primary=color(0xff0f294a.toInt(),0xff5eead4.toInt())
    val onPrimary=color(0xffffffff.toInt(),0xff0f294a.toInt())
    fun riskColor(tone:Tone)=when(tone){
        Tone.RED->red
        Tone.YELLOW->amber
        Tone.GREEN->green
        Tone.GRAY->muted
    }
    /** Colour only the verdict. Spans leave the original text and its measurements intact. */
    fun verdict(text:String,tone:Tone)=android.text.SpannableString(text).apply {
        val end=text.indexOf('\n').let { if(it<0)text.length else it }
        if(end>0)setSpan(ForegroundColorSpan(riskColor(tone)),0,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    val tabInk=intArrayOf(0xff8abbff.toInt(),0xff5eead4.toInt(),0xff86c7ff.toInt(),0xff99c6ff.toInt(),0xffafc9d7.toInt())
    @Suppress("DEPRECATION") // Required when using legacy system bars on Android 8–10.
    fun bars(lightHeader:Boolean):Int {
        if(night)return 0
        return View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR or (if(lightHeader)View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0)
    }
    companion object{
        private const val STORE="appearance"
        fun prefs(c:Context)=c.getSharedPreferences(STORE,Context.MODE_PRIVATE)
        fun from(c:Context)=AppColors(prefs(c).getBoolean("night",false))
        fun applyTo(a:Activity){
            UthFont.prepare(a)
            a.setTheme(if(from(a).night)R.style.UthNight else R.style.UthDay)
        }
    }
}

internal fun themeButton(host:Activity,onDarkSurface:Boolean=false):ImageButton {
    val palette=AppColors.from(host)
    val pad=(host.resources.displayMetrics.density*12).toInt()
    return ImageButton(host).apply {
        setImageResource(if(palette.night)R.drawable.v4_sun else R.drawable.v4_moon)
        setColorFilter(if(onDarkSurface || palette.night)0xffe2e8f0.toInt() else palette.accent)
        contentDescription=host.getString(if(palette.night)R.string.switch_light else R.string.switch_dark)
        setPadding(pad,pad,pad,pad)
        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x325eead4),null,null)
        setOnClickListener {
            isEnabled=false
            AppColors.prefs(host).edit().putBoolean("night",!palette.night).apply()
            host.recreate()
        }
    }
}

internal object GuideSteps {
    data class Step(val title:String,val note:String,val icon:Int)
    val items=listOf(
        Step("Bật bảo vệ Zalo","Ở trang Zalo, chọn Bật bảo vệ. Cho phép đọc và phát thông báo.",R.drawable.r4_tab0),
        Step("Nhận biết rủi ro","Đỏ: dừng lại. Vàng: kiểm tra thêm. Xanh không bảo đảm an toàn.",R.drawable.v3_alert),
        Step("Quét ảnh và tệp","Trong Cài đặt, bật Tự quét. Nếu Zalo chỉ gửi tên tệp, app sẽ nhắc chưa quét được.",R.drawable.v3_scan),
        Step("Gặp người lạ","Bật nhắc người lạ trong Cài đặt. Không gửi OTP hay chuyển tiền trước khi xác minh.",R.drawable.v3_lock),
        Step("Kiểm tra SMS","Mở SMS, dán nội dung và chọn Kiểm tra nguy cơ. Không nhập mã thật.",R.drawable.r4_tab2),
        Step("Giữ quyền truy cập","Tạo mã khôi phục trong Cài đặt. Cất mã ở nơi riêng tư, không gửi cho người khác.",R.drawable.v3_key)
    )
    fun auto(active:Boolean,seen:Boolean,openingAlert:Boolean)=active && !seen && !openingAlert
}

/** This row distinguishes automatic routing from a completed text inference. */
internal fun shieldStatus(c:Context,live:Boolean,media:Boolean,scored:Boolean,soft:Int)=TextView(c).apply {
    textSize=13f
    uthText(UthFont.MEDIUM)
    val available=resources.configuration.screenWidthDp / resources.configuration.fontScale
    val compact=available<335
    val row=SpannableStringBuilder()
    val spoken=mutableListOf<String>()
    fun mark(name:String,description:String,on:Boolean,waiting:Boolean=false) {
        if(row.isNotEmpty()) row.append(if(compact)"  " else "   ")
        val tint=when {
            !on -> soft
            waiting -> 0xffffd693.toInt()
            else -> 0xff5eead4.toInt()
        }
        val start=row.length
        val glyph=c.getDrawable(if(on && !waiting)R.drawable.shield_on else R.drawable.shield_idle)!!.mutate()
        val side=(14*resources.displayMetrics.density).toInt()
        glyph.setBounds(0,0,side,side)
        glyph.setTint(tint)
        row.append("\uFFFC ").append(name)
        row.setSpan(ImageSpan(glyph),start,start+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        row.setSpan(ForegroundColorSpan(tint),start+1,row.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        spoken.add(description+when {
            !on -> " · không tự động"
            waiting -> " · chưa có kết quả"
            else -> " · tự động"
        })
    }
    mark(if(compact)"QR" else "YOLO QR","Định vị QR bằng YOLO",live && media)
    mark(if(available>=415)"Transformer NLP" else "NLP","Transformer NLP",live,live && !scored)
    mark(if(compact)"APK" else "APK Guard","Kiểm tra tệp cài đặt",live && media)
    text=row
    contentDescription=spoken.joinToString(". ")
}

/** A dated national figure, never mixed with on-device counts. Paint only in unused title space. */
internal fun TextView.nationalFigure(colors:AppColors) {
    val number="≈17.200 vụ lừa đảo mạng"
    val source="VN · 2022–10/2025 · Bộ Công an"
    val style=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=UthFont.REGULAR.face(context)
        textAlign=Paint.Align.RIGHT
        textSize=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,11f,resources.displayMetrics)
    }
    val bold=Paint(style).apply { typeface=UthFont.MEDIUM.face(context); textSize*=1.12f }
    val needed=maxOf(style.measureText(source),bold.measureText(number))
    val gap=12f*resources.displayMetrics.density
    contentDescription="$text. Bộ Công an: khoảng 17.200 vụ lừa đảo trên mạng tại Việt Nam từ 2022 đến tháng 10 năm 2025."
    foreground=object:Drawable() {
        override fun draw(canvas:Canvas) {
            if(layoutDirection!=View.LAYOUT_DIRECTION_LTR || lineCount!=1 ||
                layout.getLineWidth(0)+gap+needed>bounds.width()) return
            val edge=bounds.right.toFloat()
            val mid=bounds.exactCenterY()
            bold.color=colors.ink
            style.color=colors.muted
            canvas.drawText(number,edge,mid-bold.descent()/2,bold)
            canvas.drawText(source,edge,mid-style.ascent()+style.descent()/2,style)
        }
        override fun setAlpha(alpha:Int) { style.alpha=alpha;bold.alpha=alpha }
        override fun setColorFilter(filter:ColorFilter?) { style.colorFilter=filter;bold.colorFilter=filter }
        @Deprecated("Android drawable opacity is deprecated")
        override fun getOpacity()=PixelFormat.TRANSLUCENT
    }
}

internal fun View.revealResult(){
    if(!android.animation.ValueAnimator.areAnimatorsEnabled())return
    animate().cancel()
    alpha=.72f
    animate().alpha(1f).setDuration(145).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
}

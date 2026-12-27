package com.uth.smsguard

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Bundled Google Fonts are immediately available, including on Android 8 without Play Services. */
internal enum class UthFont(val weight:Int, private val local:Int, private val provider:Int) {
    REGULAR(400, R.font.be_vietnam_pro_regular, R.font.google_be_vietnam_pro_regular),
    MEDIUM(500, R.font.be_vietnam_pro_medium, R.font.google_be_vietnam_pro_medium),
    SEMIBOLD(600, R.font.be_vietnam_pro_semibold, R.font.google_be_vietnam_pro_semibold),
    BOLD(700, R.font.be_vietnam_pro_bold, R.font.google_be_vietnam_pro_bold);

    fun face(context:Context):Typeface = ready[this] ?: context.resources.getFont(local)

    companion object {
        private val started=AtomicBoolean()
        @Volatile private var ready:Map<UthFont,Typeface> = emptyMap()

        // Provider requests use the async callback overload. Publish a complete family
        // only; existing views keep their original metrics even if Play Services is slow.
        fun prepare(context:Context) {
            if(!started.compareAndSet(false,true))return
            val app=context.applicationContext
            val faces=mutableMapOf<UthFont,Typeface>()
            for(font in entries) {
                ResourcesCompat.getFont(app,font.provider,object:ResourcesCompat.FontCallback(){
                    override fun onFontRetrieved(typeface:Typeface) {
                        if(Build.VERSION.SDK_INT>=28 && typeface.weight!=font.weight)return
                        faces[font]=typeface
                        if(faces.size==UthFont.entries.size)ready=faces.toMap()
                    }
                    // No GMS, missing font, or rejected certificate: use the bundled family.
                    override fun onFontRetrievalFailed(reason:Int)=Unit
                },null)
            }
        }

        fun label(size:Int,emphasized:Boolean)=when {
            !emphasized -> REGULAR
            size>=15 -> SEMIBOLD
            else -> MEDIUM
        }
    }
}

internal fun TextView.uthText(font:UthFont=UthFont.REGULAR) {
    typeface=font.face(context)
    includeFontPadding=true
    letterSpacing=when(font) {
        UthFont.SEMIBOLD,UthFont.BOLD -> -0.01f
        UthFont.MEDIUM -> 0.005f
        UthFont.REGULAR -> 0f
    }
    // Target the baseline distance, not 1.4 times a line that already includes font leading.
    // Never trim the font's native space for stacked Vietnamese marks and descenders.
    val metrics=paint.fontMetricsInt
    val ratio=if(font==UthFont.REGULAR)1.4f else 1.3f
    val target=(textSize*ratio).roundToInt()
    setLineSpacing((target-(metrics.descent-metrics.ascent)).coerceAtLeast(0).toFloat(),1f)
}

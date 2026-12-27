@file:Suppress("DEPRECATION")
package com.uth.smsguard

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Shared visual shell for local checks, including Android share-sheet entry points. */
internal class ScanPage(private val host:Activity, title:String) {
    private val colors=AppColors.from(host)
    val ink=colors.ink
    val muted=colors.muted
    val teal=colors.accent
    private val paper=colors.paper
    private val edge=colors.divider
    private val body=LinearLayout(host).apply {
        orientation=LinearLayout.VERTICAL
        setPadding(dp(20),dp(18),dp(20),dp(24))
    }
    fun dp(value:Int)=(host.resources.displayMetrics.density*value+.5f).toInt()
    fun surface(fill:Int=colors.card,border:Int=edge,radius:Int=10)=GradientDrawable().apply {
        setColor(fill)
        cornerRadius=dp(radius).toFloat()
        setStroke(dp(1),border)
    }
    fun <T:View> add(view:T,top:Int=0):T {
        body.addView(view,LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply{topMargin=dp(top)})
        return view
    }
    fun label(value:CharSequence,size:Int=15,color:Int=muted,top:Int=0)=add(TextView(host).apply {
        text=value
        textSize=size.toFloat()
        setTextColor(color)
        uthText()
        isSaveEnabled=false
    },top)
    fun result(initial:String="")=label(initial,17,ink,16).apply {
        setPadding(dp(16),dp(14),dp(16),dp(14))
        background=surface()
        accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    fun action(label:Int,primary:Boolean=false,onClick:()->Unit):Button {
        val fill=if(primary)colors.primary else colors.card
        return add(Button(host).apply {
            setText(label)
            textSize=16f
            isAllCaps=false
            uthText(UthFont.SEMIBOLD)
            stateListAnimator=null
            setTextColor(if(primary)colors.onPrimary else teal)
            minimumHeight=dp(50)
            background=RippleDrawable(ColorStateList.valueOf(if(primary)0x30ffffff else 0x18087970),
                surface(fill,if(primary)fill else edge,8),null)
            setPadding(dp(12),dp(10),dp(12),dp(10))
            setOnClickListener { onClick() }
        },12)
    }
    init {
        host.window.apply {
            decorView.systemUiVisibility=colors.bars(true)
            statusBarColor=colors.card
            navigationBarColor=paper
        }
        val root=LinearLayout(host).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(colors.card)
        }
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener { v,i ->
            val insets=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(insets.left,insets.top,insets.right,insets.bottom)
            i
        }
        val header=LinearLayout(host).apply {
            gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(20),dp(13),dp(20),dp(13))
            addView(ImageView(host).apply {
                setImageResource(R.drawable.uth_launcher)
                background=surface()
                clipToOutline=true
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },dp(32),dp(32))
            val brand=SpannableString("AntiScam UTH   /   Trên thiết bị").apply {
                setSpan(ForegroundColorSpan(teal),9,12,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(muted),12,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(RelativeSizeSpan(.78f),12,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            addView(TextView(host).apply {
                text=brand
                textSize=18f
                uthText(UthFont.BOLD)
                setTextColor(ink)
                setPadding(dp(10),0,0,0)
            },LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        }
        root.addView(header,MATCH_PARENT,WRAP_CONTENT)
        root.addView(View(host).apply{setBackgroundColor(edge)},MATCH_PARENT,dp(1))
        root.addView(ScrollView(host).apply {
            setBackgroundColor(paper)
            addView(body,MATCH_PARENT,WRAP_CONTENT)
        },LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
        host.setContentView(root)
        label(title,25,ink).apply {
            uthText(UthFont.SEMIBOLD)
            if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        }
    }
}

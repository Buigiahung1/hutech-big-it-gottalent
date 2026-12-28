@file:Suppress("DEPRECATION")
package com.uth.smsguard

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.core.view.OneShotPreDrawListener
import com.uth.smsguard.platform.inbox.*
import com.uth.smsguard.platform.inbox.ZaloMonitor as monitor
import org.json.JSONObject

class MainActivity: Activity() {
    private val colors by lazy { AppColors.from(this) }
    private val ink get()=colors.ink
    private val muted get()=colors.muted
    private val blue get()=colors.accent
    private val paper get()=colors.paper
    private val hero get()=colors.hero
    private val divider get()=colors.divider
    private val green get()=colors.green
    private val amber get()=colors.amber
    private val red get()=colors.red
    private val iconBlue=Color.rgb(30,58,138)
    private val slate=Color.rgb(71,85,105)
    private val danger=Color.rgb(220,38,38)
    private val gold=Color.rgb(161,87,12)
    private val teal=Color.rgb(13,148,136)
    private val full=ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap=ViewGroup.LayoutParams.WRAP_CONTENT
    private var page=0
    private var info=false
    private lateinit var scroll:ScrollView
    private lateinit var body:LinearLayout
    private lateinit var tabs:LinearLayout
    private lateinit var header:LinearLayout
    private val handler=Handler(Looper.getMainLooper())
    private var redrawPending=false
    private val repaint=Runnable{ redrawPending=false;draw() }
    private var pendingExport:String?=null
    private fun dp(value:Int)=(value*resources.displayMetrics.density+.5f).toInt()
    private fun stack(row:Boolean=false)=LinearLayout(this).apply {
        orientation=if(row)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if(row)gravity=Gravity.CENTER_VERTICAL
    }
    private fun round(bg:Int,border:Int=bg,radius:Int=12)=GradientDrawable().apply{
        cornerRadius=dp(radius).toFloat();setColor(bg);setStroke(dp(1),border)
    }
    private fun LinearLayout.attach(v:View,top:Int=0,pad:Int=0):View {
        addView(v,LinearLayout.LayoutParams(full,wrap).apply{topMargin=dp(top);leftMargin=dp(pad);rightMargin=dp(pad)})
        return v
    }
    private fun label(value:String,size:Int=15,col:Int=ink,bold:Boolean=false)=TextView(this).apply{
        text=value;textSize=size.toFloat();setTextColor(col)
        uthText(UthFont.label(size,bold))
    }
    private fun LinearLayout.line(value:String,size:Int=15,col:Int=muted,bold:Boolean=false,top:Int=6) {
        attach(label(value,size,col,bold),top)
    }
    private fun LinearLayout.section(title:String)=line(title,14,muted,true,16)
    private fun LinearLayout.rule(top:Int=0){
        addView(View(this@MainActivity).apply{setBackgroundColor(divider)},LinearLayout.LayoutParams(full,dp(1)).apply{topMargin=dp(top)})
    }
    private fun LinearLayout.card(color:Int=colors.card,block:LinearLayout.()->Unit) {
        val c=stack().apply{
            setPadding(dp(16),dp(14),dp(16),dp(16))
            background=round(color,if(color==colors.card)divider else color,if(color==hero)12 else 10)
        }
        c.block()
        attach(c,10)
    }
    private fun View.tap(act:()->Unit){
        isFocusable=true
        foreground=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x21187874),null,round(Color.WHITE))
        setOnClickListener{act()}
    }
    private fun LinearLayout.action(label:String,primary:Boolean=false,act:()->Unit) {
        attach(Button(this@MainActivity).apply {
            stateListAnimator=null;isAllCaps=false;text=label;textSize=15f;uthText(UthFont.SEMIBOLD)
            setTextColor(if(primary)colors.onPrimary else blue)
            background=round(if(primary)colors.primary else colors.card,if(primary)colors.primary else divider,8)
            minimumHeight=dp(50);setPadding(dp(10),dp(11),dp(10),dp(11))
            tap(act)
        },10)
    }
    private fun icon(res:Int,tint:Int=Color.WHITE)=ImageView(this).apply{
        setImageResource(res);setColorFilter(tint);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun badge(res:Int,color:Int,size:Int=32)=icon(res).apply{
        background=round(color,color,9)
        val inset=dp((size-20)/2)
        setPadding(inset,inset,inset,inset)
    }
    private fun LinearLayout.group(block:LinearLayout.()->Unit){
        val box=stack().apply {background=round(colors.card,divider);setPadding(dp(10),0,dp(10),0)}
        box.block()
        attach(box,8)
    }
    private fun LinearLayout.row(title:String,res:Int,color:Int,destructive:Boolean=false,act:()->Unit){
        if(childCount>0)rule()
        val item=stack(true).apply{
            minimumHeight=dp(58)
            setPadding(dp(2),dp(9),dp(2),dp(9))
            addView(badge(res,color),dp(32),dp(32))
            addView(label(title,15,if(destructive)red else ink),LinearLayout.LayoutParams(0,wrap,1f).apply{
                marginStart=dp(11);marginEnd=dp(6)
            })
            addView(icon(R.drawable.v3_arrow,if(destructive)red else muted),dp(15),dp(15))
            tap(act)
        }
        attach(item)
    }
    private fun smallAction(title:String,res:Int,color:Int=blue,act:()->Unit)=label(title,14,color,true).apply{
        uthText(UthFont.SEMIBOLD)
        val image=getDrawable(res)!!.mutate()
        image.setTint(color);image.setBounds(0,0,dp(17),dp(17))
        setCompoundDrawablesRelative(image,null,null,null)
        compoundDrawablePadding=dp(6)
        gravity=Gravity.CENTER
        minimumHeight=dp(48)
        setPadding(dp(5),0,dp(5),0)
        tap(act)
    }
    private fun wordmark()=android.text.SpannableString(getString(R.string.header_name).trim()).apply{
        setSpan(android.text.style.ForegroundColorSpan(green),9,length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    override fun onCreate(state:Bundle?) {
        AppColors.applyTo(this)
        super.onCreate(state)
        GuardWindows.protect(this)
        window.navigationBarColor=colors.card
        page=(state?.getInt("page") ?: if(intent.getBooleanExtra("history",false))1 else 0).coerceIn(0,4)
        val root=stack().apply{setBackgroundColor(paper)}
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener{v,i->
            val ins=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setBackgroundColor(if(accounts.active())colors.card else hero)
            v.setPadding(ins.left,ins.top,ins.right,ins.bottom);i
        }
        header=stack(true).apply{
            setBackgroundColor(colors.card)
            setPadding(dp(20),dp(6),dp(14),dp(6))
            addView(ImageView(this@MainActivity).apply{
                setImageResource(R.drawable.uth_launcher)
                background=round(hero,hero,8);clipToOutline=true
            },dp(40),dp(40))
            addView(label("",18,ink,true).apply{text=wordmark();uthText(UthFont.BOLD);maxLines=2},LinearLayout.LayoutParams(0,wrap,1f).apply{marginStart=dp(9)})
            addView(themeButton(this@MainActivity),dp(48),dp(48))
            addView(icon(R.drawable.v3_help,blue).apply{
                setPadding(dp(12),dp(12),dp(12),dp(12))
                contentDescription=getString(R.string.v3_help)
                tap{guide()}
            },dp(48),dp(48))
        }
        root.attach(header)
        body=stack()
        scroll=ScrollView(this).apply{isFillViewport=true;addView(body,full,wrap)}
        root.addView(scroll,LinearLayout.LayoutParams(full,0,1f))
        tabs=stack(true).apply{setBackgroundColor(colors.card);setPadding(dp(4),dp(5),dp(4),dp(5))}
        root.attach(tabs)
        setContentView(root)
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        setIntent(intent)
        if(intent.getBooleanExtra("history",false))guideWindow?.dismiss()
        page=if(intent.getBooleanExtra("history",false))1 else 0
        scroll.scrollTo(0,0)
        // onResume renders the requested page; avoid building the same tree twice.
    }
    override fun onSaveInstanceState(b:Bundle){b.putInt("page",page);super.onSaveInstanceState(b)}
    override fun onResume(){
        super.onResume()
        AntiTamperingWatchdog.refresh(this)
        if(!accounts.active()){draw();return}
        monitor.reconnect(this)
        monitor.sync(this)
        monitor.onChange={
            val changed=when(page){
                0->true
                1->renderedHistory!==monitor.history
                4->info
                else->false
            }
            if(changed && !redrawPending){redrawPending=true;handler.postDelayed(repaint,100)}
        }
        draw()
        if(GuideSteps.auto(accounts.active(),AppColors.prefs(this).getBoolean("guide_v4_seen",false),
                intent.getBooleanExtra("history",false)))guide()
    }
    private val inboxSync by lazy { InboxSync(this) }
    private val smsWorker=java.util.concurrent.Executors.newSingleThreadExecutor()
    // Only accessed from smsWorker. Keep weights, never retain messages.
    private val smsResearch by lazy(LazyThreadSafetyMode.NONE) {
        SmsResearchModel(applicationContext.assets.open(SmsResearchModel.ASSET_NAME))
    }
    private var smsJob:InferenceJob?=null
    private var smsVersion=0
    private fun cancelSmsCheck(){
        smsVersion++
        smsJob?.cancel()
        smsJob=null
    }
    override fun onDestroy(){guideWindow?.dismiss();smsWorker.shutdownNow();super.onDestroy()}
    override fun onPause(){ThreatIntel.onChange=null;cancelSmsCheck();inboxSync.stop();monitor.onChange=null;renderedHistory=null;redrawPending=false;handler.removeCallbacks(repaint);if(page==2 && ::body.isInitialized)body.removeAllViews();super.onPause()}
    private fun go(n:Int){page=n;scroll.scrollTo(0,0);draw()}
    private val accounts by lazy { Accounts.local(this) }
    private val accountScreen by lazy { AccountScreen(this,accounts) }
    private var renderedHistory:List<SessionAlert>?=null
    private var selectedTab=-1
    private val palette=intArrayOf(iconBlue,Color.rgb(15,118,110),iconBlue,Color.rgb(15,41,74),slate)
    private fun updateTabs(){
        if(selectedTab==page && tabs.childCount==5)return
        if(tabs.childCount==0){
            val icons=intArrayOf(R.drawable.r4_tab0,R.drawable.v3_clock,R.drawable.r4_tab2,R.drawable.r4_tab3,R.drawable.v3_gear)
            listOf("Zalo","Lịch sử","SMS","Tin mới","Cài đặt").forEachIndexed{j,s->
                // One native button owns the whole target. The icon is decorative,
                // not a second focusable item or a duplicate TalkBack label.
                val tab=FrameLayout(this@MainActivity).apply{
                    val glyph=if(j==0)zaloBadge() else badge(icons[j],palette[j])
                    addView(glyph,FrameLayout.LayoutParams(dp(32),dp(32),Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply{topMargin=dp(6)})
                    addView(Button(this@MainActivity).apply{
                        isAllCaps=false;text=s;textSize=12f
                        minWidth=0;minimumWidth=0;minHeight=dp(66);minimumHeight=dp(66)
                        gravity=Gravity.CENTER
                        background=null;stateListAnimator=null
                        setPadding(0,dp(41),0,dp(6))
                        tap{go(j)}
                    },FrameLayout.LayoutParams(full,wrap))
                }
                tabs.addView(tab,LinearLayout.LayoutParams(0,wrap,1f))
            }
        }
        for(i in 0..4){
            val active=i==page
            val tab=tabs.getChildAt(i) as FrameLayout
            val title=tab.getChildAt(1) as Button
            title.isSelected=active
            val tint=if(colors.night)colors.tabInk[i] else palette[i]
            title.setTextColor(if(active)tint else muted)
            title.uthText(if(active)UthFont.SEMIBOLD else UthFont.REGULAR)
            // Tabs already reserve space above and below their captions. Extra font
            // padding would make the bottom bar jump when the selected weight changes.
            title.includeFontPadding=false
            if(i!=0){
                val img=tab.getChildAt(0) as ImageView
                img.background=round(if(active)palette[i] else (palette[i] and 0xffffff) or 0x18000000,radius=9)
                img.setColorFilter(if(active)Color.WHITE else tint)
            }
        }
        selectedTab=page
    }
    private fun zaloBadge()=label("Zalo",11,palette[0],true).apply{
        gravity=Gravity.CENTER
        background=round(Color.WHITE,palette[0],10)
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun draw(){
        ThreatIntel.onChange=null
        cancelSmsCheck()
        handler.removeCallbacks(repaint);redrawPending=false
        renderedHistory=null
        val active=accounts.active()
        window.statusBarColor=if(active)colors.card else hero
        window.decorView.systemUiVisibility=colors.bars(active)
        header.visibility=if(active)View.VISIBLE else View.GONE
        tabs.visibility=header.visibility
        scroll.setBackgroundColor(if(active)paper else colors.card)
        body.removeAllViews()
        if(!active){
            tabs.removeAllViews();selectedTab=-1
            body.setPadding(0,0,0,0)
            accountScreen.render(body)
            return
        }
        body.setBackgroundColor(paper)
        // Tabs are a sibling below the scroll viewport. Add breathing room only on Zalo;
        // applying system bar or tab heights here again would double-count the insets.
        body.setPadding(dp(20),dp(12),dp(20),dp(if(page==0) 24+32 else 24))
        updateTabs()
        when(page){0->home();1->historyPage();2->smsPage();3->newsPage();else->settingsPage()}
    }
    private var guideWindow:AlertDialog?=null
    private fun guide(){
        if(guideWindow?.isShowing==true || isFinishing || isDestroyed)return
        val steps=GuideSteps.items
        var step=0
        val panel=stack().apply{
            setPadding(dp(20),dp(18),dp(20),dp(14))
            background=round(colors.card,divider,12)
        }
        val glyph=badge(steps.first().icon,teal,42)
        val count=label("",14,blue,true)
        val top=stack(true).apply{
            addView(glyph,dp(42),dp(42))
            addView(count,LinearLayout.LayoutParams(0,wrap,1f).apply{marginStart=dp(10)})
        }
        val title=label("",22,ink,true).apply{accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
        val note=label("",16,muted)
        val progress=stack(true).apply{
            repeat(steps.size){
                addView(View(this@MainActivity),LinearLayout.LayoutParams(0,dp(5),1f).apply{marginEnd=dp(4)})
            }
        }
        panel.attach(top);panel.attach(progress,16);panel.attach(title,20);panel.attach(note,8)
        val buttons=stack(true)
        fun button(res:Int)=label(getString(res),15,blue,true).apply{
            minimumHeight=dp(48);gravity=Gravity.CENTER
            setPadding(dp(6),dp(6),dp(6),dp(6))
        }
        val skip=button(R.string.skip_guide)
        val back=button(R.string.guide_back)
        val next=button(R.string.v3_next).apply{
            background=round(colors.primary,radius=8)
            setTextColor(colors.onPrimary)
        }
        listOf(skip,back,next).forEach { buttons.addView(it,LinearLayout.LayoutParams(0,wrap,1f)) }
        panel.attach(buttons,20)
        val dialog=AlertDialog.Builder(this).setView(ScrollView(this).apply{addView(panel,full,wrap)}).create()
        guideWindow=dialog
        dialog.window?.apply {
            GuardWindows.protect(this)
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        fun dismissGuide(){
            AppColors.prefs(this).edit().putBoolean("guide_v4_seen",true).apply()
            dialog.dismiss()
        }
        fun refresh(){
            val current=steps[step]
            count.text=getString(R.string.guide_count,step+1,steps.size)
            glyph.setImageResource(current.icon)
            for(i in steps.indices)progress.getChildAt(i).background=round(if(i<=step)blue else divider,radius=3)
            title.text=current.title;note.text=current.note
            back.visibility=if(step==0)View.INVISIBLE else View.VISIBLE
            next.setText(if(step==steps.lastIndex)R.string.v3_done else R.string.v3_next)
        }
        dialog.setOnCancelListener {dismissGuide()}
        dialog.setOnDismissListener {if(guideWindow===dialog)guideWindow=null}
        skip.tap{dismissGuide()}
        back.tap{if(step>0){step--;refresh()}}
        next.tap{if(step==steps.lastIndex)dismissGuide() else {step++;refresh()}}
        refresh()
        dialog.show()
    }
    private fun openStory(story:Article){
        if(articlePath.matches(story.path))open(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(ORIGIN+story.path)))
    }
    private fun LinearLayout.headline(){
        val first=Bulletins.items(this@MainActivity).firstOrNull() ?: return
        val news=stack(true).apply{
            background=round(colors.card,divider)
            setPadding(dp(12),dp(11),dp(10),dp(11))
            addView(storyArt(this@MainActivity,first),dp(76),dp(76))
            val text=stack().apply{
                line("Bộ Công an  ·  "+first.date,12,blue,true,0)
                attach(label(first.title,15,ink,true).apply{maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END},3)
            }
            addView(text,LinearLayout.LayoutParams(0,wrap,1f).apply{marginStart=dp(11);marginEnd=dp(6)})
            addView(icon(R.drawable.v3_arrow,muted),dp(16),dp(16))
            tap{go(3)}
        }
        attach(news)
    }
    private val zaloPackage="com.zing.zalo"
    private fun installed():Boolean = try {
        packageManager.getApplicationInfo(zaloPackage,0).enabled
    }catch(_:PackageManager.NameNotFoundException){false}
    private var animatedAlert=java.lang.ref.WeakReference<Any>(null)
    private fun home()=with(body){
        val c=this@MainActivity
        val on=monitor.enabled(c)
        val access=monitor.hasAccess(c)
        val can=monitor.canPost(c)
        val connected=monitor.connected
        val hasZalo=installed()
        val ready=on && access && can && connected
        val stats=monitor.stats
        val state=readState(stats)
        headline()
        attach(label("Bảo vệ Zalo",25,ink,true).apply { nationalFigure(colors) },16)
        card(hero){
            val soft=Color.rgb(218,229,245)
            val head=stack(true)
            val live=ready && hasZalo
            head.addView(shieldStatus(c,live,monitor.picturesEnabled(c),monitor.lastSpamSignal!=null,soft),
                LinearLayout.LayoutParams(0,wrap,1f))
            head.addView(zaloBadge(),dp(34),dp(34))
            attach(head)
            val status=if(live)"Đã kết nối" else "Chưa kết nối"
            val sent=stats[Observation.HIGH_SENT]
            val chip=label("●  $status  ·  $sent cảnh báo đỏ",12,
                if(live)Color.rgb(133,246,209) else Color.rgb(255,220,158),true).apply{
                    contentDescription="$status. $sent cảnh báo đỏ cho tin nhắn trong phiên này."
                    setPadding(dp(9),dp(5),dp(9),dp(5))
                    background=round(if(live)Color.rgb(9,77,78) else Color.rgb(83,61,32),radius=6)
                }
            addView(chip,LinearLayout.LayoutParams(wrap,wrap).apply{topMargin=dp(5)})
            line(when{
                !on->"Bảo vệ đang tắt"
                !access->"Cần quyền đọc"
                !can->"Cảnh báo đang bị chặn"
                !connected->"Chờ kết nối"
                !hasZalo->"Chưa thấy ứng dụng Zalo"
                else->state.text
            },22,Color.WHITE,true,12)
            line(when{
                !on->"Kiểm tra thông báo ngay trên máy."
                !access->"Chọn "+getString(R.string.listener_label)+" trong phần quyền đọc thông báo."
                !can->"Cho phép AntiScam phát cảnh báo."
                !connected->"Kiểm tra quyền đọc thông báo."
                !hasZalo->"Kiểm tra Zalo trong cùng hồ sơ Android."
                state==ReadState.WAIT->"Chỉ xét nội dung hiện trong thông báo."
                state==ReadState.GAP->"Thông báo có thể đã ẩn nội dung."
                else->"Xác minh qua số đã lưu."
            },14,soft,false,7)
            if(ready){
                addView(View(c).apply{setBackgroundColor(Color.rgb(55,82,115))},LinearLayout.LayoutParams(full,dp(1)).apply{topMargin=dp(15)})
                val counters=stack(true)
                val counts=listOf(stats[Observation.RECEIVED],stats[Observation.EXTRACTED],stats.classified)
                if(counts.all{it==0})line("Đã nhận 0 · Đọc được 0 · Đã xét 0",14,soft,false,12)
                else{
                    listOf("Đã nhận","Đọc được","Đã xét").forEachIndexed { index,caption->
                        val cell=stack().apply{
                            line(counts[index].toString(),26,Color.WHITE,true,0)
                            line(caption,13,soft,false,2)
                        }
                        counters.addView(cell,LinearLayout.LayoutParams(0,wrap,1f))
                    }
                    attach(counters,10)
                }
            }
        }
        if(!ready)action(when{
            !on->"Bật bảo vệ";!access->"Mở quyền đọc";!can->"Cho phép cảnh báo";else->"Kết nối lại"
        },true){
            when{!on->consent();!access->accessSettings();!can->alerts();else->{monitor.reconnect(c);toast("Đang kết nối lại…")}}
        }
        if(on && access){
            val result=monitor.last
            if(result!=null){
                card {
                    line("Lượt gần nhất",13,muted,true,0)
                    monitor.latestAlert?.let{line(it.senderLabel,15);line(it.timeLabel(),13,muted)}
                    showResult(result)
                    if(result.tone==Tone.RED && monitor.latestAlert !== animatedAlert.get()){
                        animatedAlert=java.lang.ref.WeakReference<Any>(monitor.latestAlert)
                        revealResult()
                    }
                    if(BuildConfig.DEBUG && info)monitor.lastSpamSignal?.let{line(Advisory.label(it),14,muted)}
                    if(monitor.review.rated) line("Đã ghi nhận đánh giá của bạn.",14,green)
                    else action("Đánh giá lượt này"){rate(result)}
                }
            }
            if(stats[Observation.HIDDEN]>0)line("Xám · Có thông báo ẩn nội dung, chưa thể đánh giá.",15,muted)
            if(ready && !monitor.canPost(c,true))line("Kênh gợi ý xác minh đang tắt.",15,amber)
            if(stats[Observation.BLOCKED]+stats[Observation.ERROR]+stats[Observation.CAPPED]+
                stats[Observation.MEDIA_TIMEOUT]+stats[Observation.MEDIA_BLOCKED]>0)
                line("Có tin chưa kiểm tra hết. Xem Cài đặt → Chi tiết.",15,amber,true)
        }
        action(if(ready && stats.classified==0)"Dán hoặc nhập tin để kiểm tra" else "Kiểm tra tin nhắn",ready){
            startActivity(Intent(c,CheckActivity::class.java))
        }
        section("Quản lý kết nối")
        group {
            row("Kiểm tra ảnh, QR hoặc tệp",R.drawable.v3_scan,teal){
                try{
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type="*/*"
                        putExtra(Intent.EXTRA_LOCAL_ONLY,true)
                    },101)
                }catch(_:ActivityNotFoundException){toast("Không tìm thấy bộ chọn tệp trên máy.")}
            }
            if(ready && hasZalo)row("Không nhận được tin?",R.drawable.v3_info,iconBlue){
                AlertDialog.Builder(c).setTitle("Kiểm tra thông báo Zalo")
                    .setMessage("Bật Báo tin nhắn mới, kiểm tra chuông cuộc trò chuyện và để Zalo ở nền. Nếu thông báo không có nội dung, hãy dán hoặc chia sẻ văn bản vào AntiScam.")
                    .setPositiveButton("Mở Zalo"){_,_->zaloPreferences()}
                    .setNeutralButton("Kênh Android"){_,_->notificationSettings(zaloPackage)}
                    .setNegativeButton("Đóng",null).showShielded()
            }
            if(on)row("Tắt bảo vệ",R.drawable.v3_mute,danger,true){StrangerReminderService.setConsent(c,false);monitor.update(c,false);draw()}
        }
        card {
            val status=label(ThreatIntel.status(c),14,muted)
            attach(status)
            ThreatIntel.onChange={
                status.text=ThreatIntel.status(c)
                // Only the public feed label, never message text or account details.
                if(BuildConfig.DEBUG) android.util.Log.i("UthFeed","status=${status.text}")
            }
            addView(smallAction("Kiểm tra cập nhật ngay",R.drawable.v3_refresh){
                if(BuildConfig.DEBUG) android.util.Log.i("UthFeed","manual_check")
                ThreatIntel.sync(c)
            })
        }
    }
    private fun rate(v:Outcome) {
        val target=v
        AlertDialog.Builder(this).setTitle("Lượt này có cần cảnh báo?")
            .setMessage("Chỉ ghi số đếm trong phiên. Nếu bạn chưa xác minh, hãy bỏ qua.")
            .setPositiveButton("Cần"){_,_->if(!monitor.mark(target,true))toast("Lượt đã thay đổi. Vui lòng xem lại.")}
            .setNegativeButton("Không cần"){_,_->if(!monitor.mark(target,false))toast("Lượt đã thay đổi. Vui lòng xem lại.")}
            .setNeutralButton("Bỏ qua",null).showShielded()
    }
    private fun LinearLayout.report(e:Evidence){
        line(e.summary(),14,muted,false,8)
        addView(smallAction(getString(R.string.forensic_report),R.drawable.v3_info){
            SecurityReport.open(this@MainActivity,e)
        })
    }
    private fun LinearLayout.showResult(v:Outcome,source:String="ZALO") {
        val shade=colors.riskColor(v.tone)
        val verdict=label(v.tone.label+" · "+if(v.failed && !v.post)"Chưa đủ dữ liệu" else v.label,19,shade,true)
        attach(verdict,6)
        if(v.tone==Tone.GREEN){
            val advice=label("Không đảm bảo an toàn. Hãy gọi lại số đã lưu để xác minh.",15,muted).apply {
                maxLines=Int.MAX_VALUE
                ellipsize=null
            }
            attach(advice,6)
            if(page==0 && source=="ZALO")keepAdviceVisible(verdict,advice)
        }
        if(v.reason.isNotBlank())line(v.reason,15)
        line(v.detail,16,ink)
        if(v.post || v.tone==Tone.YELLOW)report(Evidence.from(v,source))
    }

    // The last check is midway through the page, not at the end of the scroll range.
    // Reveal a cut pair once before drawing. Never chase a user's scroll, or jump to
    // a verdict entirely below the viewport on a small display.
    private fun keepAdviceVisible(verdict:View,advice:View) {
        OneShotPreDrawListener.add(scroll) {
            if(page!=0 || scroll.scrollY!=0 || !advice.isShown)return@add
            val end=scroll.height-scroll.paddingBottom
            val bounds=Rect()
            verdict.getDrawingRect(bounds)
            scroll.offsetDescendantRectToMyCoords(verdict,bounds)
            val start=bounds.top
            if(start>=end)return@add
            advice.getDrawingRect(bounds)
            scroll.offsetDescendantRectToMyCoords(advice,bounds)
            if(bounds.bottom<=end)return@add
            val shift=bounds.bottom-end+dp(8)
            if(shift<=start-scroll.paddingTop)scroll.scrollTo(0,shift)
        }
    }
    private fun historyPage()=with(body) {
        renderedHistory=monitor.history
        line("Lịch sử cảnh báo",25,ink,true,0)
        line("Chỉ lưu trong phiên này",14,muted)
        if(monitor.history.isEmpty()){
            card {line("Chưa có cảnh báo.",15,ink,false,0)}
            return@with
        }
        val heading=stack(true).apply{
            addView(label("Cảnh báo trong phiên",15,ink,true),LinearLayout.LayoutParams(0,wrap,1f))
            addView(smallAction("Xóa",R.drawable.v3_trash,red){
                AlertDialog.Builder(this@MainActivity).setTitle("Xóa lịch sử phiên?")
                    .setMessage("Chỉ xóa cảnh báo trong AntiScam, không xóa tin Zalo.")
                    .setNegativeButton("Hủy",null).setPositiveButton("Xóa"){_,_->monitor.clearHistory(this@MainActivity)}.showShielded()
            })
        }
        attach(heading,5)
        monitor.history.forEach { v->card {
            val dangerLevel=v.result.tone==Tone.RED
            val head=stack(true).apply{
                addView(badge(R.drawable.v3_alert,if(dangerLevel)danger else gold),dp(32),dp(32))
                val titles=stack().apply{
                    line(if(dangerLevel)"Nguy cơ cao" else "Cần xác minh",12,if(dangerLevel)red else amber,true,0)
                    line(v.result.label,17,ink,true,2)
                }
                addView(titles,LinearLayout.LayoutParams(0,wrap,1f).apply{marginStart=dp(10)})
            }
            attach(head)
            line(v.senderLabel,14,ink,true,10)
            line(v.timeLabel(),13,muted,false,2)
            if(v.result.reason.isNotBlank())line(v.result.reason,14,muted,false,10)
            line(v.result.detail,15,ink,true,8)
            report(Evidence.from(v.result,"ZALO"))
        }}
    }
    private fun LinearLayout.checkOnPhone(){
        val c=this@MainActivity
        val live=monitor.field
        live?.timeout(SystemClock.elapsedRealtime())
        if(live==null){
            action("Kiểm tra Zalo trực tiếp"){
                if(!monitor.enabled(c) || !monitor.hasAccess(c) || !monitor.connected || !monitor.canPost(c) || !installed()){
                    go(0)
                    toast("Cần cài Zalo, bật bảo vệ và cho phép cảnh báo.")
                }else{
                    AlertDialog.Builder(c).setTitle("Thử với một người bạn")
                        .setMessage("Chọn một cuộc chat đã im hơn 2 phút. Sau khi bấm Bắt đầu, nhờ người ấy gửi 3 tin mẫu hiển thị trên máy bạn. Để Zalo ở nền. Không gửi thông tin riêng tư.")
                        .setNegativeButton("Để sau",null)
                        .setPositiveButton("Bắt đầu"){_,_->monitor.startField();draw()}.showShielded()
                }
            }
            return
        }
        card {
            line("Kiểm tra Zalo trực tiếp",19,ink,true)
            if(!live.done){
                line("Gửi từ máy khác, cùng một tài khoản, cách nhau khoảng 5 giây.",15)
                line("1. Mình đổi số rồi\n2. Chuyển khoản giúp mình\n3. Đừng gọi lại",17,ink,true)
            }
            line(live.summary(),16,if(live.seenBanner==true)green else ink,true)
            if(live.outcome=="SUBMITTED" && live.seenBanner==null){
                action("Đã thấy cảnh báo",true){live.confirm(true);draw()}
                action("Chưa thấy"){live.confirm(false);draw()}
            }
            line("Chỉ quan sát số lượt, mã ghép tạm và kết quả. Không đối chiếu câu chữ mẫu.",14)
            action(if(live.done)"Đóng kết quả" else "Dừng kiểm tra"){monitor.clearField()}
        }
    }
    private fun smsPage()=with(body){
        val c=this@MainActivity
        line("Kiểm tra SMS",25,ink,true,0)
        line("Che chữ số và không nhập mã thật.",14)
        section("Nội dung tin nhắn")
        card {
            val output=stack()
            fun tooLong(){
                cancelSmsCheck()
                output.removeAllViews()
                output.line(getString(R.string.paste_too_long),16,amber)
            }
            val linkInput=MaskedLinkInput(::tooLong).apply { useSnapshot() }
            val edit=EditText(c).apply {
                hint="Dán tin nhắn nghi lừa đảo…"
                isSaveEnabled=false
                gravity=Gravity.TOP
                background=round(colors.card)
                setPadding(dp(14),dp(14),dp(14),dp(14))
                setTextColor(ink);setHintTextColor(muted);textSize=16f
                minLines=3
                maxLines=6
                isSaveEnabled=false
                importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
                inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                uthText()
                imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                filters=linkInput.filters
            }
            attach(edit)
            addView(smallAction("Dán nội dung",R.drawable.v3_copy){
                val clip=getSystemService(ClipboardManager::class.java)?.primaryClip
                val value=if(clip!=null && clip.itemCount>0)clip.getItemAt(0).text else null
                if(value==null || (value.length<=LocalCheck.MAX_CHARS && value.isBlank()))toast("Chưa có văn bản để dán.")
                else {
                    edit.text.replace(0,edit.length(),value,0,value.length)
                    edit.setSelection(edit.length())
                }
            })
            edit.addTextChangedListener(object:android.text.TextWatcher{
                override fun afterTextChanged(t:android.text.Editable?){
                    if(!linkInput.rejected){cancelSmsCheck();output.removeAllViews()}
                }
                override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,n:Int){}
                override fun onTextChanged(s:CharSequence?,a:Int,b:Int,n:Int){}
            })
            action("Kiểm tra nguy cơ",true){
                if(linkInput.rejected){tooLong();return@action}
                val message=edit.text.toString()
                val links=linkInput.snapshot(message,false)
                val proofs=linkInput.proofs(message,false)
                if(message.isBlank()){toast("Hãy nhập một tin SMS.");return@action}
                cancelSmsCheck()
                val version=smsVersion
                output.removeAllViews()
                output.line("Đang kiểm tra trên máy…")
                val ctx=c.applicationContext
                smsJob=HybridSecurityEngine.submit(smsWorker) {
                    val model=try{loadH0(ctx)}catch(_:Exception){null}
                    val risk=try{LocalCheck.evaluate(message,false,Decision(model,com.uth.smsguard.HybridSecurityEngine.urlCheck(ctx)),links,proofs).single()}catch(_:Exception){null}
                    val smsScore=try{smsResearch.score(message)}catch(_:Exception){null}
                    val spam=Advisory.spam(ctx,message)
                    handler.post {
                        if(version!=smsVersion || !output.isAttachedToWindow)return@post
                        output.removeAllViews()
                        if(risk==null)output.line("Không kiểm tra được. Hãy xác minh qua kênh chính thức.",16,amber)
                        else {
                            if(model==null || risk.failed)output.line("AI chưa sẵn sàng. Chỉ xét theo quy tắc.",14,amber)
                            output.showResult(risk,"SMS"); output.revealResult()
                            if(BuildConfig.DEBUG)output.line(Advisory.label(spam),14,muted)
                            when {
                                smsScore==null -> output.line("Chưa thể kiểm tra dấu hiệu tin rác.",14,amber)
                                smsScore.isNaN() -> output.line("Mô hình SMS không đủ dữ kiện. Hãy xác minh qua kênh chính thức.",14,amber)
                                smsScore>=SmsResearchModel.REVIEW_THRESHOLD -> {
                                    output.line("Tin này có dấu hiệu tin rác. Hãy xác minh người gửi qua kênh khác.",14,amber)
                                }
                                else -> output.line("Chưa thấy dấu hiệu tin rác rõ ràng. Điều này không bảo đảm an toàn.",14,muted)
                            }
                        }
                    }
                }
            }
            attach(output)
            attach(smallAction("Xóa tin",R.drawable.v3_trash,muted){edit.text.clear()})
        }
        if(inboxSync.available)section("Hộp thư SMS")
        if(inboxSync.available)card {
            val head=stack(true).apply{
                addView(badge(R.drawable.v3_inbox,iconBlue),dp(36),dp(36))
                addView(stack().apply {
                    line("Đồng bộ hộp thư đến",16,ink,true,0)
                    line("Trên máy · Cần quyền SMS",13,muted,false,2)
                },LinearLayout.LayoutParams(0,wrap,1f).apply{marginStart=dp(10)})
            }
            attach(head)
            action("Đồng bộ SMS đến"){
                AlertDialog.Builder(c).setTitle("Đồng bộ SMS đến?")
                    .setMessage("Đọc tin đến để phân nhóm trên máy. Chỉ hiện giờ và nhãn. Không lưu nội dung. Nhãn sửa mất khi đóng. Spam không đồng nghĩa với lừa đảo. Nếu vừa cấp quyền, bấm đồng bộ lại.")
                    .setPositiveButton("Đồng bộ"){_,_->inboxSync.start()}
                    .setNegativeButton("Hủy",null).showShielded()
            }
        }
    }
    private fun newsPage()=with(body){
        val c=this@MainActivity
        val prefs=Bulletins.prefs(c)
        val on=Bulletins.enabled(c)
        val stamp=prefs.getLong("updated",0)
        fun refresh(){
            toast("Đang cập nhật…")
            Bulletins.refresh(applicationContext){
                runOnUiThread{if(!isDestroyed && !isFinishing && (page==3 || page==0))draw()}
            }
        }
        attach(label("Thủ đoạn mới",25,ink,true).apply { nationalFigure(colors) })
        line("Cảnh báo từ Bộ Công an",14,muted)
        Bulletins.items(c).forEach { article ->
            card {
                addView(storyArt(c,article),LinearLayout.LayoutParams(full,dp(150)))
                line(article.date,13,muted,false,12)
                line(article.title,17,ink,true,7)
                val read=smallAction("Mở bài gốc",R.drawable.v3_link){openStory(article)}
                addView(read,LinearLayout.LayoutParams(wrap,wrap))
                tap{openStory(article)}
            }
        }
        section("Nguồn tin")
        card {
            val source=stack(true).apply{
                addView(badge(R.drawable.r4_tab3,danger),dp(36),dp(36))
                val identity=stack().apply{
                    line("Bộ Công an",16,ink,true,0)
                    line("bocongan.gov.vn",13,muted,false,1)
                }
                addView(identity,LinearLayout.LayoutParams(0,wrap,1f).apply{marginStart=dp(10)})
            }
            attach(source)
            line(if(stamp==0L)"Bản lưu trên máy" else "Cập nhật: "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(stamp)),13)
            if(!Bulletins.network(c))line("Ngoại tuyến",14,amber)
            prefs.getString("status","")?.takeIf{it.isNotBlank()}?.let{line(it,14,red)}
            rule(12)
            val toggle=stack(true).apply{
                val lines=stack().apply{
                    line("Cập nhật định kỳ",15,ink,true,0)
                    line("Khoảng 12 giờ/lần · Cần mạng",13,muted,false,2)
                }
                addView(lines,LinearLayout.LayoutParams(0,wrap,1f))
                addView(Switch(c).apply{
                    contentDescription=getString(R.string.v3_periodic)
                    minimumHeight=dp(48);isChecked=on
                    setOnClickListener{
                        isChecked=on
                        if(on){Bulletins.consent(c,false);draw()}
                        else AlertDialog.Builder(c).setTitle("Cập nhật tin Bộ Công an?")
                            .setMessage("Tải bài và ảnh từ bocongan.gov.vn khi có mạng. Không gửi tin nhắn của bạn.")
                            .setNegativeButton("Để sau",null)
                            .setPositiveButton("Đồng ý"){_,_->
                                Bulletins.consent(c,true);draw()
                                if(Bulletins.enabled(c))refresh()
                            }.showShielded()
                    }
                })
            }
            attach(toggle,10)
            if(on)addView(smallAction("Cập nhật ngay",R.drawable.v3_refresh){refresh()})
        }
    }
    private fun endSession(remove:Boolean) {
        OverlayGuardService.off(this)
        StrangerReminderService.setConsent(this,false)
        val ok=if(remove)accounts.deleteCurrent() else accounts.logout()
        Bulletins.consent(this,false)
        ThreatIntel.periodic(this,false)
        monitor.update(this,false)
        getSharedPreferences("zalo",MODE_PRIVATE).edit().clear().apply()
        getSystemService(NotificationManager::class.java).cancelAll()
        pendingExport=null
        page=0
        if(!ok)toast("Không lưu được thay đổi. Kiểm tra bộ nhớ và thử lại.")
        recreate()
    }

    private fun strangerConsent(){
        if(!monitor.enabled(this)){toast("Hãy bật bảo vệ Zalo trước.");return}
        AlertDialog.Builder(this).setTitle("Nhắc khi mở chat người lạ")
            .setMessage("Quyền Trợ năng có thể xem giao diện. AntiScam chỉ dùng mã thành phần đang hiện trong Zalo để nhận biết thanh kết bạn, rồi hiện lời nhắc ngay trên màn hình.\n\nKhông đọc nội dung tin, tên hay bàn phím; không chụp, lưu, gửi dữ liệu màn hình hoặc tự bấm. Không cần nhập tin.\n\nĐây không phải kết luận lừa đảo. Nếu Zalo ẩn hoặc thay đổi thanh này, lời nhắc có thể không xuất hiện. Bạn có thể tắt bất kỳ lúc nào.")
            .setNegativeButton("Để sau",null)
            .setPositiveButton("Đồng ý"){_,_->
                StrangerReminderService.setConsent(this,true)
                if(!StrangerReminderService.connected())open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                draw()
            }.showShielded()
    }
    private fun settingsPage()=with(body){
        val c=this@MainActivity
        line("Cài đặt",25,ink,true,0)
        section("Bảo vệ")
        group {
            val description = label("",14,muted)
            fun describe(on:Boolean) {
                description.text = if(on) getString(R.string.screen_guard_on)
                    else getString(R.string.screen_guard_off)
            }
            val guard = android.widget.Switch(c).apply {
                text = getString(R.string.screen_guard_title)
                isSingleLine = false
                setTextColor(ink)
                uthText(UthFont.MEDIUM)
                minimumHeight = dp(48)
                isChecked = GuardWindows.enabled(c)
                describe(isChecked)
                setOnCheckedChangeListener { _, on ->
                    GuardWindows.setEnabled(c,on)
                    describe(on)
                }
            }
            attach(guard)
            attach(description)
            row("Hướng dẫn sử dụng",R.drawable.v3_book,teal){guide()}
            if(monitor.picturesEnabled(c)){
                row("Tắt quét ảnh, QR và tệp",R.drawable.v3_scan,teal){monitor.allowPictures(c,false);draw()}
            }else row("Tự quét ảnh, QR và tệp Zalo",R.drawable.v3_scan,teal){
                if(!monitor.enabled(c)){toast("Hãy bật bảo vệ Zalo trước.");return@row}
                AlertDialog.Builder(c).setTitle("Tự kiểm tra khi có thông báo?")
                    .setMessage("Khi Zalo phát thông báo, AntiScam sẽ tự kiểm tra ảnh, mã QR và tệp mà Android cho phép đọc từ thông báo đó. Dữ liệu có thể riêng tư. Chỉ xử lý trên máy, không ghi lại tệp, ảnh hay nội dung. Không đọc thư viện ảnh hoặc cuộc trò chuyện.\n\nNếu chỉ có nhãn ảnh hoặc tệp, ứng dụng sẽ nhắc chưa quét được, không kết luận lừa đảo. Bạn có thể tắt bất kỳ lúc nào.")
                    .setNegativeButton("Để sau",null)
                    .setPositiveButton("Đồng ý"){_,_->monitor.allowPictures(c,true);draw()}.showShielded()
            }
            val opted=StrangerReminderService.consent(c)
            val bound=StrangerReminderService.connected()
            if(opted && bound)row("Tắt nhắc người lạ",R.drawable.r4_tab0,teal){StrangerReminderService.setConsent(c,false);draw()}
            else {
                row(if(opted)"Nhắc người lạ: Mở Trợ năng" else "Bật nhắc người lạ tự động",R.drawable.r4_tab0,slate){
                    if(opted)open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) else strangerConsent()
                }
                if(opted)row("Hủy yêu cầu nhắc người lạ",R.drawable.v3_mute,danger,true){StrangerReminderService.setConsent(c,false);draw()}
            }
        }
        section("Thiết bị và quyền riêng tư")
        group {
            row("Android & chạy nền",R.drawable.v3_device,iconBlue){
                AlertDialog.Builder(c).setTitle("Android 8.0 trở lên").setMessage(
                    "Không giới hạn hãng máy. Chưa kiểm chứng mọi điện thoại, máy tính bảng hoặc kích thước màn hình.\n\n"+
                    "Cấp quyền đọc thông báo để kiểm tra Zalo. Android 13 trở lên cần thêm quyền phát thông báo; kiểm tra từng kênh cảnh báo và chế độ Không làm phiền.\n\n"+
                    "Tin bị ẩn hoặc Zalo không phát thông báo có thể không được kiểm tra. Màn hình khóa có thể ẩn cảnh báo.\n\n"+
                    "Sau khởi động lại, hãy mở khóa máy, mở app và kiểm tra trạng thái bảo vệ. Giới hạn pin của Android hoặc hãng máy có thể trì hoãn hoạt động nền và tải tin. Nếu gặp lỗi, xem mục Pin trong thông tin ứng dụng; chỉ điều chỉnh cho app khi cần, không tắt toàn bộ bảo vệ pin."
                ).setPositiveButton("Đóng",null).setNeutralButton("Thông tin ứng dụng"){_,_->
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:$packageName")))
                }.showShielded()
            }

            row("Quyền riêng tư",R.drawable.v3_lock,teal){
                AlertDialog.Builder(c).setTitle("Dữ liệu trên thiết bị").setMessage(
                    "Bí danh và mật khẩu lưu dạng băm. Phiên duy trì đến khi đăng xuất. Không đồng bộ tài khoản.\n\n"+
                    "Khi bật bảo vệ, Android cho phép đọc thông báo kể cả ở nền. Chỉ xử lý bản xem trước Zalo cùng hồ sơ. Tên hiển thị chỉ dùng tạm, không xác minh danh tính. Tắt bảo vệ để dừng, thu hồi quyền trong Android.\n\n"+
                    "Không gửi tin hoặc mật khẩu ra ngoài. Trang Bộ Công an có thể nhận địa chỉ IP khi tải tin. Đăng xuất tắt lịch và bảo vệ. Bài công khai lưu chung trên máy. Tệp số đếm bạn xuất do bạn quản lý."
                ).setPositiveButton("Đóng",null).showShielded()
            }
        }
        section("Kiểm tra hoạt động")
        group {
            val hidden=monitor.hideName(c)
            row(if(hidden)"Tên trên màn hình khóa · Ẩn" else "Tên trên màn hình khóa · Hiện",R.drawable.v3_eye,slate){
                monitor.setHidden(c,!hidden);draw()
            }
            row(if(info)"Thu gọn" else "Chi tiết",R.drawable.r4_tab1,iconBlue){info=!info;draw()}
        }
        if(info)card {
                if(BuildConfig.DEBUG)checkOnPhone()
                line(monitor.modelState,18,ink,true)
                line("H0 xét tối đa 4 lượt. Kiểm tra thủ công: tối đa 4.096 ký tự, 8 lượt.")

                line(monitor.stats.display(),15,ink)
                val ingress=IngressDiagnostics.snapshot(c)
                line("Kỹ thuật (từ khi cài): kết nối ${ingress["connected"]} · ngắt ${ingress["disconnected"]} · callback ${ingress["callback"]} · Zalo hợp lệ ${ingress["ACCEPT"]}",14)
                line("Lọc trước Đã nhận: app khác ${ingress["OTHER_APP"]} · hồ sơ khác ${ingress["OTHER_PROFILE"]} · bảo vệ tắt ${ingress["PROTECTION_OFF"]} · thiếu quyền ${ingress["ACCESS_MISSING"]}. Không chứa tin/tên. Bộ đếm phiên có thể reset.",14)
                val r=monitor.review
                line("Bạn đã đánh giá "+r.total+" lượt. Báo nhầm "+r.fp+" · Bỏ sót "+r.fn,15,ink)
                line("Dành cho mục đích phi thương mại. Mô hình dùng cả dữ liệu mô phỏng, không tự học từ tin của bạn. Điểm spam của Transformer không quyết định cảnh báo.",14)
                line("Ảnh và tệp bạn chọn được phân tích trên máy. OCR có thể đọc sai, quét tệp không thay thế phần mềm diệt virus.",14)
                line("Phiên bản "+BuildConfig.VERSION_NAME,14)
                line("Dữ liệu huấn luyện đã xử lý từ VNPhish của Phạm Thế Minh (CC BY-NC 4.0). Mẫu thống kê từ adamtc/scam_dialogues (Apache 2.0).",14)
                monitor.topic?.let{line("Chủ đề cảnh báo liên quan · "+it,14)}
                line("Đo từ khi Android chuyển tin cho ứng dụng. Chưa đo thời gian hiện biểu ngữ.",14)
                action("Lưu số đếm ẩn danh"){exportCounts()}
                action("Xóa số đếm và đánh giá"){monitor.resetStats()}
        }
        section("Thông báo và Zalo")
        group {
            row(if(monitor.quiet(c))"Dùng kênh có âm báo" else "Dùng kênh yên lặng",R.drawable.v3_bell,gold){
                monitor.setQuiet(c,!monitor.quiet(c));draw()
            }
            row("Quyền đọc thông báo",R.drawable.v3_lock,slate){accessSettings()}
            row("Thông báo của AntiScam",R.drawable.v3_bell,danger){notificationSettings()}
            if(installed()){
                row("Tùy chọn trong Zalo",R.drawable.r4_tab2,iconBlue){zaloPreferences()}
                row("Kênh Zalo trên Android",R.drawable.r4_tab4,iconBlue){notificationSettings(zaloPackage)}
            }
        }
        section("Tài khoản")
        group {
            row("Tạo mã khôi phục",R.drawable.v3_key,teal){accountScreen.setupRecovery()}
            row("Đăng xuất",R.drawable.v3_exit,slate){endSession(false)}
            row("Xóa tài khoản trên máy",R.drawable.v3_trash,danger,true){
                AlertDialog.Builder(c).setTitle("Xóa tài khoản đang dùng?")
                    .setMessage("Xóa thông tin đăng nhập và phiên của tài khoản này, tắt bảo vệ và lịch cập nhật. Không thể hoàn tác. Không ảnh hưởng tài khoản khác.")
                    .setNegativeButton("Hủy",null).setPositiveButton("Xóa tài khoản"){_,_->endSession(true)}.showShielded()
            }
        }
        section("Bảo vệ thiết bị")
        group {
            row(OverlayGuardService.label(c),R.drawable.v3_lock,teal){OverlayGuardService.configure(this@MainActivity)}
            val auto=ThreatIntel.enabled(c)
            row(if(auto)"Tắt cập nhật nguy cơ tự động" else "Cập nhật nguy cơ mỗi 12 giờ",R.drawable.v3_refresh,iconBlue){
                if(auto){ThreatIntel.periodic(c,false);draw()}
                else AlertDialog.Builder(c).setTitle("Tự cập nhật khi có mạng?")
                    .setMessage("Tải bộ lọc từ GitHub khi pin không yếu. Không gửi tin nhắn, tệp hoặc địa chỉ bạn kiểm tra.")
                    .setNegativeButton("Để sau",null)
                    .setPositiveButton("Bật"){_,_->ThreatIntel.periodic(c,true);draw()}.showShielded()
            }
        }
    }
    private fun consent(){
        AlertDialog.Builder(this).setTitle("Cho phép kiểm tra Zalo?").setMessage(
            "Android cấp quyền đọc thông báo từ nhiều ứng dụng, kể cả khi chạy nền. AntiScam chỉ xét tên hiển thị và nội dung xem trước Zalo trong hồ sơ này để cảnh báo trên máy. Không lưu văn bản hay gửi tin ra ngoài. Ngữ cảnh hết hạn sau 2 phút không hoạt động. Bạn có thể tắt bảo vệ và thu hồi quyền bất kỳ lúc nào.")
            .setNegativeButton("Để sau",null).setPositiveButton("Đồng ý"){_,_->
                monitor.update(this,true);draw()
                if(!monitor.hasAccess(this))accessSettings() else if(!monitor.canPost(this))alerts()
            }.showShielded()
    }
    private fun open(i:Intent) { try{startActivity(i)}catch(_:RuntimeException){toast("Hãy mở Cài đặt Android để cấp quyền.")} }
    private fun accessSettings()=open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    private fun notificationSettings(pkg:String=packageName)=open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,pkg))
    private fun zaloPreferences(){
        // Resolve the published preferences category, not an internal activity name.
        val prefs=Intent(Intent.ACTION_MAIN).addCategory(Notification.INTENT_CATEGORY_NOTIFICATION_PREFERENCES)
            .setPackage(zaloPackage)
        val target=packageManager.queryIntentActivities(prefs,0).mapNotNull { it.activityInfo }
            .firstOrNull { it.exported && it.packageName==zaloPackage }
        if(target!=null)try {
            startActivity(prefs.setClassName(zaloPackage,target.name))
            return
        }catch(_:ActivityNotFoundException){}catch(_:SecurityException){}
        toast("Trong Zalo: Cá nhân → Cài đặt → Thông báo.")
        notificationSettings(zaloPackage)
    }
    private fun alerts(){
        val p=getSharedPreferences("zalo",MODE_PRIVATE)
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED && !p.getBoolean("asked",false)){
            p.edit().putBoolean("asked",true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),102)
        }else notificationSettings()
    }
    private fun toast(s:String){Toast.makeText(this,s,Toast.LENGTH_SHORT).show()}
    private fun exportCounts() {
        val s=monitor.stats
        val o=JSONObject().put("app",packageName).put("scope","session_counts_only")
            .put("connected",monitor.connected).put("enabled",monitor.enabled(this))
            .put("listenerAllowed",monitor.hasAccess(this)).put("urgentAllowed",monitor.canPost(this))
            .put("reviewAllowed",monitor.canPost(this,true)).put("latencyBasis","callback_to_notify_ms")
            .put("decisionSamples",s.decisionCount).put("decisionP50",s.decisionPercentile(50)?:JSONObject.NULL)
            .put("decisionP95",s.decisionPercentile(95)?:JSONObject.NULL)
            .put("mediaSamples",s.mediaSampleCount)
            .put("mediaP50",s.mediaPercentile(50)?:JSONObject.NULL)
            .put("mediaP95",s.mediaPercentile(95)?:JSONObject.NULL)
            .put("samples",s.sampleCount).put("p50",s.percentile(50)?:JSONObject.NULL).put("p95",s.percentile(95)?:JSONObject.NULL)
        Observation.values().forEach{o.put(it.name,s[it])}
        o.put("ingressTechnicalTotals",JSONObject(IngressDiagnostics.snapshot(this)))
        val r=monitor.review
        o.put("feedback",JSONObject().put("alert_needed",r.tp).put("alert_unneeded",r.fp)
            .put("no_alert_needed",r.fn).put("no_alert_unneeded",r.tn))
        monitor.field?.let{
            it.timeout(SystemClock.elapsedRealtime())
            o.put("field",JSONObject().put("state",it.outcome).put("count",it.count)
                .put("seen",it.seenBanner ?: JSONObject.NULL))
        }
        pendingExport=o.toString(2)
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"AntiScam-SoDem.json"),100)
        }catch(_:RuntimeException){pendingExport=null;toast("Không thể mở trình lưu tệp.")}
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==101){
            val uri=data?.data
            if(resultCode==RESULT_OK && uri?.scheme=="content" && accounts.active()){
                startActivity(Intent(this,AttachmentActivity::class.java).apply{
                    action=Intent.ACTION_SEND
                    putExtra(Intent.EXTRA_STREAM,uri)
                    clipData=ClipData.newRawUri("Tệp đã chọn",uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
            return
        }
        if(requestCode!=100)return
        val payload=pendingExport
        pendingExport=null
        val uri=data?.data
        if(resultCode!=RESULT_OK||uri==null)return
        if(payload==null){toast("Chọn lưu lại để tạo bản mới.");return}
        try{
            requireNotNull(contentResolver.openOutputStream(uri)).bufferedWriter().use{it.write(payload)}
            toast("Đã lưu số đếm")
        }catch(_:Exception){toast("Chưa lưu được số đếm")}
    }
}

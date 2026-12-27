@file:Suppress("DEPRECATION")
package com.uth.smsguard.platform.inbox

import android.app.*
import android.content.*
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.uth.smsguard.MainActivity
import com.uth.smsguard.R
import com.uth.smsguard.displayName
import com.uth.smsguard.tone
import com.uth.smsguard.Advisory
import com.uth.smsguard.AntiTamperingWatchdog
import com.uth.smsguard.Evidence
import com.uth.smsguard.SecurityReport
import android.net.Uri


internal fun loadH0(c:Context)=LearnedRisk(c.assets.open("uth2_signals.txt"),c.assets.open("uth2_weights.txt"),
    try { c.assets.open("support12.txt").use { it.readBytes() } } catch (_:java.io.IOException){ null },
    try { c.assets.open("intent12.txt").use { it.readBytes() } } catch (_:java.io.IOException){ null })
internal object ZaloMonitor {
    private const val ALERT=21
    private const val NUDGE=23
    private const val CHANNEL="zalo_high_risk"
    private const val QUIET="zalo_high_risk_silent"
    private const val SOFT="zalo_review"
    private const val SINCE="enabled_since"
    private val main=Handler(Looper.getMainLooper())
    private val jobs by lazy { Handler(HandlerThread("OfflineZalo").apply{ start() }.looper) }
    private val deliveries=Delivery()
    var lastSpamSignal:Double?=null
        private set
    private const val MEDIA_PREF="scan_zalo_media_v2"
    fun mediaSince(c:Context)=prefs(c).getLong(MEDIA_PREF,0L)
    fun picturesEnabled(c:Context)=mediaSince(c)>0L
    fun allowPictures(c:Context,value:Boolean){
        prefs(c).edit().putLong(MEDIA_PREF,if(value)System.currentTimeMillis() else 0L).apply()
        if(!value)stopPictures()
    }
    val media=AutoMedia { app,notice,posted,start,evidence ->
        val alert=Outcome(notice,null,false,false,media=evidence?.copy(source="ZALO · "+evidence.source))
        val entry=SessionAlert(alert,null,posted,false)
        history=(listOf(entry)+history).take(30)
        if(last?.rule?.urgent!=true || notice.urgent){
            sender=null;last=alert;lastSpamSignal=null;latestAlert=entry;topic=null
            review=review.next()
            main.removeCallbacks(expire)
            main.postDelayed(expire,120000)
        }
        if(post(app,alert,null,null,start))count(Observation.MEDIA_POSTED,SystemClock.elapsedRealtime()-start)
        else count(Observation.MEDIA_BLOCKED)
        changes()
    }
    private fun stopPictures()=media.reset()
    // Only accessed by the analysis thread.
    private var engine=Decision(null)
    // Only the newest accepted suggestion needs a topic. Never queue a dictionary
    // lookup on the thread deciding whether a subsequent message needs an alert.
    private val topicRequest=Any()
    private val topicJobs=lazy { Handler(HandlerThread("ZaloTopics",Process.THREAD_PRIORITY_BACKGROUND).apply{ start() }.looper) }
    private var news:NewsTopics?=null
    private var generation=0

    private var offset=0L
    private var running=false
    private val budget=BurstBudget()
    private val gap=GapLimiter()
    private val spamRequest=Any()
    var connected=false
        private set
    var modelState="Chưa bật"
        private set
    var stats=SessionStats()
        private set
    var history=listOf<SessionAlert>()
        private set
    var latestAlert:SessionAlert?=null
        private set
    var sender:String?=null
        private set
    fun hideName(c:Context)=prefs(c).getBoolean("hide_sender",true)
    fun setHidden(c:Context,hide:Boolean){
        prefs(c).edit().putBoolean("hide_sender",hide).apply()
        if(hide)manager(c).apply{cancel(ALERT);cancel(NUDGE)}
    }
    private val rebindPlan=RebindPlan()
    private var retry:Runnable?=null
    private fun stopRebind(){
        retry?.let { main.removeCallbacks(it) }
        retry=null
        rebindPlan.reset()
    }
    fun reconnect(c:Context){
        if(connected || retry!=null)return
        val app=c.applicationContext
        rebindPlan.reset()
        fun schedule(){
            val delay=rebindPlan.next(connected,enabled(app),hasAccess(app)) ?: return
            val task=Runnable {
                retry=null
                if(connected || !enabled(app) || !hasAccess(app))return@Runnable
                try {
                    NotificationListenerService.requestRebind(ComponentName(app,ZaloListener::class.java))
                }catch(_:RuntimeException){ /* Retry only within this bounded plan. */ }
                schedule()
            }
            retry=task
            main.postDelayed(task,delay)
        }
        schedule()
    }
    var last:Outcome?=null
        private set
    var topic:String?=null
        private set
    var review=FieldReview()
        private set
    var field:LiveCheck?=null
        private set
    private val finishCheck=Runnable { field?.timeout(SystemClock.elapsedRealtime());changes() }
    fun startField(){
        if(!running)return
        main.removeCallbacks(finishCheck)
        field=LiveCheck(SystemClock.elapsedRealtime(),System.currentTimeMillis())
        main.postDelayed(finishCheck,120000)
        changes()
    }
    fun clearField(){
        main.removeCallbacks(finishCheck)
        field=null
        changes()
    }
    fun mark(target:Outcome, risky:Boolean):Boolean {
        if(last!==target || review.rated)return false
        review=review.vote(target.post,risky)
        changes()
        return true
    }
    var onChange:(()->Unit)?=null
    private fun changes(){onChange?.invoke()}
    private val expire=Runnable{sender=null;last=null;lastSpamSignal=null;latestAlert=null;topic=null;changes()}
    private val clean=object:Runnable{
        override fun run(){
            if(!running)return
            val now=SystemClock.elapsedRealtime()
            deliveries.expire(now)
            jobs.post { engine.expire(SystemClock.elapsedRealtime()) }
            main.postDelayed(this,15000)
        }
    }
    private fun prefs(c:Context)=c.getSharedPreferences("zalo",Context.MODE_PRIVATE)
    fun since(c:Context)=prefs(c).getLong(SINCE,0)
    fun enabled(c:Context)=com.uth.smsguard.Accounts.local(c).active() && since(c)>0
    fun quiet(c:Context)=prefs(c).getBoolean("quiet",false)
    fun setQuiet(c:Context,v:Boolean) { prefs(c).edit().putBoolean("quiet",v).apply() }
    fun hasAccess(c:Context):Boolean {
        val service=ComponentName(c,ZaloListener::class.java)
        return try {
            if(Build.VERSION.SDK_INT>=27) manager(c).isNotificationListenerAccessGranted(service)
            else Settings.Secure.getString(c.contentResolver,"enabled_notification_listeners")
                .orEmpty().split(':').any{ ComponentName.unflattenFromString(it)==service }
        } catch (_:SecurityException){false}
    }
    private fun manager(c:Context)=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private fun channel(c:Context,soft:Boolean)=if(soft) SOFT else if(quiet(c)) QUIET else CHANNEL
    fun canPost(c:Context,soft:Boolean=false):Boolean {
        val m=manager(c)
        return m.areNotificationsEnabled() &&
            m.getNotificationChannel(channel(c,soft))?.importance!=NotificationManager.IMPORTANCE_NONE
    }
    fun update(c:Context,enabled:Boolean) {
        prefs(c).edit().putLong(SINCE,if(enabled)System.currentTimeMillis() else 0).apply()
        if(!enabled){allowPictures(c,false);stopRebind();reset(c)} else {reconnect(c);sync(c)}
        AntiTamperingWatchdog.refresh(c)
    }
    fun connected(c:Context,value:Boolean){
        connected=value
        if(value){stopRebind();sync(c)}
        else {
            if(running)reset(c)
            reconnect(c)
        }
        AntiTamperingWatchdog.refresh(c)
        changes()
    }
    fun sync(c:Context) {
        val app=c.applicationContext
        if(!enabled(c)||!hasAccess(c)||!connected){
            if(running)reset(c)
            return
        }
        if(running)return
        running=true
        offset=SystemClock.elapsedRealtime()-System.currentTimeMillis()
        val version=++generation
        modelState="Đang nạp H0"
        main.postDelayed(clean,15000)
        jobs.post {
            val model=try{loadH0(app)}catch(_:Exception){null}
            engine=Decision(model,com.uth.smsguard.HybridSecurityEngine.urlCheck(app))
            main.post {
                if(version==generation){
                    modelState=if(model==null)"Lỗi H0 · chỉ dùng luật" else "H0 sẵn sàng"
                    changes()
                }
            }
        }
    }
    fun reset(c:Context) {
        stopPictures()
        lastSpamSignal=null
        generation++
        main.removeCallbacks(clean)
        main.removeCallbacks(expire)
        if(running){
            jobs.removeCallbacksAndMessages(null)
            jobs.post { engine.clear();engine=Decision(null) }
            if(topicJobs.isInitialized()){
                topicJobs.value.removeCallbacksAndMessages(null)
                topicJobs.value.post {news=null}
            }
        }
        main.removeCallbacks(finishCheck)
        field=null
        running=false
        budget.clear()
        gap.reset()
        modelState="Chưa hoạt động"
        deliveries.clear()
        stats=SessionStats()
        review=FieldReview()
        sender=null;last=null;latestAlert=null
        history=emptyList()
        topic=null
        manager(c).apply {cancel(ALERT);cancel(NUDGE);cancel(InboxLimits.GAP_ID)}
        changes()
    }
    fun resetStats(){
        lastSpamSignal=null
        if(topicJobs.isInitialized())topicJobs.value.removeCallbacksAndMessages(topicRequest)
        stats=SessionStats()
        review=FieldReview()
        sender=null;last=null;latestAlert=null
        topic=null
        clearField()
    }
    fun clearHistory(c:Context){
        lastSpamSignal=null
        stopPictures()
        if(topicJobs.isInitialized())topicJobs.value.removeCallbacksAndMessages(topicRequest)
        history=emptyList()
        sender=null;last=null;latestAlert=null
        topic=null
        manager(c).apply{cancel(ALERT);cancel(NUDGE);cancel(InboxLimits.GAP_ID)}
        changes()
    }
    fun count(event:Observation,ms:Long?=null){
        stats=stats.add(event,ms)
        changes()
    }
    /** Report loss of coverage without changing the last verdict or reusing an alert slot. */
    fun incomplete(c:Context,reason:Observation) {
        count(reason)
        count(Observation.CAPPED)
        if(!gap.allow(SystemClock.elapsedRealtime()) || !connected || !enabled(c) || !hasAccess(c))return
        try {
            val m=manager(c)
            if(!canPost(c,true))return count(Observation.GAP_BLOCKED)
            if(m.getNotificationChannel(SOFT)==null){
                m.createNotificationChannel(NotificationChannel(SOFT,"Gợi ý xác minh",
                    NotificationManager.IMPORTANCE_LOW).apply {
                    lockscreenVisibility=Notification.VISIBILITY_PRIVATE
                    setSound(null,null);enableVibration(false)
                })
            }
            val intent=Intent(c,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val open=PendingIntent.getActivity(c,InboxLimits.GAP_ID,intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val warning=Notification.Builder(c,SOFT).setSmallIcon(R.drawable.ic_sms_alert)
                .setContentTitle("Chưa kiểm tra được hết tin")
                .setContentText("Có nội dung chưa được xét. Đừng gửi mã hoặc chuyển tiền khi chưa xác minh.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
                .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(120000L).build()
            m.notify(InboxLimits.GAP_ID,warning)
            count(Observation.GAP_POSTED)
        }catch(_:RuntimeException){count(Observation.GAP_BLOCKED)}
    }
    fun process(c:Context,key:String,thread:String?,body:String,stamp:Long,received:Long,name:CharSequence?=null,event:String?=null,posted:Long=0L,hasMessageTime:Boolean=false){
        val fixture=FieldProbe.child(event,body)
        FieldProbe.mark(fixture,"extracted",received)
        val app=c.applicationContext
        if(!running)sync(app)
        if(!running)return FieldProbe.mark(fixture,"skip=not_running",received)
        val now=SystemClock.elapsedRealtime()
        val wall=System.currentTimeMillis()
        if(fixture!=null && fixture.contains(":ZL-")){
            FieldProbe.mark(fixture,"ageMs="+(wall-stamp)+" beforeConsent="+(stamp<since(app)),received)
        }
        // Acquire before mutating dedup so a capped message remains retryable.
        val lane=budget.acquire(deliveries.lane(thread ?: key))
        if(lane==null){
            FieldProbe.mark(fixture,"capped",received)
            return incomplete(app,Observation.TEXT_CAPPED)
        }
        val dispatch=try{deliveries.accept(key,thread,body,stamp,since(app),wall,now,posted)}
            catch(e:RuntimeException){budget.release(lane);throw e}
        if(fixture!=null)FieldProbe.mark(fixture,"dispatch="+dispatch.name,received)
        if(dispatch==Dispatch.DUPLICATE || dispatch==Dispatch.STALE)budget.release(lane)
        when(dispatch){
            Dispatch.DUPLICATE->return count(Observation.DUPLICATE)
            Dispatch.LATE->count(Observation.LATE)
            Dispatch.STALE->return count(Observation.SKIPPED)
            else->Unit
        }
        val version=generation
        // Preserve event spacing even when several messages arrived in one update.
        // Use a stable translation for every event in this session. Sampling two
        // clocks per message can reverse two closely spaced timestamps.
        val eventTime=stamp+offset
        // A fresh late message can still contain a direct request. It must never
        // inherit later evidence or mutate context for the next ordered turn.
        val route=thread.takeUnless { dispatch==Dispatch.LATE }
        val shown=displayName(name)
        FieldProbe.mark(fixture,"queued",received)
        val queued=jobs.post {
            FieldProbe.mark(fixture,"worker",received)
            val result=try{
                if(fixture==null)engine.apply(route,body,eventTime)
                else engine.evaluate(route,body,eventTime){FieldProbe.mark(fixture,"normalized",received)}
            }catch(_:Exception){ null }
            FieldProbe.decision(fixture,result,received)
            main.post work@{
                if(version!=generation){
                    FieldProbe.mark(fixture,"skip=session_changed",received)
                    return@work
                }
                budget.release(lane)
                if(!enabled(app)||!hasAccess(app)||!connected){
                    FieldProbe.mark(fixture,"skip=access_or_session_lost",received)
                    reset(app);return@work
                }
                if(result==null){incomplete(app,Observation.ERROR);return@work}
                review=review.next()
                if(topicJobs.isInitialized())topicJobs.value.removeCallbacksAndMessages(topicRequest)
                sender=shown;last=result
                lastSpamSignal=null
                val entry=SessionAlert(result,shown,if(hasMessageTime || posted<=0L)stamp else posted,hasMessageTime)
                latestAlert=entry
                topic=null
                main.removeCallbacks(expire)
                main.postDelayed(expire,120000)
                count(if(route==null)Observation.SINGLE else Observation.ROUTABLE,SystemClock.elapsedRealtime()-received)
                if(result.failed)count(Observation.ERROR)
                if(result.ai!=null)count(Observation.MODEL)
                if((result.ai?.used ?: 0)>1)count(Observation.LINKED)
                if(result.rule==ZaloNotice.REVIEW)count(Observation.REVIEW)
                var sent=false
                if(result.post){
                    history=(listOf(entry)+history).take(30)
                    count(if(result.rule.urgent)Observation.HIGH else Observation.NUDGE)
                    if(result.borrow)count(Observation.LOAN)
                    if(post(app,result,shown,fixture,received)){
                        sent=true
                        count(Observation.POSTED,SystemClock.elapsedRealtime()-received)
                        count(if(result.rule.urgent)Observation.HIGH_SENT else Observation.NUDGE_SENT)
                    }else count(Observation.BLOCKED)
                    matchTopic(app,body,result,version)
                }
                if(fixture!=null)FieldProbe.mark(fixture,"submitted=$sent",received)
                // The research score cannot change the alert. Coalesce obsolete
                // jobs on the background thread; never delay the next decision.
                val background=topicJobs.value
                background.removeCallbacksAndMessages(spamRequest)
                background.postAtTime({
                    val spam=Advisory.spam(app,body)
                    main.post {
                        if(version==generation && last===result){
                            lastSpamSignal=spam
                            changes()
                        }
                    }
                },spamRequest,SystemClock.uptimeMillis())
                field?.let {
                    it.record(received,stamp,route,result.ai?.used,result.rule.urgent,sent)
                    if(it.done)main.removeCallbacks(finishCheck)
                    changes()
                }
            }
        }
        if(!queued){
            budget.release(lane)
            FieldProbe.mark(fixture,"error=queue",received)
            incomplete(app,Observation.TEXT_CAPPED)
        }
    }

    private fun matchTopic(app:Context,body:String,result:Outcome,version:Int) {
        val worker=topicJobs.value
        worker.postAtTime({
            val hit=try {
                val index=news ?: NewsTopics(app.assets.open("topics.bin")).also{news=it}
                index.topic(body)
            }catch(_:Exception){null}
            if(hit!=null)main.post{ if(version==generation && last===result){topic=hit;changes()} }
        },topicRequest,SystemClock.uptimeMillis()+1000L)
    }

    private fun post(c:Context,result:Outcome,shown:String?,trace:String?,received:Long):Boolean {
        fun blocked(reason:String):Boolean {
            FieldProbe.mark(trace,reason,received)
            return false
        }
        val notice=result.finalNotice
        val soft=!notice.urgent
        return try {
            val m=manager(c)
            val ch=channel(c,soft)
            val hidden=hideName(c)
            val suffix=if(!hidden && shown!=null)" · $shown (chưa xác minh)" else ""
            val title="Zalo · "+result.tone.label+suffix
            val body=result.reason+" "+notice.advice+" Xác minh qua số đã lưu."
            if(!m.areNotificationsEnabled())return blocked("blocked=permission")
            val current=m.getNotificationChannel(ch)
            if(current?.importance==NotificationManager.IMPORTANCE_NONE)return blocked("blocked=channel")
            if(current==null)m.createNotificationChannel(NotificationChannel(ch,when(ch){
                SOFT->"Gợi ý xác minh";QUIET->"Cảnh báo yên lặng";else->"Cảnh báo khẩn"
            },when(ch){ SOFT->NotificationManager.IMPORTANCE_LOW; QUIET->NotificationManager.IMPORTANCE_DEFAULT
                else->NotificationManager.IMPORTANCE_HIGH }).apply{
                lockscreenVisibility=Notification.VISIBILITY_PRIVATE
                if(ch!=CHANNEL){setSound(null,null);enableVibration(false)}
            })
            if(current==null && m.getNotificationChannel(ch)?.importance==NotificationManager.IMPORTANCE_NONE)return blocked("blocked=new_channel")
            val intent=Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val id=if(soft)NUDGE else ALERT
            val pi=PendingIntent.getActivity(c,id,intent.putExtra("history",true),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val proof=Evidence.from(result,"ZALO")
            val n=Notification.Builder(c,ch).setSmallIcon(R.drawable.ic_sms_alert)
                .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body+"\n"+proof.summary()))
                .addAction(Notification.Action.Builder(null,"Báo cáo pháp y",SecurityReport.pending(c,proof)).build())
                .setColor(if(soft)0xffa36200.toInt() else 0xffdc2626.toInt())
                .setVisibility(if(hidden)Notification.VISIBILITY_PRIVATE else Notification.VISIBILITY_PUBLIC).setAutoCancel(true)
                .setPublicVersion(Notification.Builder(c,ch).setSmallIcon(R.drawable.ic_sms_alert)
                    .setContentTitle("Zalo · "+result.tone.label).setContentText("Mở ứng dụng để xác minh").build())
                .setContentIntent(pi).setTimeoutAfter(120000L).build()
            m.notify(id,n)
            if(trace!=null)FieldProbe.mark(trace,"notify=$id",received)
            true
        }catch(_:RuntimeException){blocked("blocked=notify_error")}
    }
}

class ZaloListener: NotificationListenerService(){
    override fun onListenerConnected(){ IngressDiagnostics.record(this,"connected");ZaloMonitor.connected(this,true) }
    override fun onListenerDisconnected(){
        IngressDiagnostics.record(this,"disconnected")
        ZaloMonitor.connected(this,false)
    }
    override fun onDestroy(){ ZaloMonitor.connected(this,false);super.onDestroy() }
    private val inbox by lazy {ZaloInbox(this)}
    override fun onNotificationPosted(posted:StatusBarNotification){
        inbox.receive(posted,callback=true)
    }
}

/** Android event boundary. The service and the offline fixture share this exact parser. */
internal class ZaloInbox(private val context:Context) {
    private fun hidden()=ZaloMonitor.count(Observation.HIDDEN)
    private fun skip()=ZaloMonitor.count(Observation.SKIPPED)

    fun receive(posted:StatusBarNotification,callback:Boolean=false){
        val received=SystemClock.elapsedRealtime()
        val gate=if(posted.packageName!="com.zing.zalo")IngressGate.OTHER_APP else
            ingressGate(posted.packageName,posted.user==Process.myUserHandle(),
                ZaloMonitor.enabled(context),ZaloMonitor.hasAccess(context))
        IngressDiagnostics.record(context,gate.name,callback)
        val event=if(gate==IngressGate.OTHER_APP || gate==IngressGate.OTHER_PROFILE)null else FieldProbe.begin()
        if(event!=null)FieldProbe.mark(event,"listener="+gate.name,received)
        fun hidden(){FieldProbe.mark(event,"skip=hidden",received);ZaloMonitor.count(Observation.HIDDEN)}
        fun skip(){FieldProbe.mark(event,"skip=sender",received);ZaloMonitor.count(Observation.SKIPPED)}
        if(gate!=IngressGate.ACCEPT)return
        ZaloMonitor.count(Observation.RECEIVED)
        val n=posted.notification
        val excluded=when {
            !ZaloContextPolicy.isFresh(ZaloMonitor.since(context),posted.postTime,System.currentTimeMillis())->"skip=stale"
            n.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT)!=0->"skip=summary_or_ongoing"
            n.category in setOf(Notification.CATEGORY_CALL,Notification.CATEGORY_TRANSPORT,
                Notification.CATEGORY_SERVICE,Notification.CATEGORY_PROGRESS,Notification.CATEGORY_ALARM)->"skip=category"
            else->null
        }
        if(excluded!=null){
            FieldProbe.mark(event,excluded,received)
            return ZaloMonitor.count(Observation.SKIPPED)
        }
        try {
            val extras=n.extras ?: return hidden()
            val batch=extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            val group=if(Build.VERSION.SDK_INT>=28 && extras.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION))
                extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION,true) else null
            val conversation=extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            if(event!=null){
                val mode=when {
                    group==true || !conversation.isNullOrBlank()->"group"
                    group==false->"direct"
                    else->"unknown"
                }
                FieldProbe.mark(event,"mode=$mode batch="+(batch?.size ?: 0),received)
            }
            if(!batch.isNullOrEmpty()){
                if(batch.size>InboxLimits.BATCH)ZaloMonitor.incomplete(context,Observation.TEXT_CAPPED)
                if(Build.VERSION.SDK_INT>=30){
                    val own=extras.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON)
                    val messages=Notification.MessagingStyle.Message.getMessagesFromBundleArray(batch.takeLast(InboxLimits.BATCH).toTypedArray())
                    if(messages.isEmpty())return hidden()
                    if(event!=null){
                        for (field in listOf(Notification.EXTRA_TEXT,Notification.EXTRA_BIG_TEXT)){
                            val text=usablePreview(extras.getCharSequence(field),null) ?: continue
                            val id=FieldProbe.child(event,text)
                            if(id?.contains(":ZL-")==true)
                                FieldProbe.mark(event,"preview="+field+" fixture="+id.substringAfter(':')+" whenAge="+(posted.postTime-n.`when`),received)
                        }
                        messages.forEachIndexed { index,m ->
                            val id=FieldProbe.child(event,usablePreview(m.text,null) ?: "")
                            if(id?.contains(":ZL-")==true)
                                FieldProbe.mark(event,"index="+index+" fixture="+id.substringAfter(':')+" postDelta="+(posted.postTime-m.timestamp),received)
                        }
                    }
                    val direct=group==false && conversation.isNullOrBlank()
                    val skipCount=historyPrefix(messages,posted,event,received,{it.timestamp},{it.text})
                    for(msg in messages.drop(skipCount).sortedBy{it.timestamp}){
                        val p=msg.senderPerson
                        if(p==null || p==own || (!p.key.isNullOrBlank() && p.key==own?.key) ||
                            (!p.uri.isNullOrBlank() && p.uri==own?.uri)){skip();continue}
                        val body=usablePreview(msg.text,null)
                        if((msg.text?.length ?: 0)>4096)ZaloMonitor.incomplete(context,Observation.TRUNCATED)
                        val banner=Route.banner(posted.key,p.key,p.uri)
                        val stamp=msg.timestamp.takeIf{it>0} ?: posted.postTime
                        val media=ZaloMonitor.media.offer(context,banner,stamp,posted.postTime,body,
                            msg.dataUri,if(msg===messages.last())extras else null,event,received)
                        if(body==null){if(!media)hidden();continue}
                        if(media && MediaPolicy.isLabelOnly(body))continue
                        val thread=Route.route(n.shortcutId,p.key,p.uri,direct)
                        ZaloMonitor.count(Observation.EXTRACTED)
                        ZaloMonitor.process(context,banner,thread,body,stamp,received,p.name,event,posted.postTime,msg.timestamp>0)
                    }
                }else{
                    readLegacy(posted,n,extras,batch,received,event)
                }
            }else{
                val big=extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                val normal=extras.getCharSequence(Notification.EXTRA_TEXT)
                val lines=extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                val body=usablePreview(big,normal,lines)
                if((big?.length ?: 0)>4096 || (normal?.length ?: 0)>4096 ||
                    (lines?.lastOrNull()?.length ?: 0)>4096)ZaloMonitor.incomplete(context,Observation.TRUNCATED)
                val media=ZaloMonitor.media.offer(context,posted.key,n.`when`.takeIf{it>0L} ?: posted.postTime,
                    posted.postTime,body,null,extras,event,received)
                if(body==null){if(!media)hidden();return}
                if(media && MediaPolicy.isLabelOnly(body))return
                val sender=previewSender(extras.getCharSequence(Notification.EXTRA_TITLE),group==true,conversation)
                ZaloMonitor.count(Observation.EXTRACTED)
                ZaloMonitor.process(context,Route.banner(posted.key,null,null),null,body,n.`when`.takeIf {it>0L} ?: posted.postTime,received,sender,event,posted.postTime)
            }
        }catch(_:RuntimeException){FieldProbe.mark(event,"error=extract",received);ZaloMonitor.incomplete(context,Observation.ERROR)}
    }

    private inline fun <T> historyPrefix(rows:List<T>,posted:StatusBarNotification,event:String?,
                                         received:Long,stamp:(T)->Long,text:(T)->CharSequence?):Int {
        if(rows.size<4 || stamp(rows.first())<=posted.postTime)return 0
        val n=posted.notification
        val preview=usablePreview(null,n.extras.getCharSequence(Notification.EXTRA_TEXT)) ?: return 0
        val count=restampedPrefix(rows.map(stamp),posted.postTime,n.`when`,
            preview==usablePreview(text(rows.last()),null))
        if(count>0){
            if(event!=null)FieldProbe.mark(event,"skip=restamped_history count=$count",received)
            repeat(count){ZaloMonitor.count(Observation.SKIPPED)}
        }
        return count
    }

    internal fun readLegacy(posted:StatusBarNotification,n:Notification,extras:Bundle,
                            batch:Array<out android.os.Parcelable>,received:Long,event:String?=null) {
        // On Android 8–10 Android supplies a Bundle per turn. Never use
        // names or the notification ID to reconstruct conversation identity.
        val valid=batch.takeLast(InboxLimits.BATCH).filterIsInstance<Bundle>()
        if(valid.isEmpty())return hidden()
        val own=if(Build.VERSION.SDK_INT>=28)extras.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON) else null
        val skipCount=historyPrefix(valid,posted,event,received,{it.getLong("time")},{it.getCharSequence("text")})
        for(b in valid.drop(skipCount).sortedBy {it.getLong("time")}) {
            try {
                val msgText=usablePreview(b.getCharSequence("text"),null)
                val sender=if(Build.VERSION.SDK_INT>=28)b.getParcelable<Person>("sender_person") else null
                val thread=if(Build.VERSION.SDK_INT>=28){
                    if(sender==null && b.getCharSequence("sender").isNullOrBlank() ||
                        sender!=null && (sender==own || (!sender.key.isNullOrBlank() && sender.key==own?.key) ||
                            (!sender.uri.isNullOrBlank() && sender.uri==own?.uri))){skip();continue}
                    val direct=extras.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION) &&
                        !extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION,true) &&
                        extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE).isNullOrBlank()
                    Route.route(n.shortcutId,sender?.key,sender?.uri,direct)
                }else{
                    if(b.getCharSequence("sender").isNullOrBlank()){skip();continue}
                    null
                }
                val banner=if(Build.VERSION.SDK_INT>=28)Route.banner(posted.key,sender?.key,sender?.uri)
                    else Route.banner(posted.key,null,null)
                if((b.getCharSequence("text")?.length ?: 0)>4096)ZaloMonitor.incomplete(context,Observation.TRUNCATED)
                val media=ZaloMonitor.media.offer(context,banner,b.getLong("time").takeIf{it>0} ?: posted.postTime,
                    posted.postTime,msgText,b.getParcelable<Uri>("uri"),if(b===valid.last())extras else null,event,received)
                if(msgText==null){if(!media)hidden();continue}
                if(media && MediaPolicy.isLabelOnly(msgText))continue
                ZaloMonitor.count(Observation.EXTRACTED)
                ZaloMonitor.process(context,banner,thread,msgText,b.getLong("time").takeIf{it>0} ?: posted.postTime,received,
                    b.getCharSequence("sender") ?: if(Build.VERSION.SDK_INT>=28)sender?.name else null,event,posted.postTime,b.getLong("time")>0)
            }catch(_:RuntimeException){ZaloMonitor.count(Observation.ERROR)}
        }
    }
}

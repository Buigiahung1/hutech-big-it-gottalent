package com.uth.smsguard.platform.inbox

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.*
import android.os.Process
import com.uth.smsguard.MediaScan
import com.uth.smsguard.ScanReport

/** Single opt-in channel. Only call after the Zalo, profile, sender and freshness gates. */
internal class AutoMedia(private val publish:(Context,ZaloNotice,Long,Long,com.uth.smsguard.Evidence?)->Unit) {
    private val main=Handler(Looper.getMainLooper())
    private val worker=lazy { Handler(HandlerThread("ZaloMedia",Process.THREAD_PRIORITY_BACKGROUND).apply{start()}.looper) }
    private val seen=ZaloNoticeWindow()
    private val pending=mutableSetOf<CancellationSignal>()
    private var lastIncomplete:Long?=null

    fun reset(){
        if(worker.isInitialized())worker.value.removeCallbacksAndMessages(null)
        val previous=pending.toList()
        pending.clear()
        previous.forEach {
            main.removeCallbacksAndMessages(it)
            it.cancel()
        }
        seen.clear()
        lastIncomplete=null
    }

    private fun permitted(c:Context,posted:Long)=ZaloMonitor.connected && ZaloMonitor.picturesEnabled(c) &&
        posted>=ZaloMonitor.mediaSince(c) &&
        ZaloMonitor.enabled(c) && ZaloMonitor.hasAccess(c) &&
        ZaloContextPolicy.isFresh(ZaloMonitor.since(c),posted,System.currentTimeMillis())

    private fun readUri(c:Context,uri:Uri,signal:CancellationSignal):ScanReport? {
        val authority=uri.encodedAuthority ?: return null
        if(uri.scheme!="content" || uri.toString().length>8192 ||
            !authority.matches(Regex("[a-zA-Z0-9._-]{1,255}")) || uri.path.isNullOrBlank())return null
        val granted=c.checkUriPermission(uri,Process.myPid(),Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION)==PackageManager.PERMISSION_GRANTED
        @Suppress("DEPRECATION")
        val owner=c.packageManager.resolveContentProvider(authority,0)?.packageName
        if(!MediaPolicy.allowed(uri.scheme,owner,granted))return null
        return MediaScan.shared(c,uri,signal)
    }

    private fun analyze(c:Context,source:Any?,signal:CancellationSignal):ScanReport? {
        if(source is Uri)return readUri(c,source,signal)
        val bitmap=when {
            source is Bitmap->source
            source is Icon && Build.VERSION.SDK_INT>=28 -> when(source.type){
                Icon.TYPE_URI->return readUri(c,source.uri,signal)
                Icon.TYPE_BITMAP,Icon.TYPE_ADAPTIVE_BITMAP->(source.loadDrawable(c) as? BitmapDrawable)?.bitmap
                else->null
            }
            else->null
        } ?: return null
        if(bitmap.isRecycled || minOf(bitmap.width,bitmap.height)<64 ||
            bitmap.width.toLong()*bitmap.height>3_200_000L)return null
        val copy=bitmap.copy(Bitmap.Config.ARGB_8888,false) ?: return null
        return try{ MediaScan.image(c,copy) }finally{copy.recycle()}
    }

    private fun safeScan(app:Context,source:Any,signal:CancellationSignal,posted:Long):ScanReport? =
        try{
            if(!signal.isCanceled && permitted(app,posted))analyze(app,source,signal) else null
        }catch(_:Exception){null}catch(_:OutOfMemoryError){null}catch(_:LinkageError){null}

    @Suppress("DEPRECATION")
    fun offer(c:Context,key:String,stamp:Long,posted:Long,preview:CharSequence?,uri:Uri?,
              extras:Bundle?,event:String?,received:Long):Boolean {
        if(!ZaloMonitor.picturesEnabled(c))return false
        val picture=try{
            extras?.get(Notification.EXTRA_PICTURE) as? Bitmap ?:
                if(Build.VERSION.SDK_INT>=31)extras?.get(Notification.EXTRA_PICTURE_ICON) as? Icon else null
        }catch(_:RuntimeException){null}
        val source=picture ?: uri
        val hint=MediaPolicy.hint(preview)
        if(source==null && !hint)return false
        val app=c.applicationContext
        val now=SystemClock.elapsedRealtime()
        val kind=if(picture!=null && uri!=null)"picture_and_uri" else
            when(source){is Bitmap->"bitmap";is Icon->"icon";is Uri->"uri";else->"label"}
        if(event!=null)FieldProbe.mark(event,"media="+kind,received)
        val wall=System.currentTimeMillis()
        if(!permitted(app,posted) || stamp<maxOf(ZaloMonitor.since(app),ZaloMonitor.mediaSince(app)) ||
            (wall-stamp !in 0..120000L && stamp-posted !in 1..1000L))return true
        if(source!=null && pending.size>=InboxLimits.MEDIA_PENDING){
            // Do not mark a rejected item as seen; Zalo may repost after the burst.
            ZaloMonitor.incomplete(app,Observation.MEDIA_CAPPED)
            return true
        }
        if(!seen.accept(Route.delivery(key,null,stamp),kind,now))return true
        if(source==null){
            // Executable names are handled as a stronger, specific warning in Decision.
            if(!com.uth.smsguard.FileRisk.riskyAttachmentPreview(preview?.toString().orEmpty()))
                incomplete(app,posted,received)
            return true
        }
        val signal=CancellationSignal()
        pending.add(signal)
        val timeout=Runnable {
            if(pending.remove(signal)){
                // Detach queued bitmaps immediately, even when OCR is still busy.
                worker.value.removeCallbacksAndMessages(signal)
                signal.cancel()
                if(permitted(app,posted))ZaloMonitor.incomplete(app,Observation.MEDIA_TIMEOUT)
            }
        }
        main.postAtTime(timeout,signal,SystemClock.uptimeMillis()+20000L)
        val queued=worker.value.postAtTime({
            val report=safeScan(app,source,signal,posted)
            val first=MediaPolicy.verdict(report)
            // A harmless thumbnail is not proof about an attached file. Both
            // sources remain subject to the same permission gate and time budget.
            val other=uri?.takeIf { picture!=null && first?.urgent!=true }
            val second=other?.let{safeScan(app,it,signal,posted)}
            val combined=if(other==null)first else MediaPolicy.stronger(first,MediaPolicy.verdict(second))
            main.post done@{
                main.removeCallbacks(timeout)
                if(!pending.remove(signal) || signal.isCanceled || !permitted(app,posted))return@done
                val read=report!=null || second!=null
                if(read)ZaloMonitor.count(Observation.MEDIA_READ)
                if(event!=null)FieldProbe.mark(event,"mediaRead="+read+
                    " qr="+((report?.qrCount ?: 0)+(second?.qrCount ?: 0))+
                    " ocr="+(report?.ocrRead==true || second?.ocrRead==true)+
                    " risk="+(combined?.urgent==true),received)
                val notice=combined ?: return@done
                if(notice==ZaloNotice.UNSCANNED)incomplete(app,posted,received)
                else publish(app,notice,posted,received,(if(notice==first)report else second)?.audit())
            }
        },signal,SystemClock.uptimeMillis())
        if(!queued){
            main.removeCallbacks(timeout)
            pending.remove(signal)
            signal.cancel()
            ZaloMonitor.incomplete(app,Observation.MEDIA_CAPPED)
        }
        return true
    }

    private fun incomplete(c:Context,posted:Long,received:Long){
        // Avoid one nudge per picture during a burst. Never rate-limit high risk.
        val now=SystemClock.elapsedRealtime()
        if(lastIncomplete?.let { now-it in 0 until 120000L }==true)return
        lastIncomplete=now
        publish(c,ZaloNotice.UNSCANNED,posted,received,null)
    }
}

package com.uth.smsguard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

class ThreatSyncWorker(context:Context,params:WorkerParameters):Worker(context,params) {
    override fun doWork():Result {
        val c=applicationContext
        if(!ThreatIntel.enabled(c) || isStopped)return Result.success()
        ThreatIntel.refresh(c) { !isStopped && ThreatIntel.enabled(c) }
        // No retry loop: keep the verified snapshot and check on the next scheduled run.
        return Result.success()
    }
}

/** Every lookup uses a single immutable snapshot. Only the worker talks to the public feed. */
internal object ThreatIntel {
    private const val BASE="https://raw.githubusercontent.com/Buigiahung1/hutech-big-it-gottalent/threat-feed-v19/"
    private const val BINARY="threat_bloom.bin"
    private const val MANIFEST="threat_manifest.json"
    private const val JOB="uth-threats-v19"
    private const val META_LIMIT=8192
    private val executor=Executors.newSingleThreadExecutor()
    private val preparing=AtomicBoolean()
    private val refreshing=AtomicBoolean()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val loadLock=Any()
    private data class Meta(val version:Long,val sha:String,val count:Int,val json:String)
    private data class Snapshot(val meta:Meta,val filter:ThreatBloom,val label:String)
    @Volatile private var current:Snapshot?=null
    @Volatile private var failed=false
    @Volatile private var hint=""
    @Volatile var onChange:(()->Unit)?=null
    private fun notifyUi(){ main.post { onChange?.invoke() } }
    private fun prefs(c:Context)=c.getSharedPreferences(JOB,Context.MODE_PRIVATE)
    fun version():String?=current?.meta?.version?.toString()
    /** A masked editor may only consult a previously verified in-memory snapshot. */
    fun loadedMatch(host:String,path:String):String? {
        val db=current ?: return null
        return if(db.filter.lookup(host,path))db.meta.version.toString() else null
    }
    fun enabled(c:Context):Boolean=prefs(c).getBoolean("periodic",false)
    @Suppress("UNUSED_PARAMETER")
    fun status(c:Context):String {
        val db=current ?: return if(failed)"Cơ sở dữ liệu mối đe dọa chưa khả dụng" else "Đang kiểm tra dữ liệu mối đe dọa…"
        return "Cơ sở dữ liệu mối đe dọa: Đã cập nhật "+db.label+" • Sẵn sàng Offline"+hint
    }
    fun prepare(c:Context) {
        if(current!=null || !preparing.compareAndSet(false,true))return
        val app=c.applicationContext
        executor.execute {
            try { snapshot(app) } finally { preparing.set(false);notifyUi() }
        }
    }
    fun matches(c:Context,host:String)=lookup(c,host,"")
    fun lookup(c:Context,host:String,pathQuery:String):Boolean {
        val db=current ?: if(Looper.myLooper()===Looper.getMainLooper()){
            prepare(c)
            return false
        } else snapshot(c.applicationContext)
        return db?.filter?.lookup(host,pathQuery)==true
    }
    private fun parse(raw:String):Meta {
        val j=JSONObject(raw)
        require(j.getInt("schema")==1 && j.getInt("byte_count")==ThreatBloom.SIZE &&
            j.getInt("probes")==ThreatBloom.PROBES && j.getInt("entry_count") in 50000..ThreatBloom.MAX_KEYS)
        val version=j.getLong("version")
        val sha=j.getString("sha256")
        require(version>0 && Instant.parse(j.getString("timestamp")).epochSecond==version)
        require(sha.matches(Regex("[a-f0-9]{64}")))
        return Meta(version,sha,j.getInt("entry_count"),raw)
    }
    private fun InputStream.bounded(limit:Int):ByteArray=use {
        val bytes=ByteArrayOutputStream(limit)
        val buf=ByteArray(8192)
        while(true) {
            val n=read(buf)
            if(n<0)break
            require(n>0 && bytes.size()+n<=limit)
            bytes.write(buf,0,n)
        }
        bytes.toByteArray()
    }
    private fun verified(meta:Meta,data:ByteArray):Snapshot {
        val db=ThreatBloom.checked(data,meta.sha,meta.count)
        val label=Instant.ofEpochSecond(meta.version).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
        return Snapshot(meta,db,label)
    }
    private fun store(c:Context)=AtomicFile(File(c.filesDir,BINARY))
    private fun snapshot(c:Context):Snapshot?=synchronized(loadLock){
        current ?: try {
            val bundled=parse(c.assets.open(MANIFEST).bounded(META_LIMIT).toString(Charsets.UTF_8))
            val cached=try {
                val data=store(c).openRead().bounded(ThreatBloom.SIZE)
                val meta=parse(requireNotNull(prefs(c).getString("sha:"+ThreatBloom.digest(data),null)))
                require(meta.version>=bundled.version && meta.version>=prefs(c).getLong("floor",0L))
                verified(meta,data)
            } catch(_:Exception){null}
            (cached ?: verified(bundled,c.assets.open(BINARY).bounded(ThreatBloom.SIZE)))
                .also { current=it; failed=false }
        }catch(_:Exception){failed=true;null}
    }
    private fun download(file:String,cap:Int):ByteArray {
        val conn=URL(BASE+file).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects=false
            conn.useCaches=false
            conn.connectTimeout=5000
            conn.readTimeout=8000
            check(conn.responseCode==200 && conn.contentLengthLong<=cap)
            return conn.inputStream.bounded(cap)
        }finally{conn.disconnect()}
    }
    private fun install(c:Context,meta:Meta,bytes:ByteArray,allowed:()->Boolean) {
        val next=verified(meta,bytes)
        val output=store(c)
        val stream=output.startWrite()
        try {
            stream.write(bytes)
            stream.fd.sync()
            check(allowed())
            // Persist the verified digest record first. Old record remains valid if interrupted
            // before rename; a partially staged file never becomes a lookup source.
            check(prefs(c).edit().putString("sha:"+meta.sha,meta.json).commit())
            check(allowed())
            output.finishWrite(stream)
        } catch(e:Exception){output.failWrite(stream);throw e}
        check(ThreatBloom.digest(output.openRead().bounded(ThreatBloom.SIZE))==meta.sha)
        current=next
        val preferences=prefs(c)
        val edit=preferences.edit().putLong("floor",meta.version)
        preferences.all.keys.filter { it.startsWith("sha:") && it!="sha:"+meta.sha }.forEach { edit.remove(it) }
        edit.apply()
    }
    internal fun refresh(c:Context,allowed:()->Boolean) {
        if(!refreshing.compareAndSet(false,true))return
        try {
            val old=snapshot(c) ?: return
            if(!allowed() || !Bulletins.network(c))return
            hint=" • Đang kiểm tra…"
            notifyUi()
            val meta=parse(download(MANIFEST,META_LIMIT).toString(Charsets.UTF_8))
            if(meta.sha==old.meta.sha){
                require(meta.version>=old.meta.version)
                hint=" • Đã có bản mới nhất"
                return
            }
            require(ThreatBloom.canInstall(meta.version,old.meta.version,prefs(c).getLong("floor",0L),
                Instant.now().epochSecond))
            check(allowed())
            install(c,meta,download(BINARY,ThreatBloom.SIZE),allowed)
            hint=" • Cập nhật thành công"
        }catch(_:Exception){hint=" • Chưa thể cập nhật"}
        finally{refreshing.set(false);notifyUi()}
    }
    fun sync(c:Context) {
        val app=c.applicationContext
        if(refreshing.get())return
        executor.execute { refresh(app){true} }
    }
    fun periodic(c:Context,on:Boolean) {
        val app=c.applicationContext
        prefs(app).edit().putBoolean("periodic",on).apply()
        val manager=WorkManager.getInstance(app)
        if(!on)manager.cancelUniqueWork(JOB)
        else {
            val constraints=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true).build()
            val request=PeriodicWorkRequest.Builder(ThreatSyncWorker::class.java,12,TimeUnit.HOURS)
                .setConstraints(constraints).build()
            manager.enqueueUniquePeriodicWork(JOB,ExistingPeriodicWorkPolicy.KEEP,request)
        }
        notifyUi()
    }
}

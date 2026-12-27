package com.uth.smsguard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.lang.ref.WeakReference
import java.net.URI
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/** Use the publisher's own media only. No external image service or tracking requests. */
internal object NewsPhoto {
    private val meta = Regex("""(?i)<meta\s+[^>]{1,4096}>""")
    private val attr = Regex("""(?i)\s(property|name|content)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val origin = URI(ORIGIN)
    private val allowed = setOf("www.bocongan.gov.vn","bocongan.gov.vn")
    fun extract(html:String):String? {
        for (tag in meta.findAll(html.take(262144))) {
            val attrs = attr.findAll(tag.value).associate {
                it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] }
            }
            if (!(attrs["property"] ?: attrs["name"]).equals("og:image",true)) continue
            val url = attrs["content"]?.replace("&amp;","&") ?: continue
            val uri = runCatching { origin.resolve(url) }.getOrNull() ?: continue
            if (uri.scheme=="https" && uri.host in allowed && uri.userInfo==null &&
                uri.port == -1 && uri.path.startsWith("/media/") && uri.normalize()==uri &&
                uri.rawPath==uri.path && uri.fragment==null) return uri.toASCIIString()
        }
        return null
    }
}

private object Covers {
    private val pool=ThreadPoolExecutor(2,2,20,TimeUnit.SECONDS,ArrayBlockingQueue(24),
        ThreadPoolExecutor.DiscardPolicy()).apply { allowCoreThreadTimeOut(true) }
    private val memory=object:LruCache<String,Bitmap>(4096) {
        override fun sizeOf(key:String,value:Bitmap)=value.byteCount/1024+1
    }
    private val locks=Array(8){Any()}
    private fun fetch(url:String,limit:Int,image:Boolean,allowed:()->Boolean):ByteArray {
        check(allowed())
        val conn=URI(url).toURL().openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects=false
            conn.connectTimeout=4500
            conn.readTimeout=5000
            conn.useCaches=false
            check(conn.responseCode==200 && conn.contentLengthLong<=limit)
            val mime=conn.contentType.orEmpty().substringBefore(';').trim().lowercase()
            check(if(image) mime in setOf("image/jpeg","image/png","image/webp") else mime=="text/html")
            return conn.inputStream.use { input ->
                val result=java.io.ByteArrayOutputStream()
                val chunk=ByteArray(8192)
                while(true){
                    val n=input.read(chunk)
                    if(n<0)break
                    check(result.size()+n<=limit && allowed())
                    result.write(chunk,0,n)
                }
                result.toByteArray()
            }
        } finally { conn.disconnect() }
    }
    private fun decode(bytes:ByteArray):Bitmap {
        val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true;inSampleSize=1}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)
        require(opt.outWidth in 64..10000 && opt.outHeight in 48..10000)
        while(maxOf(opt.outWidth,opt.outHeight)/opt.inSampleSize>1024) opt.inSampleSize*=2
        opt.inJustDecodeBounds=false
        return requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt))
    }
    fun bind(view:ImageView,path:String){
        if(!articlePath.matches(path))return
        val app=view.context.applicationContext
        val ref=WeakReference(view)
        val handler=android.os.Handler(android.os.Looper.getMainLooper())
        memory.get(path)?.let {
            view.showPhoto(it)
            return
        }
        val epoch=Bulletins.photoEpoch()
        pool.execute {
            val bitmap=try {
                synchronized(locks[path.hashCode() and 7]){
                    memory.get(path) ?: run {
                        val dir=File(app.cacheDir,"bca-covers")
                        val key=java.security.MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
                        val file=File(dir,android.util.Base64.encodeToString(key,android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE))
                        val allowed={Bulletins.photosAllowed(app,epoch)}
                        val cached=if(file.length() in 1..3145728)
                            runCatching{ decode(file.readBytes()) }.getOrNull() else null
                        val cover = cached ?: run {
                            if(!allowed() || !Bulletins.network(app))return@execute
                            val html=fetch(ORIGIN+path,1500000,false,allowed).toString(Charsets.UTF_8)
                            val source=NewsPhoto.extract(html) ?: return@execute
                            val data=fetch(source,3145728,true,allowed)
                            val decoded=decode(data)
                            if(!allowed())return@execute
                            runCatching {
                                dir.mkdirs()
                                val tmp=File.createTempFile("photo",".tmp",dir)
                                try { tmp.writeBytes(data); tmp.renameTo(file) } finally { tmp.delete() }
                                dir.listFiles()?.filterNot{it.name.endsWith(".tmp")}
                                    ?.sortedByDescending{it.lastModified()}?.drop(20)?.forEach{it.delete()}
                            }
                            decoded
                        }
                        memory.put(path,cover)
                        cover
                    }
                }
            } catch(_:Exception){return@execute}
            handler.post {
                ref.get()?.takeIf { it.isAttachedToWindow }?.apply {
                    showPhoto(bitmap)
                    revealResult()
                }
            }
        }
    }
}

private fun ImageView.showPhoto(bitmap:Bitmap) {
    setImageBitmap(bitmap)
    if(bitmap.height > bitmap.width) anchorPoster() else scaleType=ImageView.ScaleType.CENTER_CROP
    contentDescription="Ảnh từ bài gốc · Bộ Công an"
}

/** Keep the title of a tall editorial poster in frame, without resizing the card. */
private fun ImageView.anchorPoster() {
    scaleType=ImageView.ScaleType.MATRIX
    fun fit() {
        val poster=drawable ?: return
        if(width<=0 || height<=0 || poster.intrinsicWidth<=0 || poster.intrinsicHeight<=0)return
        val scale=maxOf(width.toFloat()/poster.intrinsicWidth,height.toFloat()/poster.intrinsicHeight)
        imageMatrix=android.graphics.Matrix().apply {
            setScale(scale,scale)
            postTranslate((width-poster.intrinsicWidth*scale)/2f,0f)
        }
    }
    if(isLaidOut)fit()
    addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> fit() }
}

internal fun storyArt(context:Context,article:Article)=ImageView(context).apply {
    background=GradientDrawable().apply {
        setColor(0xff0f294a.toInt())
        cornerRadius=8f*resources.displayMetrics.density
    }
    clipToOutline=true
    if(!BuildConfig.BUNDLED_NEWS){
        setImageResource(R.drawable.uth_brand)
        scaleType=ImageView.ScaleType.FIT_CENTER
        contentDescription="AntiScam UTH"
        post { if(isAttachedToWindow) Covers.bind(this,article.path) }
    } else if(article.path==BCA_DEFAULT_PATH){
        setImageResource(R.drawable.bca_scenarios)
        anchorPoster()
        contentDescription="Minh họa: 25 kịch bản lừa đảo · Ảnh gốc Bộ Công an"
    } else {
        setImageResource(R.drawable.bca_masthead)
        scaleType=ImageView.ScaleType.FIT_CENTER
        contentDescription="Nguồn: Cổng thông tin Bộ Công an"
        post { if(isAttachedToWindow) Covers.bind(this,article.path) }
    }
}

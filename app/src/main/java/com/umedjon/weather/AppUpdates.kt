package com.umedjon.weather

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class UpdateState(
    val spec:UpdateSpec?=null,val checking:Boolean=false,val downloading:Boolean=false,
    val verifying:Boolean=false,val percent:Int=0,val ready:Boolean=false,val message:Int?=null
)

/** Independent of the weather API budget. DownloadManager owns the background transfer. */
class AppUpdates(
    private val context:Context,
    private val client:OkHttpClient=OkHttpClient.Builder().connectTimeout(12,TimeUnit.SECONDS)
        .readTimeout(15,TimeUnit.SECONDS).callTimeout(30,TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).build()
) {
    val state=MutableStateFlow(UpdateState())
    private val prefs=context.getSharedPreferences("application_updates_v1",Context.MODE_PRIVATE)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val checkLock=Mutex()
    private val recovery=Mutex()
    private val downloads=context.getSystemService(DownloadManager::class.java)
    private var monitor:Job?=null
    private var validation:Job?=null
    private var visible=false
    private var initialized=false
    @Volatile private var generation=0L
    private val transferGate=Any()
    private var lastCheckElapsed=0L
    private val receiver=object:BroadcastReceiver() {
        override fun onReceive(c:Context,intent:Intent) {
            if(intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,-1)==downloadId())
                scope.launch { runCatching { poll() } }
        }
    }
    private val readyFile get()=File(context.filesDir,"updates/verified.apk")
    private val partial get()=File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),"weather-update.part")
    private fun downloadId()=prefs.getLong("download_id",-1)
    private fun activeSpec()=runCatching { UpdatePolicy.parse(prefs.getString("active_spec","")!!) }.getOrNull()

    init {
        ContextCompat.registerReceiver(context,receiver,IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED)
    }

    fun visible(value:Boolean) {
        visible=value
        monitor?.cancel()
        if(value)monitor=scope.launch {
            restore()
            if(Settings(context).bool("updates_auto",true))check(false)
            while(isActive&&visible) {
                try { poll() } catch(_:Exception) {
                    state.value=state.value.copy(message=R.string.update_download_error)
                }
                delay(if(state.value.downloading)1000 else 10_000)
            }
        }
    }

    private suspend fun restore()=recovery.withLock {
        if(initialized)return@withLock
        withContext(Dispatchers.IO) {
            val active=activeSpec()
            val cached=runCatching { UpdatePolicy.parse(prefs.getString("cached_spec","")!!) }.getOrNull()
            val spec=listOfNotNull(active,cached).maxByOrNull { it.code }
            if(spec!=null)state.value=state.value.copy(spec=spec,
                ready=active?.hash==spec.hash&&prefs.getBoolean("ready",false)&&readyFile.isFile,
                downloading=active!=null&&downloadId()!=-1L)
            else {
                if(downloadId()!=-1L)downloads.remove(downloadId())
                partial.delete();readyFile.delete();prefs.edit().remove("active_spec").remove("download_id").putBoolean("ready",false).apply()
            }
        }
        initialized=true
    }

    fun checkNow() { scope.launch { restore();check(true) } }

    internal suspend fun check(manual:Boolean) {
        if(state.value.downloading||state.value.verifying||!checkLock.tryLock())return
        try {
            val wall=System.currentTimeMillis()
            val elapsed=SystemClock.elapsedRealtime()
            val last=prefs.getLong("last_check",0)
            val gap=if(prefs.getBoolean("last_failed",false))UpdatePolicy.FAILURE_TTL else UpdatePolicy.CHECK_TTL
            if(!manual&&(lastCheckElapsed>0&&elapsed-lastCheckElapsed<gap||
                Policy.fresh(last,wall,gap)))return
            val serverWait=prefs.getLong("retry_after",0)
            if(serverWait>wall) {
                if(manual)state.value=state.value.copy(message=R.string.update_server_pause)
                return
            }
            state.value=state.value.copy(checking=true,message=null)
            val result=withContext(Dispatchers.IO) {
                val channel=metadata()
                if(channel==null)null else UpdatePolicy.parse(channel)?.also { spec ->
                    val release=JSONObject(text("https://api.github.com/repos/${UpdatePolicy.REPO}/releases/${spec.releaseId}")
                        ?:throw UpdateFailure(R.string.update_invalid))
                    if(release.optBoolean("draft",true)||release.optBoolean("prerelease",true)||
                        release.optString("tag_name")!=spec.tag||release.isNull("published_at"))
                        throw UpdateFailure(R.string.update_invalid)
                    val assets=release.getJSONArray("assets")
                    val apk=(0 until assets.length()).map { assets.getJSONObject(it) }
                        .singleOrNull { it.optString("browser_download_url")==spec.url }
                        ?:throw UpdateFailure(R.string.update_invalid)
                    if(apk.getLong("size")!=spec.size||apk.optString("state")!="uploaded")
                        throw UpdateFailure(R.string.update_invalid)
                }
            }
            val previous=state.value
            val same=result!=null&&result.hash==previous.spec?.hash
            state.value=UpdateState(spec=result,checking=false,ready=same&&previous.ready,
                message=if(manual&&result==null)R.string.update_latest else null)
            lastCheckElapsed=SystemClock.elapsedRealtime()
            prefs.edit().putLong("last_check",wall).putBoolean("last_failed",false)
                .putString("cached_spec",result?.json()?.toString()).apply()
            if(!same&&previous.ready)withContext(Dispatchers.IO) { readyFile.delete();prefs.edit().putBoolean("ready",false).apply() }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            state.value=state.value.copy(checking=false,message=if(manual)
                (e as? UpdateFailure)?.messageId?:R.string.update_check_error else null)
            lastCheckElapsed=SystemClock.elapsedRealtime()
            prefs.edit().putLong("last_check",System.currentTimeMillis()).putBoolean("last_failed",true).apply()
        } finally {
            state.value=state.value.copy(checking=false)
            checkLock.unlock()
        }
    }

    private fun metadata():String? {
        return try { text(UpdatePolicy.CHANNEL) }
        catch(e:java.io.IOException) {
            if(e is UpdateFailure&&e.messageId==R.string.update_server_pause)throw e
            val response=text(UpdatePolicy.CHANNEL_API)?:return null
            val encoded=JSONObject(response).getString("content")
            String(android.util.Base64.decode(encoded,android.util.Base64.DEFAULT),Charsets.UTF_8)
        }
    }

    private fun text(address:String):String? {
        var url=address.toHttpUrl()
        repeat(6) {
            if(!UpdatePolicy.allowedTransport(url.toString()))throw UpdateFailure(R.string.update_invalid)
            val request=Request.Builder().url(url).header("User-Agent","Weather-UMEDJON-Updater")
                .header("Accept","application/vnd.github+json").build()
            client.newCall(request).execute().use { r ->
                if(r.code==404)return null
                if(r.code==429||r.code==403&&r.header("X-RateLimit-Remaining")=="0") {
                    val retry=Policy.retryAfter(r.header("Retry-After"),System.currentTimeMillis())
                    prefs.edit().putLong("retry_after",retry).apply()
                    throw UpdateFailure(R.string.update_server_pause)
                }
                if(r.code in listOf(301,302,303,307,308)) {
                    url=url.resolve(r.header("Location")?:throw UpdateFailure(R.string.update_invalid))
                        ?:throw UpdateFailure(R.string.update_invalid)
                } else {
                    if(!r.isSuccessful)throw UpdateFailure(R.string.update_check_error)
                    val body=r.body?:throw UpdateFailure(R.string.update_invalid)
                    body.byteStream().use { input ->
                        val data=input.readBytesLimited(150_000)
                        return data.toString(Charsets.UTF_8)
                    }
                }
            }
        }
        throw UpdateFailure(R.string.update_invalid)
    }

    fun defer(spec:UpdateSpec) { prefs.edit().putLong("deferred_code",spec.code).putLong("deferred_at",System.currentTimeMillis()).apply() }
    fun shouldOffer(spec:UpdateSpec):Boolean =
        prefs.getLong("deferred_code",0)!=spec.code||
            !Policy.fresh(prefs.getLong("deferred_at",0),System.currentTimeMillis(),Policy.DAY)

    fun download() {
        val spec=state.value.spec?:return
        if(state.value.downloading||state.value.verifying||state.value.checking)return
        val attempt=++generation
        state.value=state.value.copy(downloading=true,ready=false,message=null,percent=0)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { synchronized(transferGate) {
                    if(attempt!=generation)return@synchronized
                    if(downloadId()!=-1L)downloads.remove(downloadId())
                    partial.parentFile?.mkdirs();partial.delete()
                    val request=DownloadManager.Request(Uri.parse(spec.url))
                        .setTitle(context.getString(R.string.update_download_title,spec.version))
                        .setDescription(context.getString(R.string.update_download_notice))
                        .setMimeType("application/octet-stream").setAllowedOverRoaming(false)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                        .setDestinationUri(Uri.fromFile(partial))
                    val id=downloads.enqueue(request)
                    prefs.edit().putString("active_spec",spec.json().toString()).putLong("download_id",id)
                        .putBoolean("ready",false).commit()
                } }
                if(attempt==generation)poll()
            } catch(_:Exception) {
                if(attempt==generation)state.value=state.value.copy(downloading=false,message=R.string.update_download_error)
            }
        }
    }

    private suspend fun poll() {
        val id=downloadId()
        if(id==-1L||validation?.isActive==true)return
        val row=withContext(Dispatchers.IO) {
            downloads.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if(!c.moveToFirst())null else Triple(
                    c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)))
            }
        }
        if(row==null)return failDownload(R.string.update_download_error)
        when(row.first) {
            DownloadManager.STATUS_SUCCESSFUL->{
                val spec=activeSpec()?:return failDownload(R.string.update_invalid)
                validate(spec,id)
            }
            DownloadManager.STATUS_FAILED->failDownload(R.string.update_download_error)
            else->state.value=state.value.copy(downloading=true,
                percent=if(row.third>0)((row.second*100/row.third).toInt()).coerceIn(0,99) else 0)
        }
    }

    private fun validate(spec:UpdateSpec,id:Long) {
        val attempt=generation
        state.value=state.value.copy(downloading=false,verifying=true)
        validation=scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    UpdateVerifier(context).verify(partial,spec)
                    currentCoroutineContext().ensureActive()
                    if(attempt!=generation)return@withContext
                    readyFile.parentFile?.mkdirs()
                    val stage=File(readyFile.parentFile,"verified.tmp")
                    partial.inputStream().use { input ->stage.outputStream().use(input::copyTo) }
                    currentCoroutineContext().ensureActive()
                    synchronized(transferGate) {
                        if(attempt!=generation) { stage.delete();return@synchronized }
                        kotlin.check(stage.renameTo(readyFile))
                        prefs.edit().putBoolean("ready",true).remove("download_id").commit()
                        downloads.remove(id)
                    }
                }
                if(attempt==generation) {
                    state.value=UpdateState(spec=spec,ready=true,message=R.string.update_ready)
                    if(!visible)notifyReady(spec)
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { if(attempt==generation)failDownload((e as? UpdateFailure)?.messageId?:R.string.update_integrity) }
        }
    }

    private fun notifyReady(spec:UpdateSpec) {
        if(android.os.Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(context,
            android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return
        val manager=context.getSystemService(android.app.NotificationManager::class.java)
        if(android.os.Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(android.app.NotificationChannel(
            "application-updates-v1",context.getString(R.string.app_updates),android.app.NotificationManager.IMPORTANCE_LOW))
        val intent=Intent(context,MainActivity::class.java).putExtra("open_updates",true)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending=android.app.PendingIntent.getActivity(context,107,intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val notice=androidx.core.app.NotificationCompat.Builder(context,"application-updates-v1")
            .setSmallIcon(R.drawable.ic_weather).setContentTitle(context.getString(R.string.update_download_title,spec.version))
            .setContentText(context.getString(R.string.update_ready)).setContentIntent(pending).setAutoCancel(true)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(context.getString(R.string.update_ready))).build()
        runCatching { manager.notify(107,notice) }
    }

    private fun failDownload(reason:Int) = synchronized(transferGate) {
        val id=downloadId()
        if(id!=-1L)downloads.remove(id)
        prefs.edit().remove("download_id").putBoolean("ready",false).apply()
        partial.delete()
        state.value=state.value.copy(downloading=false,verifying=false,ready=false,message=reason)
    }

    fun cancel() {
        generation++
        validation?.cancel()
        failDownload(R.string.update_cancelled)
    }

    suspend fun installFile():File=withContext(Dispatchers.IO) {
        val spec=state.value.spec?:throw UpdateFailure(R.string.update_invalid)
        try {
            UpdateVerifier(context).verify(readyFile,spec)
            readyFile
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            readyFile.delete()
            prefs.edit().putBoolean("ready",false).apply()
            state.value=state.value.copy(ready=false,message=R.string.update_integrity)
            throw UpdateFailure(R.string.update_integrity)
        }
    }
}

private fun java.io.InputStream.readBytesLimited(limit:Int):ByteArray {
    val result=java.io.ByteArrayOutputStream()
    val buffer=ByteArray(8192)
    while(true) {
        val count=read(buffer)
        if(count<0)return result.toByteArray()
        if(result.size()+count>limit)throw UpdateFailure(R.string.update_invalid)
        result.write(buffer,0,count)
    }
}

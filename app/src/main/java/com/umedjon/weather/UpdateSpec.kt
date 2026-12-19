package com.umedjon.weather

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.android.apksig.ApkVerifier
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class UpdateFailure(val messageId:Int):IOException()

data class UpdateSpec(
    val code:Long,val version:String,val size:Long,val hash:String,val url:String,
    val minSdk:Int,val notes:String,val tag:String,val releaseId:Long
) {
    fun json()=JSONObject().put("schemaVersion",1).put("applicationId",UpdatePolicy.PACKAGE)
        .put("versionCode",code).put("versionName",version).put("sizeBytes",size).put("sha256",hash)
        .put("apkUrl",url).put("minSdk",minSdk).put("releaseNotes",notes).put("tagName",tag)
        .put("releaseId",releaseId).put("signingCertificateSha256",UpdatePolicy.CERT)
        .put("ready",true).put("publishedAt","verified").put("draft",false).put("prerelease",false)
}

object UpdatePolicy {
    const val PACKAGE="com.umedjon.weather"
    const val REPO="UMEDJON12/weather-umedjon-updates"
    const val CERT="f396b2bfc8e5dc74a03681a2abb8e1145d16b981bb97b80c095f8901d8d418d4"
    const val CHANNEL="https://raw.githubusercontent.com/$REPO/main/updates/stable.json"
    const val CHANNEL_API="https://api.github.com/repos/$REPO/contents/updates/stable.json?ref=main"
    const val CHECK_TTL=6*Policy.HOUR
    const val FAILURE_TTL=30*60_000L
    const val MAX_SIZE=80*1024*1024L

    fun parse(text:String,installed:Long=BuildConfig.VERSION_CODE.toLong(),sdk:Int=Build.VERSION.SDK_INT):UpdateSpec? {
        try {
            val j=JSONObject(text)
            if(j.optInt("schemaVersion")!=1)throw UpdateFailure(R.string.update_invalid)
            if(!j.optBoolean("ready"))return null
            if(j.optBoolean("draft",true)||j.optBoolean("prerelease",true)||j.optBoolean("testOnly",false))return null
            require(j.getString("applicationId")==PACKAGE&&j.getString("signingCertificateSha256")==CERT)
            val code=j.getLong("versionCode");val version=j.getString("versionName")
            val size=j.getLong("sizeBytes");val hash=j.getString("sha256")
            val min=j.getInt("minSdk");val tag=j.getString("tagName")
            val url=j.getString("apkUrl");val notes=j.getString("releaseNotes")
            val release=j.getLong("releaseId")
            require(code>0&&min>=24&&size in 1..MAX_SIZE&&release>0)
            require(version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+"))&&tag=="v$version")
            require(hash.matches(Regex("[a-f0-9]{64}"))&&notes.length<=8000&&j.getString("publishedAt").isNotBlank())
            val u=URI(url)
            val prefix="https://github.com/$REPO/releases/download/$tag/"
            require(url.startsWith(prefix)&&url.removePrefix(prefix).matches(Regex("Weather-UMEDJON-v[0-9.]+\\.apk")))
            require(u.scheme=="https"&&u.host=="github.com"&&u.userInfo==null&&u.query==null&&u.fragment==null&&u.port==-1)
            if(code<=installed||min>sdk)return null
            return UpdateSpec(code,version,size,hash,url,min,notes,tag,release)
        } catch(e:UpdateFailure) { throw e }
        catch(_:Exception) { throw UpdateFailure(R.string.update_invalid) }
    }

    fun allowedTransport(address:String):Boolean=runCatching {
        val u=URI(address)
        u.scheme=="https"&&u.userInfo==null&&u.fragment==null&&(u.port==-1||u.port==443)&&
            u.host in setOf("github.com","raw.githubusercontent.com","api.github.com",
                "release-assets.githubusercontent.com","objects.githubusercontent.com","github-releases.githubusercontent.com")
    }.getOrDefault(false)

    fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(Locale.ROOT,it.toInt() and 255) }
}

class UpdateVerifier(private val context:Context) {
    suspend fun verify(file:File,spec:UpdateSpec) {
        if(!file.isFile||file.length()!=spec.size)throw UpdateFailure(R.string.update_integrity)
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer=ByteArray(64*1024)
            while(true) {
                currentCoroutineContext().ensureActive()
                val count=input.read(buffer)
                if(count<0)break
                digest.update(buffer,0,count)
            }
        }
        val hash=digest.digest().joinToString("") { "%02x".format(Locale.ROOT,it.toInt() and 255) }
        if(hash!=spec.hash)throw UpdateFailure(R.string.update_integrity)
        try {
            ZipFile(file).use {
                require(it.getEntry("AndroidManifest.xml")!=null&&it.getEntry("classes.dex")!=null)
            }
            val result=ApkVerifier.Builder(file).setMinCheckedPlatformVersion(spec.minSdk)
                .setMaxCheckedPlatformVersion(Build.VERSION.SDK_INT).build().verify()
            require(result.isVerified&&result.signerCertificates.size==1)
            val signer=UpdatePolicy.hash(result.signerCertificates.single().encoded)
            require(signer==UpdatePolicy.CERT)
            val flags=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val pm=context.packageManager
            @Suppress("DEPRECATION")
            val installed=pm.getPackageInfo(context.packageName,flags)
            @Suppress("DEPRECATION")
            val certificates=if(Build.VERSION.SDK_INT>=28)installed.signingInfo?.apkContentsSigners else installed.signatures
            require(certificates?.size==1&&UpdatePolicy.hash(certificates[0].toByteArray())==signer)
            @Suppress("DEPRECATION")
            val info=pm.getPackageArchiveInfo(file.absolutePath,0)?:error("Invalid archive")
            @Suppress("DEPRECATION")
            val code=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong()
            @Suppress("DEPRECATION")
            val installedCode=if(Build.VERSION.SDK_INT>=28)installed.longVersionCode else installed.versionCode.toLong()
            require(info.packageName==UpdatePolicy.PACKAGE&&code==spec.code&&code>installedCode)
            require(info.versionName==spec.version&&info.applicationInfo?.minSdkVersion==spec.minSdk)
            val appFlags=info.applicationInfo?.flags?:error("Application missing")
            require(appFlags and (ApplicationInfo.FLAG_DEBUGGABLE or 0x100)==0)
        } catch(_:Exception) { throw UpdateFailure(R.string.update_integrity) }
        currentCoroutineContext().ensureActive()
    }
}

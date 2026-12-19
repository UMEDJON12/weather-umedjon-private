package com.umedjon.weather

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Build
import android.content.Context
import com.android.apksig.ApkVerifier
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36])
class Updates107Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    private fun metadata()=UpdateSpec(10,"1.0.9",5000,"a".repeat(64),
        "https://github.com/${UpdatePolicy.REPO}/releases/download/v1.0.9/Weather-UMEDJON-v1.0.9.apk",
        24,"Изменения","v1.0.9",123).json()
    private fun release(draft:Boolean=false,preview:Boolean=false)=JSONObject()
        .put("draft",draft).put("prerelease",preview).put("tag_name","v1.0.9").put("published_at","2026-11-06T12:00:00Z")
        .put("assets",JSONArray().put(JSONObject().put("browser_download_url",metadata().getString("apkUrl"))
            .put("size",5000).put("state","uploaded")))
    private fun appUpdates(server:MockWebServer):AppUpdates {
        val client=OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build())
        }.build()
        return AppUpdates(app,client)
    }

    @Test fun metadataRejectsDraftPreviewDowngradeForeignAppAndUntrustedUrl() {
        val valid=metadata()
        assertEquals(10L,UpdatePolicy.parse(valid.toString())!!.code)
        assertNull(UpdatePolicy.parse(valid.toString(),installed=10))
        assertNull(UpdatePolicy.parse(metadata().put("ready",false).toString()))
        assertNull(UpdatePolicy.parse(metadata().put("draft",true).toString()))
        assertNull(UpdatePolicy.parse(metadata().put("prerelease",true).toString()))
        assertNull(UpdatePolicy.parse(metadata().put("testOnly",true).toString()))
        assertNull(UpdatePolicy.parse(metadata().put("minSdk",37).toString()))
        for(change in listOf("applicationId" to "bad.package","sha256" to "0","signingCertificateSha256" to "b".repeat(64),
            "apkUrl" to "https://evil.example/bad.apk","tagName" to "v0.0.1")) {
            try { UpdatePolicy.parse(metadata().put(change.first,change.second).toString());fail(change.first) }
            catch(_:UpdateFailure) {}
        }
        assertFalse(UpdatePolicy.allowedTransport("http://github.com/"))
        assertFalse(UpdatePolicy.allowedTransport("https://github.com.evil.example/"))
        assertFalse(UpdatePolicy.allowedTransport("https://user@github.com/"))
    }

    @Test fun onlyPublishedReleaseIsOfferedAndNetworkErrorDiffersFromNoUpdate() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            val updates=appUpdates(server)
            updates.check(true)
            assertEquals(R.string.update_latest,updates.state.value.message)
            server.enqueue(MockResponse().setBody(metadata().toString()))
            server.enqueue(MockResponse().setBody(release().toString()))
            updates.check(true)
            assertEquals(10L,updates.state.value.spec!!.code)
            assertNull(updates.state.value.message)
            server.enqueue(MockResponse().setBody(metadata().toString()))
            server.enqueue(MockResponse().setBody(release(draft=true).toString()))
            updates.check(true)
            assertEquals(R.string.update_invalid,updates.state.value.message)
            server.enqueue(MockResponse().setBody(metadata().toString()))
            server.enqueue(MockResponse().setBody(release(preview=true).toString()))
            updates.check(true)
            assertEquals(R.string.update_invalid,updates.state.value.message)
        }
        val client=OkHttpClient.Builder().addInterceptor { throw IOException("Offline test") }.build()
        val offline=AppUpdates(app,client)
        offline.check(true)
        assertEquals(R.string.update_check_error,offline.state.value.message)
    }

    @Test fun rateLimitIsNotRetriedAndAutomaticCheckUsesCache() = runBlocking {
        MockWebServer().use { server ->
            val updates=appUpdates(server)
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After","120"))
            updates.check(true)
            assertEquals(R.string.update_server_pause,updates.state.value.message)
            updates.check(true)
            assertEquals(1,server.requestCount)
        }
        app.getSharedPreferences("application_updates_v1",Context.MODE_PRIVATE).edit().clear().commit()
        MockWebServer().use { server ->
            val updates=appUpdates(server)
            server.enqueue(MockResponse().setBody(metadata().toString()))
            server.enqueue(MockResponse().setBody(release().toString()))
            updates.check(true)
            updates.check(false)
            assertEquals(2,server.requestCount)
            val spec=updates.state.value.spec!!
            assertTrue(updates.shouldOffer(spec))
            updates.defer(spec)
            assertFalse(updates.shouldOffer(spec))
            assertEquals(10L,UpdatePolicy.parse(app.getSharedPreferences("application_updates_v1",0)
                .getString("cached_spec",null)!!)!!.code)
        }
    }

    @Test fun truncatedAndTamperedApkFailBeforeInstallation() = runBlocking {
        val file=File(app.cacheDir,"broken.apk")
        val spec=UpdatePolicy.parse(metadata().toString())!!
        file.writeBytes(ByteArray(100))
        try { UpdateVerifier(app).verify(file,spec);fail("Truncated APK accepted") }
        catch(e:UpdateFailure) { assertEquals(R.string.update_integrity,e.messageId) }
        file.writeBytes(ByteArray(5000))
        try { UpdateVerifier(app).verify(file,spec);fail("Wrong hash accepted") }
        catch(e:UpdateFailure) { assertEquals(R.string.update_integrity,e.messageId) }
        val matchingHash=spec.copy(hash=UpdatePolicy.hash(file.readBytes()))
        try { UpdateVerifier(app).verify(file,matchingHash);fail("Non-APK accepted") }
        catch(e:UpdateFailure) { assertEquals(R.string.update_integrity,e.messageId) }
    }

    @Test fun corruptedDeferredFileBecomesDownloadableAgain() = runBlocking {
        MockWebServer().use { server->
            val updater=appUpdates(server)
            val spec=UpdatePolicy.parse(metadata().toString())!!
            val file=File(app.filesDir,"updates/verified.apk")
            file.parentFile!!.mkdirs();file.writeBytes(ByteArray(5000))
            updater.state.value=UpdateState(spec=spec,ready=true)
            try { updater.installFile();fail("Corrupt file installed") }
            catch(_:UpdateFailure) {}
            assertFalse(updater.state.value.ready)
            assertEquals(R.string.update_integrity,updater.state.value.message)
            assertFalse(file.exists())
        }
    }

    @Test @Config(sdk=[24]) fun originalCertificateAndValidApkPassButWrongVersionFails() = runBlocking {
        val apk=File(app.cacheDir,"baseline.apk")
        javaClass.getResourceAsStream("/apk/weather-1.0.6.apk")!!.use { input->
            apk.outputStream().use(input::copyTo)
        }
        val result=ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(24).build().verify()
        assertTrue(result.isVerified)
        val cert=result.signerCertificates.single().encoded
        assertEquals(UpdatePolicy.CERT,UpdatePolicy.hash(cert))
        val installed=PackageInfo().apply {
            packageName=app.packageName
            @Suppress("DEPRECATION")
            versionCode=6
            @Suppress("DEPRECATION")
            signatures=arrayOf(Signature(cert))
        }
        shadowOf(app.packageManager).installPackage(installed)
        val spec=UpdateSpec(7,"1.0.6",apk.length(),UpdatePolicy.hash(apk.readBytes()),
            "https://github.com/${UpdatePolicy.REPO}/releases/download/v1.0.6/Weather-UMEDJON-v1.0.6.apk",
            24,"","v1.0.6",1)
        UpdateVerifier(app).verify(apk,spec)
        try { UpdateVerifier(app).verify(apk,spec.copy(code=9));fail("Wrong version accepted") }
        catch(_:UpdateFailure) {}
        installed.versionCode=8
        shadowOf(app.packageManager).installPackage(installed)
        try { UpdateVerifier(app).verify(apk,spec);fail("Downgrade accepted") }
        catch(_:UpdateFailure) {}
    }
}

package com.umedjon.weather

import android.content.ContentValues
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36],qualifiers="ru-w360dp-h800dp")
class Refresh105Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    private val place=Place("test:a","Первый город",38.51,68.77)
    private var now=Instant.parse("2026-11-04T12:00:00Z").toEpochMilli()
    private val usage get()=ApiUsage(app.store) { UsageSample(now,now,0) }
    private val raw get()=javaClass.getResource("/weather/live-short-102.json")!!.readText()

    @Before fun reset() {
        app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit()
        app.store.writableDatabase.delete("forecasts",null,null)
    }

    private fun http(online:()->Boolean={ true },client:OkHttpClient?=null):Http =
        if(client==null)Http(app.store,app.settings,online,{ now },{})
        else Http(app.store,app.settings,online,{ now },{},client)

    private fun repo(server:MockWebServer,transport:Http=http())=WeatherRepository(app.store,app.settings,
        object:WeatherProvider {
            override suspend fun get(p:Place,extended:Boolean,lane:RequestLane)=transport.json(server.url("/forecast")
                .newBuilder().addQueryParameter("latitude",p.lat.toString()).build(),310,lane)
        },{ now })

    @Test fun firstCityHourLaterAndConcurrentManualRefresh() = runBlocking {
        MockWebServer().use { server->
            repeat(3) { server.enqueue(MockResponse().setBody(raw)) }
            val repository=repo(server)
            assertTrue(repository.load(place).downloaded)
            assertEquals("Weather-UMEDJON/${BuildConfig.VERSION_NAME} (non-commercial Android app)",server.takeRequest().getHeader("User-Agent"))
            val held=repository.load(place,manual=true)
            assertNull(held.error)
            assertEquals(now+Policy.MANUAL_GAP,held.retryAt)
            assertEquals(1,server.requestCount)
            now+=3_600_000L
            val a=async { repository.load(place,manual=true) }
            val b=async { repository.load(place,manual=true) }
            val outcomes=listOf(a.await(),b.await())
            assertEquals(1,outcomes.count { it.downloaded })
            assertEquals(1,outcomes.count { it.retryAt!=null&&it.error==null })
            assertTrue(repository.load(place.copy(id="test:b",lat=39.0)).downloaded)
            assertEquals(3,server.requestCount)
            assertEquals(3,usage.stats().requests)
        }
    }

    @Test fun offlineIsFreeAndImmediatelyRecoverableForFirstCity() = runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setBody(raw))
            var connected=false
            val repository=repo(server,http({ connected }))
            val missing=repository.load(place)
            assertEquals(R.string.offline,missing.error)
            assertNull(missing.forecast)
            assertEquals(0,server.requestCount)
            assertEquals(0,usage.stats().requests)
            connected=true
            assertTrue(repository.load(place,manual=true).downloaded)
            assertEquals(1,usage.stats().requests)
        }
    }

    @Test fun actual429HonorsRetryAfterWithoutBlockingAnotherHost() = runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After","7200"))
            server.enqueue(MockResponse().setBody(raw))
            server.enqueue(MockResponse().setBody(raw))
            val transport=http()
            val repository=repo(server,transport)
            val deadline=now+7_200_000L
            assertEquals(R.string.rate_limit,repository.load(place).also { assertEquals(deadline,it.retryAt) }.error)
            now+=3_600_000
            assertEquals(R.string.rate_limit,repository.load(place.copy(id="test:b",lat=39.0)).error)
            assertEquals(1,server.requestCount)
            assertEquals(1,usage.stats().requests)
            transport.json(server.url("/search").newBuilder().host("127.0.0.1").build(),100,RequestLane.GEO)
            assertEquals(2,server.requestCount)
            now=deadline
            assertTrue(repository.load(place,manual=true).downloaded)
            assertEquals(3,server.requestCount)
        }
    }

    @Test fun serverUnavailableRetryAfterIsNotRateLimit() = runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After","120"))
            server.enqueue(MockResponse().setBody(raw))
            val repository=repo(server)
            val first=repository.load(place)
            assertEquals(R.string.server_error,first.error)
            assertEquals(now+120_000L,first.retryAt)
            assertEquals(R.string.server_error,repository.load(place).error)
            assertEquals(1,server.requestCount)
            now+=120_000
            assertTrue(repository.load(place).downloaded)
        }
    }

    @Test fun staleCacheSurvivesTwoServerAttemptsAndShortPerPlaceWait() = runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setResponseCode(500))
            server.enqueue(MockResponse().setBody(raw))
            app.store.save(place,"short",Forecast.parse(raw,now-3*3600000))
            val repository=repo(server)
            val result=repository.load(place,manual=true)
            assertEquals(R.string.server_error,result.error)
            assertEquals(now-3*3600000,result.forecast!!.saved)
            assertEquals(R.string.refresh_wait,repository.load(place,manual=true).error)
            assertEquals(2,server.requestCount)
            now+=Policy.FAILURE_GAP
            assertTrue(repository.load(place,manual=true).downloaded)
            assertEquals(3,usage.stats().requests)
        }
    }

    @Test fun connectedTimeoutIsDistinctAndRetriesOnlyOnce() = runBlocking {
        MockWebServer().use { server->
            repeat(2) {
                server.enqueue(MockResponse().setBody(raw).setHeadersDelay(2,TimeUnit.SECONDS))
            }
            val client=OkHttpClient.Builder()
                .dns(object:okhttp3.Dns {
                    override fun lookup(hostname:String)=listOf(InetAddress.getByAddress(byteArrayOf(127,0,0,1)))
                })
                .readTimeout(300,TimeUnit.MILLISECONDS).callTimeout(900,TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false).build()
            val result=repo(server,http(client=client)).load(place)
            val diagnostics=app.filesDir.resolve("technical.log").takeIf { it.isFile }?.readLines()?.takeLast(4).orEmpty()
            assertEquals(diagnostics.joinToString("\n"),R.string.timeout,result.error)
            assertNull(result.forecast)
            assertEquals(2,usage.stats().requests)
        }
    }

    @Test fun exactCacheDoesNotMixNearbyPointsOrForecastKinds() {
        val b=place.copy(id="test:b",lat=place.lat+0.00001)
        assertEquals(place.key,b.key)
        app.store.writableDatabase.insertOrThrow("forecasts",null,ContentValues().apply {
            put("place_key",place.key);put("kind","short");put("body",raw);put("saved",now-5000)
        })
        assertNotNull(app.store.forecast(place,"short"))
        app.store.save(place,"short",Forecast.parse(raw,now))
        assertEquals(now,app.store.forecast(place,"short")!!.saved)
        assertNull(app.store.forecast(place,"long"))
        assertNull(app.store.forecast(b,"short"))
    }

    @Test fun signedZeroAndJamoatHaveReadableIndependentLabels() {
        val fmt=Presentation(app)
        assertEquals("0°C",fmt.temp(-0.49))
        assertEquals(fmt.temp(0.0,true),fmt.temp(-0.49,true))
        assertEquals("-1°C",fmt.temp(-0.5))
        app.settings.put("temp","f")
        assertEquals("0°F",fmt.temp((-0.49-32)/1.8))
        assertEquals(fmt.temp((0.0-32)/1.8,true),fmt.temp((-0.49-32)/1.8,true))
        val named=place.copy(country="TJ",region="02",district="Кушониён",jamoat="Заргар")
        assertTrue(fmt.locationHierarchy(named).contains("Джамоат Заргар"))
        assertTrue(fmt.locationHierarchy(named).any { it.contains("Кушониён") })
        assertFalse(fmt.locationHierarchy(named.copy(jamoat=named.name)).any { it.contains("Джамоат") })
        val area=named.copy(kind="ADM2",name="Кушониён",jamoat="")
        assertFalse(fmt.locationHierarchy(area).any { it.contains("Кушониён") })
        assertTrue(fmt.locationHierarchy(area).any { it.contains("Хатлон") })
    }

    @Test fun compactEmptyHomeRestoresSectionsAndKeepsRefreshView() {
        app.clock=Clock.fixed(Instant.ofEpochMilli(now),ZoneOffset.UTC)
        app.settings.put("auto",false)
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        val context=Intent(app,MainActivity::class.java).putExtra("place",place.json().toString())
        Robolectric.buildActivity(MainActivity::class.java,context).setup().use { controller->
            val activity=controller.get()
            val model=ViewModelProvider(activity)[WeatherModel::class.java]
            fun visible(v:View):Sequence<View> = sequence {
                if(v.visibility!=View.VISIBLE)return@sequence
                yield(v)
                if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(visible(v.getChildAt(i)))
            }
            fun idle() { repeat(35) { shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10) } }
            fun nodes()=visible(activity.findViewById(android.R.id.content)).toList()
            idle()
            assertTrue(nodes().none { it is HoursStrip || it is MetricCell })
            val refresh=nodes().single { it.contentDescription==activity.getString(R.string.refresh) }
            val before=model.state.value
            model.state.value=before.copy(shortStatus=RefreshStatus(error=R.string.local_api_pause))
            idle()
            val strings=nodes().filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue(activity.getString(R.string.no_weather) in strings)
            assertTrue(activity.getString(R.string.local_api_pause) in strings)
            assertFalse(strings.any { it.contains("подключитесь к интернету",ignoreCase=true) })
            model.state.value=before.copy(short=Forecast.parse(raw,now),shortStatus=RefreshStatus())
            idle()
            assertTrue(nodes().any { it is HoursStrip })
            assertTrue(nodes().any { it===refresh })
            assertFalse(nodes().filterIsInstance<TextView>().any { it.text==activity.getString(R.string.no_weather) })
        }
    }
}

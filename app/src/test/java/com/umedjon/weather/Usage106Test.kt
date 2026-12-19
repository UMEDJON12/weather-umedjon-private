package com.umedjon.weather

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.UnknownHostException
import java.time.Instant
import java.util.TimeZone
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36])
class Usage106Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    private val place=Place("test:106","Душанбе",38.56,68.77)
    private var wall=Instant.parse("2026-11-04T00:00:00Z").toEpochMilli()
    private var elapsed=10_000L
    private var boot=5
    private val sample={ UsageSample(wall,elapsed,boot) }
    private val usage by lazy { ApiUsage(app.store,sample) }
    private val short by lazy { fixture("short") }
    private val long by lazy { fixture("long") }

    private fun fixture(kind:String)=javaClass.getResource("/weather/live-$kind-102.json")!!.readText()
    private fun advance(ms:Long) { wall+=ms;elapsed+=ms }
    private fun http(online:()->Boolean={ true })=Http(app.store,app.settings,online,{ wall },{},usage=usage)
    private fun repository(server:MockWebServer,online:()->Boolean={ true })=WeatherRepository(
        app.store,app.settings,OpenMeteo(http(online),server.url("/v1/forecast")),{ wall },usage)

    @Test fun twoHourCycleFiveCitiesManualAndExtendedUseSharedCache() = runBlocking {
        MockWebServer().use { server ->
            val repo=repository(server)
            val widgetPlace=place.copy(id="widget",lat=39.0)
            val notificationPlace=place.copy(id="notification",lat=40.0)
            repeat(12) {
                server.enqueue(MockResponse().setBody(short))
                assertTrue(repo.load(place,background=true).downloaded)
                server.enqueue(MockResponse().setBody(short))
                assertTrue(repo.load(notificationPlace,background=true).downloaded)
                if(it%3==0)server.enqueue(MockResponse().setBody(short))
                assertEquals(it%3==0,repo.load(widgetPlace,background=true,widgetOnly=true).downloaded)
                advance(Policy.HOUR*2)
            }
            assertEquals(28,server.requestCount)
            repeat(3) {
                advance(30*60_000L)
                server.enqueue(MockResponse().setBody(short))
                assertTrue(repo.load(place,manual=true).downloaded)
                val fresh=repo.load(place,manual=true)
                assertNull(fresh.error)
                assertNotNull(fresh.retryAt)
            }
            repeat(5) { index ->
                advance(60_000)
                server.enqueue(MockResponse().setBody(short))
                assertTrue(repo.load(place.copy(id="test:$index",lat=35.0+index/10.0)).downloaded)
            }
            advance(60_000)
            server.enqueue(MockResponse().setBody(long))
            assertEquals(16,repo.load(place,extended=true).forecast!!.dayIndexes().size)
            assertFalse(repo.load(place,extended=true).downloaded)
            assertEquals(37,server.requestCount)
            val requests=(0 until 37).map { server.takeRequest(1,TimeUnit.SECONDS)!!.requestUrl!! }
            assertEquals(36,requests.count { it.queryParameter("forecast_days")=="7" })
            val extended=requests.last()
            assertEquals("16",extended.queryParameter("forecast_days"))
            assertNull(extended.queryParameter("current"))
            assertNotNull(extended.queryParameter("hourly"))
            assertEquals(9,usage.stats().requests)
            assertEquals(8*310+240,usage.stats().cost)
            assertEquals(4,usage.stats().hits)
            assertEquals(0,usage.stats().rejected)
            assertEquals(wall,usage.stats().lastSuccess)
        }
    }

    @Test fun backgroundAndOrdinaryRefreshLeaveSpaceForFirstForecastAndGeo() = runBlocking {
        MockWebServer().use { server ->
            val repo=repository(server)
            val routine=place.copy(id="routine",lat=44.0)
            app.store.save(routine,"short",Forecast.parse(short,wall-Policy.DAY))
            // Fill 24-hour windows without running into the separate burst window.
            repeat(29) {
                assertNull(usage.admit(RequestLane.BACKGROUND,310,dispatch=true))
                advance(15*60_000)
            }
            assertNotNull(usage.admit(RequestLane.BACKGROUND,310,dispatch=false))
            repeat(19) {
                assertNull(usage.admit(RequestLane.WEATHER,310,dispatch=true))
                advance(15*60_000)
            }
            val blocked=repo.load(routine,manual=true)
            assertEquals(R.string.local_api_pause,blocked.error)
            assertEquals(Instant.parse("2026-11-05T00:00:00Z").toEpochMilli(),blocked.retryAt)
            assertNotNull(blocked.forecast)
            assertEquals(0,server.requestCount)
            repeat(5) { index ->
                advance(60_000)
                server.enqueue(MockResponse().setBody(short))
                assertTrue(repo.load(place.copy(lat=40.0+index/10.0)).downloaded)
            }
            val exhausted=repo.load(place.copy(lat=45.0))
            assertEquals(R.string.local_api_pause,exhausted.error)
            assertNull(exhausted.forecast)
            assertNull(usage.admit(RequestLane.GEO,100,dispatch=true))
            assertEquals(54,usage.stats().requests)
            assertEquals(3,usage.stats().rejected)
            assertEquals(0,usage.stats().limited)
        }
    }

    @Test fun rollingWindowPersistsAcrossMidnightClockChangesAndReopen() {
        advance(Policy.DAY-30_000)
        val start=wall
        assertNull(usage.admit(RequestLane.WEATHER,310,true))
        assertNull(usage.admit(RequestLane.WEATHER,310,true))
        assertNull(usage.admit(RequestLane.WEATHER,310,true))
        assertEquals(start+60_000,usage.admit(RequestLane.WEATHER,310,false)?.retryAt)
        val timezone=TimeZone.getDefault()
        try {
            advance(30_000)
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Dushanbe"))
            assertEquals(0,usage.stats().requests)
            wall+=2*Policy.DAY
            val restored=ApiUsage(app.store,sample)
            assertEquals(wall+30_000,restored.admit(RequestLane.WEATHER,310,false)?.retryAt)
            boot++
            elapsed=1_000
            assertEquals(wall+29_000,restored.admit(RequestLane.WEATHER,310,false)?.retryAt)
            wall-=4*Policy.DAY
            advance(29_000)
            assertNull(restored.admit(RequestLane.WEATHER,310,true))
            assertEquals(1,restored.stats().requests)
        } finally { TimeZone.setDefault(timezone) }
    }

    @Test fun dnsAndOfflineDoNotCount429DoesAndCachedDataSurvives() = runBlocking {
        MockWebServer().use { server ->
            var connected=true
            val repo=repository(server) { connected }
            server.enqueue(MockResponse().setBody(short))
            val a=async { repo.load(place) }
            val b=async { repo.load(place) }
            assertEquals(1,listOf(a.await(),b.await()).count { it.downloaded })
            advance(3*Policy.HOUR)
            connected=false
            assertNotNull(repo.load(place).also { assertEquals(R.string.offline,it.error) }.forecast)
            connected=true
            val dns=object:Dns {
                override fun lookup(hostname:String):List<java.net.InetAddress> { throw UnknownHostException(hostname) }
            }
            val transport=Http(app.store,app.settings,now={ wall },retryPause={},
                client=OkHttpClient.Builder().dns(dns).build(),usage=usage)
            try {
                transport.json(server.url("/forecast"),310,RequestLane.WEATHER)
                fail("DNS must fail")
            } catch(e:WeatherFailure) { assertEquals(R.string.dns_error,e.reason) }
            assertEquals(1,usage.stats().requests)
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After","90"))
            val deadline=wall+90_000
            assertEquals(deadline,repo.load(place).also {
                assertEquals(R.string.rate_limit,it.error)
                assertNotNull(it.forecast)
            }.retryAt)
            assertEquals(R.string.rate_limit,repo.load(place.copy(lat=42.0)).error)
            assertEquals(2,usage.stats().requests)
            assertEquals(1,usage.stats().limited)
            assertEquals(3,usage.stats().hits)
            advance(90_000)
            server.enqueue(MockResponse().setBody(short))
            assertTrue(repo.load(place).downloaded)
        }
    }

    @Test fun migrationFromVersionOnePreservesForecastFavoritesSearchAndPreferences() {
        val context=RuntimeEnvironment.getApplication()
        val p=context.getDatabasePath("weather_v1.db")
        p.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(p,null).use { old ->
            old.execSQL("CREATE TABLE forecasts(place_key TEXT,kind TEXT,body TEXT,saved INTEGER,PRIMARY KEY(place_key,kind))")
            old.execSQL("CREATE TABLE favorites(id TEXT PRIMARY KEY,place_key TEXT UNIQUE,body TEXT,position INTEGER)")
            old.execSQL("CREATE TABLE searches(query TEXT PRIMARY KEY,body TEXT,saved INTEGER)")
            old.execSQL("CREATE TABLE ledger(day TEXT PRIMARY KEY,requests INTEGER,weight REAL,geocoding INTEGER)")
            old.execSQL("INSERT INTO ledger VALUES('2026-11-04',12,36,0)")
            old.execSQL("INSERT INTO forecasts VALUES(?,?,?,?)",arrayOf<Any>(place.weatherKey,"short",short,wall))
            old.execSQL("INSERT INTO favorites VALUES(?,?,?,?)",arrayOf<Any>(place.id,place.key,place.json().toString(),0))
            old.execSQL("INSERT INTO searches VALUES('test','[]',?)",arrayOf(System.currentTimeMillis()))
            old.version=1
        }
        Settings(context).setPlace("primary",place)
        val migrated=Storage(context)
        try {
            assertEquals(2,migrated.readableDatabase.version)
            assertEquals(place,Settings(context).place())
            assertEquals(place,migrated.favorites().single())
            assertEquals(wall,migrated.forecast(place,"short")!!.saved)
            assertNotNull(migrated.search("test"))
            assertEquals(0,ApiUsage(migrated,sample).stats().requests)
        } finally { migrated.close() }
    }
}

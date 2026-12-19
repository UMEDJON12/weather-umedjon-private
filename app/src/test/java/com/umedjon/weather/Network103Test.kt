package com.umedjon.weather
import java.time.*
import java.io.IOException
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24])
class Network103Test {
 private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
 @Before fun clear() { app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit() }
 @Test fun rateLimitDoesNotRetryAndCooldownBlocksNextCall()=runBlocking {
  MockWebServer().use { server->server.start();server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After","120"))
   val http=Http(app.store,app.settings,usage=app.usage)
   repeat(2) { try { http.json(server.url("/forecast"),310,RequestLane.WEATHER);fail("429 expected") }catch(e:WeatherFailure) { assertEquals(R.string.rate_limit,e.reason) } }
   assertEquals(1,server.requestCount);assertEquals(1,app.usage.stats().limited)
  }
 }
 @Test fun transientServerErrorHasOneBoundedRetry()=runBlocking {
  MockWebServer().use { server->server.start();server.enqueue(MockResponse().setResponseCode(503));server.enqueue(MockResponse().setBody("{\"ok\":true}"))
   assertEquals("{\"ok\":true}",Http(app.store,app.settings,usage=app.usage).json(server.url("/forecast"),310,RequestLane.WEATHER));assertEquals(2,server.requestCount)
   assertEquals(620,app.usage.stats().cost)
  }
 }
 @Test fun offlineRefreshRetainsActualSavedSnapshotAndEmptyCacheStaysEmpty()=runBlocking {
  val p=Place("test:offline103","Душанбе",38.55,68.78);val raw=javaClass.getResource("/weather/live-short-102.json")!!.readText();val forecast=Forecast.parse(raw,System.currentTimeMillis()-3*3600000L);app.store.save(p,"short",forecast)
  val repo=WeatherRepository(app.store,app.settings,object:WeatherProvider { override suspend fun get(p:Place,extended:Boolean,lane:RequestLane):String { throw IOException("offline") } })
  val result=repo.load(p);assertEquals(R.string.network_error,result.error);assertEquals(forecast.current.number("temperature_2m"),result.forecast!!.current.number("temperature_2m"))
  val missing=repo.load(Place("test:missing103","Missing",0.123,0.234));assertNull(missing.forecast);assertNotNull(missing.error)
 }
}

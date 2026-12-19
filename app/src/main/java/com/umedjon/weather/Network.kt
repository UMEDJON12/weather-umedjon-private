package com.umedjon.weather

import android.database.sqlite.SQLiteException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.*
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class WeatherFailure(val reason:Int,val retryAt:Long?=null):IOException()
data class WeatherResult(val forecast:Forecast?,val error:Int?=null,val retryAt:Long?=null,val downloaded:Boolean=false)
interface WeatherProvider {
    suspend fun get(p:Place,extended:Boolean,lane:RequestLane):String
}
class Http(
    private val store:Storage,
    private val settings:Settings,
    private val online:()->Boolean={ true },
    private val now:()->Long=System::currentTimeMillis,
    private val retryPause:suspend ()->Unit={ delay(Policy.RETRY_DELAY) },
    private val client:OkHttpClient=OkHttpClient.Builder().connectTimeout(12,TimeUnit.SECONDS)
        .readTimeout(20,TimeUnit.SECONDS).callTimeout(30,TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).build(),
    private val usage:ApiUsage=ApiUsage(store) { UsageSample(now(),now(),0) }
) {
    private data class Charge(val lane:RequestLane,val cost:Int)
    private val transport=client.newBuilder().addNetworkInterceptor { chain ->
        val request=chain.request()
        val host=request.url.host
        val charge=checkNotNull(request.tag(Charge::class.java))
        try {
            blocked(host)?.let { throw it }
            if(chain.call().isCanceled())throw IOException("Cancelled")
            usage.admit(charge.lane,charge.cost,dispatch=true)?.let { throw it }
        } catch(e:SQLiteException) {
            throw WeatherFailure(R.string.data_error).apply { initCause(e) }
        }
        val response=chain.proceed(request)
        val retry=response.header("Retry-After")
        if(response.code==429||(response.code==503&&retry!=null)) {
            try {
                usage.serverPause(host,response.code,retry)
            } catch(e:SQLiteException) {
                response.close()
                throw WeatherFailure(if(response.code==429)R.string.rate_limit else R.string.server_error)
                    .apply { initCause(e) }
            }
            // OkHttp otherwise follows a 503 with Retry-After: 0 internally.
            if(response.code==503&&retry=="0")response.newBuilder().header("Retry-After","1").build()
            else response
        } else response
    }.build()
    suspend fun json(url:HttpUrl,cost:Int,lane:RequestLane):String {
        val request=Request.Builder().url(url).tag(Charge::class.java,Charge(lane,cost))
            .header("User-Agent","Weather-UMEDJON/${BuildConfig.VERSION_NAME} (non-commercial Android app)").build()
        for(attempt in 0..1) {
            currentCoroutineContext().ensureActive()
            try {
                blocked(url.host)?.let { throw it }
                usage.admit(lane,cost,dispatch=false)?.let { throw it }
                await(transport.newCall(request)).use {
                    if(it.code==429)throw WeatherFailure(R.string.rate_limit,usage.serverLimit(url.host)?.retryAt)
                    if(it.code>=500)throw WeatherFailure(R.string.server_error,usage.serverLimit(url.host)?.retryAt)
                    if(!it.isSuccessful)throw WeatherFailure(R.string.data_error)
                    val body=it.body?:throw WeatherFailure(R.string.data_error)
                    return body.byteStream().use { stream->
                        val out=java.io.ByteArrayOutputStream()
                        val buffer=ByteArray(8192)
                        var total=0
                        while(true) {
                            currentCoroutineContext().ensureActive()
                            val count=stream.read(buffer)
                            if(count<0)break
                            total+=count
                            if(total>3_000_000)throw WeatherFailure(R.string.data_error)
                            out.write(buffer,0,count)
                        }
                        out.toString(Charsets.UTF_8.name())
                    }
                }
            } catch(e:IOException) {
                currentCoroutineContext().ensureActive()
                val failure=e as? WeatherFailure?:WeatherFailure(when {
                    !online()->R.string.offline
                    e is InterruptedIOException->R.string.timeout
                    e is UnknownHostException->R.string.dns_error
                    else->R.string.network_error
                })
                Diagnostics.record("http",if(e is WeatherFailure)"localized_error_${e.reason}" else e.javaClass.simpleName)
                val transient=failure.reason in setOf(R.string.server_error,R.string.network_error,R.string.timeout,R.string.dns_error)
                if(attempt!=0||!transient||failure.retryAt!=null)throw failure
                retryPause()
            }
        }
        error("HTTP attempt loop exhausted")
    }
    private fun blocked(host:String):WeatherFailure? {
        if(!online())return WeatherFailure(R.string.offline)
        usage.serverLimit(host)?.let { return it }
        // Keep active cooldowns recorded by 1.0.5 across the update.
        val time=now()
        val rate=listOf("cooldown","cooldown_$host").mapNotNull { settings.string(it).toLongOrNull() }
            .maxOrNull()?.takeIf { it>time }
        val unavailable=settings.string("unavailable_$host").toLongOrNull()?.takeIf { it>time }
        return rate?.let { WeatherFailure(R.string.rate_limit,it) }
            ?:unavailable?.let { WeatherFailure(R.string.server_error,it) }
    }

    private suspend fun await(call:Call):Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        if(!continuation.isActive)return@suspendCancellableCoroutine
        call.enqueue(object:Callback {
            override fun onFailure(call:Call,e:IOException) {
                if(continuation.isActive)continuation.resumeWithException(e)
            }
            override fun onResponse(call:Call,response:Response) {
                continuation.resume(response) { _,r,_->r.close() }
            }
        })
    }
}
class OpenMeteo(
    private val http:Http,
    private val endpoint:HttpUrl="https://api.open-meteo.com/v1/forecast".toHttpUrl()
):WeatherProvider {
    override suspend fun get(p:Place,extended:Boolean,lane:RequestLane):String {
        val days=if(extended)16 else 7
        val daily="weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,sunrise,sunset,wind_speed_10m_max,wind_gusts_10m_max,uv_index_max"
        val url=endpoint.newBuilder()
            .addQueryParameter("latitude",p.lat.toString()).addQueryParameter("longitude",p.lon.toString())
            .addQueryParameter("timezone","auto").addQueryParameter("timeformat","unixtime")
            .addQueryParameter("forecast_days",days.toString()).addQueryParameter("daily",daily)
        if(!extended)url.addQueryParameter("current","temperature_2m,relative_humidity_2m,apparent_temperature,is_day,weather_code,cloud_cover,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m")
        url.addQueryParameter("hourly","temperature_2m,weather_code,precipitation_probability,precipitation,rain,snowfall,wind_speed_10m,wind_gusts_10m,visibility,uv_index,is_day")
        val request=url.build()
        val variables=listOf("current","hourly","daily").sumOf { field ->
            request.queryParameter(field)?.split(',')?.size?:0
        }
        return http.json(request,ApiBudget.forecastCost(variables,days),lane)
    }
}
class WeatherRepository(
    private val store:Storage,
    private val settings:Settings,
    private val provider:WeatherProvider,
    private val now:()->Long=System::currentTimeMillis,
    private val usage:ApiUsage?=null
) {
    private val locks=ConcurrentHashMap<String,Mutex>()
    private val failures=ConcurrentHashMap<String,Long>()
    suspend fun cached(p:Place,extended:Boolean=false)=withContext(Dispatchers.IO) { store.forecast(p,if(extended)"long" else "short") }
    suspend fun load(
        p:Place,extended:Boolean=false,manual:Boolean=false,background:Boolean=false,widgetOnly:Boolean=false
    ):WeatherResult = withContext(Dispatchers.IO) {
        val kind=if(extended)"long" else "short"
        val key="${p.weatherKey}:$kind"
        locks.getOrPut(key) { Mutex() }.withLock {
            val cache=store.forecast(p,kind)
            val time=now()
            val ttl=when {
                extended->Policy.LONG_TTL
                widgetOnly->maxOf(Policy.WIDGET_TTL,settings.interval*Policy.HOUR)
                else->settings.interval*Policy.HOUR
            }
            if(cache!=null&&(!extended||cache.hourly.optJSONArray("time")!=null)&&Policy.fresh(cache.saved,time,if(manual)Policy.MANUAL_GAP else ttl)) {
                usage?.cacheHit()
                if(manual) {
                    val retryAt=cache.saved+Policy.MANUAL_GAP
                    usage?.localPause(retryAt-time,fresh=true)
                    return@withLock WeatherResult(cache,retryAt=retryAt)
                }
                return@withLock WeatherResult(cache)
            }
            failures.forEach { (k,v)->if(v<=time)failures.remove(k,v) }
            failures[key]?.takeIf { it>time }?.let {
                usage?.localPause(it-time,fresh=false)
                if(cache!=null)usage?.cacheHit()
                return@withLock WeatherResult(cache,R.string.refresh_wait,it)
            }
            val lane=when {
                background->RequestLane.BACKGROUND
                cache==null&&!extended->RequestLane.FIRST_FORECAST
                else->RequestLane.WEATHER
            }
            try {
                val parsed=Forecast.parse(provider.get(p,extended,lane),now())
                if(!extended)require(parsed.current.number("time")!=null&&parsed.hourly.optJSONArray("time")!=null)
                store.save(p,kind,parsed)
                usage?.success(parsed.saved)
                WeatherResult(parsed,downloaded=true)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                Diagnostics.record("weather",e.javaClass.simpleName)
                val issue=e as? WeatherFailure
                val reason=issue?.reason?:if(e is IOException)R.string.network_error else R.string.data_error
                if(issue?.retryAt==null&&reason in setOf(R.string.network_error,R.string.server_error,R.string.timeout,R.string.dns_error,R.string.data_error))
                    failures[key]=now()+Policy.FAILURE_GAP
                if(cache!=null)usage?.cacheHit()
                WeatherResult(cache,reason,issue?.retryAt)
            }
        }
    }
}
class Geocoding(private val http:Http,private val store:Storage,private val usage:ApiUsage) {
    private val searchLock=Mutex()
    suspend fun search(query:String,language:String,country:String?=null):List<Place> = withContext(Dispatchers.IO) {
        val q=query.trim().take(100);if(q.length<3)return@withContext emptyList()
        val key="$language:${country?:"*"}:${Policy.normalize(q)}"
        searchLock.withLock { searchRemote(q,language,country,key) }
    }

    private suspend fun searchRemote(q:String,language:String,country:String?,key:String):List<Place> {
        store.search(key)?.let { usage.cacheHit();return it }
        val url=HttpUrl.Builder().scheme("https").host("geocoding-api.open-meteo.com").addPathSegments("v1/search").addQueryParameter("name",q).addQueryParameter("count","30").addQueryParameter("language",language).addQueryParameter("format","json").apply { if(country!=null)addQueryParameter("countryCode",country) }.build()
        val j=JSONObject(http.json(url,ApiBudget.GEO_COST,RequestLane.GEO));if(j.optBoolean("error"))throw WeatherFailure(R.string.data_error)
        val a=j.optJSONArray("results")?:JSONArray()
        val list=(0 until a.length()).mapNotNull { i->runCatching {
            val x=a.getJSONObject(i);val lat=x.getDouble("latitude");val lon=x.getDouble("longitude");require(Policy.coordinates(lat,lon))
            Place("gn:"+x.getLong("id"),x.getString("name"),lat,lon,x.optString("country_code"),x.optString("admin1"),x.optString("admin2"),x.optString("feature_code","PPL"),x.optString("timezone"))
        }.getOrNull() }
        store.saveSearch(key,list)
        return list
    }
}

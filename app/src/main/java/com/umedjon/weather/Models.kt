package com.umedjon.weather

import org.json.*
import java.time.*

data class Place(val id:String,val name:String,val lat:Double,val lon:Double,val country:String="",val region:String="",val district:String="",val kind:String="PPL",val zone:String="",val ru:String="",val tg:String="",
    val jamoat:String="",val nameSource:String="",val accuracy:Float?=null,val customName:String="",val geographicId:String=""
) {
    val key get()=Policy.placeKey(lat,lon)
    val weatherKey get()="$key:$lat,$lon"
    val unresolved get()=name.isBlank()&&ru.isBlank()&&tg.isBlank()
    fun geographicTitle(language:String):String {
        if(geographicId.ifBlank { id }==SOMONIYON)return "Сомониён"
        if(unresolved||(id.startsWith("coord:")&&nameSource.isBlank()&&
            (legacyCoordinates.matches(name.trim())||name.startsWith("coord:"))))
            return if(language=="tg")"Ҷойи ман" else "Моё местоположение"
        return if(language=="tg")tg.ifBlank { ru.ifBlank { name } } else ru.ifBlank { name }
    }
    fun title(language:String)=customName.ifBlank { geographicTitle(language) }
    fun namedAfter(other:Place)=other.copy(id=id,lat=lat,lon=lon,zone=zone,nameSource="manual",
        accuracy=accuracy,customName=customName,geographicId=other.geographicId.ifBlank { other.id })
    fun json()=JSONObject().put("id",id).put("name",name).put("lat",lat).put("lon",lon).put("country",country).put("region",region).put("district",district).put("kind",kind).put("zone",zone).put("ru",ru).put("tg",tg).put("jamoat",jamoat).put("nameSource",nameSource).put("accuracy",accuracy).put("customName",customName).put("geographicId",geographicId)
    companion object {
        const val SOMONIYON="gn:1220862"
        private val legacyCoordinates=Regex("""^(?:(?:Точка|Нуқта|Координаты):?\s*)?[+−-]?\d{1,3}(?:[.,]\d+)?\s*,\s*[+−-]?\d{1,3}(?:[.,]\d+)?$""",RegexOption.IGNORE_CASE)
        fun from(j:JSONObject):Place {
        val lat=j.getDouble("lat");val lon=j.getDouble("lon");require(Policy.coordinates(lat,lon))
        return Place(j.getString("id"),j.getString("name"),lat,lon,j.optString("country"),j.optString("region"),j.optString("district"),j.optString("kind","PPL"),j.optString("zone"),j.optString("ru"),j.optString("tg"),j.optString("jamoat"),j.optString("nameSource"),
            j.number("accuracy")?.toFloat(),j.optString("customName"),j.optString("geographicId"))
    } }
}
fun JSONObject.number(key:String):Double? = if(!has(key)||isNull(key)) null else optDouble(key).takeIf { it.isFinite() }
fun JSONObject.number(key:String,i:Int):Double? { val a=optJSONArray(key)?:return null;return if(i !in 0 until a.length()||a.isNull(i)) null else a.optDouble(i).takeIf { it.isFinite() } }

data class Forecast(val raw:JSONObject,val saved:Long) {
    val zone:ZoneId get()=runCatching { ZoneId.of(raw.getString("timezone")) }.getOrDefault(ZoneOffset.UTC)
    val current:JSONObject get()=raw.optJSONObject("current")?:JSONObject()
    val hourly:JSONObject get()=raw.optJSONObject("hourly")?:JSONObject()
    val daily:JSONObject get()=raw.optJSONObject("daily")?:JSONObject()
    fun instant(j:JSONObject,key:String,i:Int?=null):Instant? {
        val seconds=if(i==null) j.number(key) else j.number(key,i)
        return seconds?.takeIf { it in -2208988800.0..7258118400.0 }?.toLong()?.let { runCatching { Instant.ofEpochSecond(it) }.getOrNull() }
    }
    /** Calendar dates follow the API's fixed offset; hourly instants use the IANA zone. */
    fun dailyDate(i:Int):LocalDate? {
        val a=daily.optJSONArray("time")?:return null
        val iso=a.optString(i)
        if(iso.length==10&&iso[4]=='-')return runCatching { LocalDate.parse(iso) }.getOrNull()
        val t=instant(daily,"time",i)?:return null
        val offset=raw.number("utc_offset_seconds")?.toInt()?.takeIf { it in -64800..64800 }
            ?:zone.rules.getOffset(t).totalSeconds
        return t.plusSeconds(offset.toLong()).atOffset(ZoneOffset.UTC).toLocalDate()
    }
    fun todayIndex(now:Instant=Instant.now())=dayIndexes().firstOrNull { dailyDate(it)==now.atZone(zone).toLocalDate() }
    fun upcomingHours(now:Instant=Instant.now(),limit:Int=24):List<Int> {
        val start=now.atZone(zone).withMinute(0).withSecond(0).withNano(0).toInstant()
        val times=hourly.optJSONArray("time")?:return emptyList()
        return (0 until times.length()).filter { instant(hourly,"time",it)?.let { t->t>=start&&t.atZone(zone).toLocalDate()>=now.atZone(zone).toLocalDate() }==true }.take(limit)
    }
    fun nightAt(i:Int):Boolean? {
        hourly.number("is_day",i)?.let { return it==0.0 }
        val t=instant(hourly,"time",i)?:return null
        val d=dayIndexes().firstOrNull { dailyDate(it)==t.atZone(zone).toLocalDate() }?:return null
        val rise=instant(daily,"sunrise",d)?:return null;val set=instant(daily,"sunset",d)?:return null
        return t<rise||t>=set
    }
    fun hourIndexes(date:LocalDate?=null,now:Instant=Instant.now()):List<Int> {
        val a=hourly.optJSONArray("time")?:return emptyList()
        return (0 until a.length()).filter { i -> instant(hourly,"time",i)?.let { t-> if(date!=null) t.atZone(zone).toLocalDate()==date else t>=now.minusSeconds(1800) } ?:false }
    }
    fun dayIndexes():List<Int> { val a=daily.optJSONArray("time")?:return emptyList();return (0 until a.length()).toList() }
    fun currentHour(now:Instant=Instant.now()):Int? {
        val a=hourly.optJSONArray("time")?:return null
        return (0 until a.length()).minByOrNull { kotlin.math.abs((hourly.number("time",it)?:0.0)-now.epochSecond) }
    }
    companion object { fun parse(raw:String,saved:Long):Forecast {
        val j=JSONObject(raw);require(!j.optBoolean("error",false));require(!j.optString("timezone").isBlank()); ZoneId.of(j.getString("timezone"))
        val daily=j.getJSONObject("daily");val time=daily.getJSONArray("time");require(time.length() in 1..16)
        fun validate(section:JSONObject,n:Int) {
            for(key in section.keys())if(key!="time")require(section.optJSONArray(key)?.length()?.let { it<=n }!=false)
        }
        validate(daily,time.length())
        val hourly=j.optJSONObject("hourly")
        if(hourly!=null) {
            val n=hourly.getJSONArray("time").length()
            require(n in 1..400);validate(hourly,n)
        }
        val forecast=Forecast(j,saved)
        require(forecast.dayIndexes().mapNotNull(forecast::dailyDate).zipWithNext().all { (a,b)->a<b })
        require(forecast.hourIndexes(now=Instant.MIN.plusSeconds(1800)).mapNotNull { forecast.instant(forecast.hourly,"time",it) }.zipWithNext().all { (a,b)->a<b })
        return forecast
    } }
}


data class DailyRow(val date:LocalDate,val forecast:Forecast,val index:Int) {
    fun number(key:String)=forecast.daily.number(key,index)
    val high get()=number("temperature_2m_max")
    val low get()=number("temperature_2m_min")
    val completeness get()=(if(high!=null)1 else 0)+(if(low!=null)1 else 0)
    val useful get()=completeness>0||listOf("weather_code","precipitation_probability_max","precipitation_sum",
        "wind_speed_10m_max","wind_gusts_10m_max","uv_index_max","sunrise","sunset").any { number(it)!=null }
}

fun dailyRows(short:Forecast?,long:Forecast?):List<DailyRow> {
    fun Forecast.rows()=dayIndexes().mapNotNull { i->dailyDate(i)?.let { DailyRow(it,this,i) } }
    val primary=short?.rows().orEmpty().associateBy { it.date }
    if(short!=null&&long!=null&&short.zone!=long.zone)return primary.values.toList()
    val extended=long?.rows().orEmpty().associateBy { it.date }
    val comparable=short==null||long==null||listOf("model","source").all { short.raw.optString(it)==long.raw.optString(it) }
    val hasRun=short?.raw?.number("model_run_time")!=null&&long?.raw?.number("model_run_time")!=null
    val order=compareBy<DailyRow>({ it.completeness },{ it.useful },
        { if(hasRun)it.forecast.raw.number("model_run_time") else null },{ it.forecast.saved })
    return (primary.keys+extended.keys).sorted().mapNotNull { date->
        val a=primary[date];val b=extended[date]
        if(a!=null&&b!=null&&!comparable)a else listOfNotNull(a,b).maxWithOrNull(order)
    }
}

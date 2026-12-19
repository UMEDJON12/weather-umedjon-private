package com.umedjon.weather

import android.content.Context
import java.text.NumberFormat
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale
import kotlin.math.*

class Presentation(private val context:Context) {
    private val settings get()=Settings(context)
    val language get()=settings.language()
    private val now get()=context.weatherApp.clock.instant()
    private val locale get()=Locale(language)
    fun number(v:Double?,digits:Int=0):String=if(v==null||!v.isFinite())context.getString(R.string.unknown) else NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits=digits;isGroupingUsed=false }.format(v)
    private fun quantity(id:Int,v:Double,digits:Int=0):String {
        val rounded=if(digits==0)v.roundToInt().toDouble() else (v*10).roundToInt()/10.0
        val fraction=abs(rounded-rounded.roundToInt())>0.00001
        val pattern=if(fraction&&language=="ru")context.resources.getQuantityText(id,2).toString() else context.resources.getQuantityText(id,abs(rounded.roundToInt())).toString()
        return String.format(locale,pattern,number(rounded,digits))
    }
    fun temp(v:Double?,spoken:Boolean=false):String {
        if(v==null||!v.isFinite())return context.getString(R.string.unknown)
        val f=settings.string("temp","c")=="f"
        // Round once for both visual and spoken output. An integer zero has no sign.
        val raw=Policy.celsius(v,f)
        val magnitude=abs(raw).roundToInt()
        val value=(if(raw<0)-magnitude else magnitude).toDouble()
        return if(spoken)quantity(if(f)R.plurals.degrees_f else R.plurals.degrees_c,value) else "${number(value)}°${if(f)"F" else "C"}"
    }
    fun tempDifference(v:Double):String=quantity(if(settings.string("temp","c")=="f")R.plurals.degrees_f else R.plurals.degrees_c,if(settings.string("temp","c")=="f")v*1.8 else v)
    fun speed(v:Double?):String { if(v==null)return context.getString(R.string.unknown);val unit=settings.string("wind","kmh");return quantity(when(unit) { "ms"->R.plurals.speed_ms_value;"mph"->R.plurals.speed_mph_value;else->R.plurals.speed_kmh_value },Policy.wind(v,unit),1) }
    fun speedShort(v:Double?):String { if(v==null)return context.getString(R.string.unknown);val u=settings.string("wind","kmh");return number(Policy.wind(v,u),1)+" "+context.getString(when(u) { "ms"->R.string.short_ms;"mph"->R.string.short_mph;else->R.string.short_kmh }) }

    fun pressure(v:Double?):String { if(v==null)return context.getString(R.string.unknown);val mm=settings.string("pressure","hpa")=="mmhg";return quantity(if(mm)R.plurals.pressure_mmhg_value else R.plurals.pressure_hpa_value,Policy.pressure(v,mm)) }
    fun pressureShort(v:Double?):String { if(v==null)return context.getString(R.string.unknown);val mm=settings.string("pressure","hpa")=="mmhg";return number(Policy.pressure(v,mm))+" "+context.getString(if(mm)R.string.short_mmhg else R.string.short_hpa) }
    fun pct(v:Double?)=if(v==null)context.getString(R.string.unknown) else quantity(R.plurals.percent_value,v)
    fun mm(v:Double?)=if(v==null)context.getString(R.string.unknown) else quantity(R.plurals.millimeters_value,v,1)
    fun cm(v:Double?)=if(v==null)context.getString(R.string.unknown) else quantity(R.plurals.centimeters_value,v,1)
    fun distance(v:Double?)=if(v==null)context.getString(R.string.unknown) else quantity(R.plurals.kilometers_value,v/1000,1)
    fun direction(v:Double?):String { if(v==null)return context.getString(R.string.unknown);return context.getString(intArrayOf(R.string.north,R.string.ne,R.string.east,R.string.se,R.string.south,R.string.sw,R.string.west,R.string.nw)[((v/45+0.5).toInt()%8+8)%8]) }
    fun condition(code:Double?)=context.getString(WeatherCondition.of(code?.toInt())?.label?:R.string.unknown)
    private fun dateFormat(pattern:String):DateTimeFormatter {
        if(language!="ru"||pattern!="EEEE, d MMMM")return DateTimeFormatter.ofPattern(pattern,locale)
        val months=context.resources.getStringArray(R.array.months_genitive)
        return DateTimeFormatterBuilder().appendPattern("EEEE, d ")
            .appendText(ChronoField.MONTH_OF_YEAR,months.mapIndexed { i,value->i+1L to value }.toMap())
            .toFormatter(locale)
    }
    fun date(t:Instant?,zone:ZoneId,pattern:String="EEEE, d MMMM"):String=t?.atZone(zone)?.format(dateFormat(pattern))?:context.getString(R.string.unknown)
    fun date(d:LocalDate?,pattern:String="EEEE, d MMMM"):String=d?.format(dateFormat(pattern))?:context.getString(R.string.unknown)
    fun dayName(d:LocalDate?,zone:ZoneId,now:Instant=this.now):String=when(d) { null->context.getString(R.string.unknown);now.atZone(zone).toLocalDate()->context.getString(R.string.today);now.atZone(zone).toLocalDate().plusDays(1)->context.getString(R.string.tomorrow);else->date(d) }
    fun hourTime(f:Forecast,i:Int,withDate:Boolean=false,now:Instant=this.now):String {
        val t=f.instant(f.hourly,"time",i)?:return context.getString(R.string.unknown);val local=t.atZone(f.zone)
        val duplicate=f.zone.rules.getValidOffsets(local.toLocalDateTime()).size>1
        val time=date(t,f.zone,if(duplicate)"HH:mm XXX" else "HH:mm")
        return if(withDate)dayName(local.toLocalDate(),f.zone,now)+", "+time else time
    }
    fun updated(f:Forecast):String {
        val t=Instant.ofEpochMilli(f.saved);return if(t.atZone(f.zone).toLocalDate()==now.atZone(f.zone).toLocalDate())context.getString(R.string.updated_short,date(t,f.zone,"HH:mm")) else context.getString(R.string.updated_date,date(t,f.zone,"d MMM, HH:mm"))
    }
    fun region(p:Place):String {
        if(p.country!="TJ")return p.region.takeUnless { it.matches(Regex("[A-Z0-9]{1,4}")) }?:""
        return when(p.region) { "01"->context.getString(R.string.region_01);"02"->context.getString(R.string.region_02);"03"->context.getString(R.string.region_03);"04"->context.getString(R.string.region_04);"RR"->context.getString(R.string.region_RR);else->p.region.takeUnless { it.matches(Regex("[A-Z0-9]{1,4}")) }?:"" }
    }
    fun country(p:Place)=if(p.country=="TJ")context.getString(R.string.tajikistan) else if(p.country.isBlank())"" else Locale("",p.country).getDisplayCountry(locale)
    fun placeName(p:Place):String {
        val name=p.title(language)
        return when {
            p.customName.isNotBlank()->name
            p.nameSource=="nearby"->context.getString(R.string.location_near,name)
            p.nameSource in listOf("android","saved")->context.getString(R.string.location_approximate,name)
            else->name
        }
    }
    fun location(p:Place,detail:Boolean=true):String {
        val jamoat=p.jamoat.takeIf { it.isNotBlank()&&Policy.normalize(it)!=Policy.normalize(p.geographicTitle(language))&&p.kind!="ADM3" }
            ?.let { context.getString(R.string.jamoat_name,it) }.orEmpty()
        return listOf(placeName(p),jamoat,p.district,region(p),country(p),when {
            !detail->""
            p.kind=="PPLQ"->context.getString(R.string.abandoned)
            p.kind=="PPLW"->context.getString(R.string.destroyed)
            else->""
        }).filter(String::isNotBlank).distinctBy(Policy::normalize).joinToString(", ")
    }
    fun locationHierarchy(p:Place):List<String> {
        val seen=mutableSetOf(Policy.normalize(p.geographicTitle(language)))
        if(p.customName.isNotBlank())seen.add(Policy.normalize(p.customName))
        return listOf(R.string.jamoat_name to p.jamoat,R.string.location_district to p.district,
            R.string.location_region to region(p),R.string.location_country to country(p)).mapNotNull { (label,name)->
            name.takeIf { it.isNotBlank()&&seen.add(Policy.normalize(it)) }?.let { context.getString(label,it) }
        }
    }
    fun weatherStatus(status:RefreshStatus,forecast:Forecast?,ttl:Long):String? {
        if(status.loading)return context.getString(R.string.loading)
        val reason=status.error
        val message=when {
            reason!=null&&status.retryAt!=null&&status.retryAt<=System.currentTimeMillis()->context.getString(R.string.retry_available)
            reason==R.string.refresh_wait&&status.retryAt!=null->
                context.getString(R.string.refresh_wait_minutes,Policy.waitMinutes(status.retryAt,status.observedAt).coerceAtLeast(1))
            reason!=null->apiRestriction(WeatherFailure(reason,status.retryAt))
            status.notice!=null->context.getString(status.notice)
            else->null
        }
        if(forecast==null)return message
        val cachedTime=date(Instant.ofEpochMilli(forecast.saved),forecast.zone,"d MMM, HH:mm")
        val stale=!Policy.fresh(forecast.saved,System.currentTimeMillis(),ttl)
        val data=when {
            stale->context.getString(R.string.stale,cachedTime)
            reason!=null||status.notice==R.string.saved_forecast->context.getString(R.string.cached_at,cachedTime)
            else->null
        }
        return listOfNotNull(message.takeUnless { status.notice==R.string.saved_forecast&&data!=null },data)
            .joinToString(" ").ifBlank { null }
    }
    fun apiRestriction(issue:WeatherFailure):String {
        val retry=issue.retryAt?:return context.getString(issue.reason)
        return when(issue.reason) {
            R.string.local_api_pause->context.getString(R.string.local_api_retry,apiDate(retry))
            R.string.rate_limit->context.getString(R.string.server_api_retry,apiDate(retry))
            else->context.getString(R.string.api_restriction,context.getString(issue.reason),apiDate(retry))
        }
    }

    fun apiDate(time:Long):String=date(Instant.ofEpochMilli(time),ZoneId.systemDefault(),"d MMM, HH:mm")

    fun compactLocation(p:Place):String {
        val extra=listOf(region(p),country(p)).firstOrNull { it.isNotBlank()&&Policy.normalize(it)!=Policy.normalize(p.geographicTitle(language)) }
        return listOfNotNull(placeName(p),extra).joinToString(", ")
    }
    fun dayValues(f:Forecast,i:Int,spoken:Boolean):List<String> {
        val d=f.daily
        val hi=d.number("temperature_2m_max",i)
        val lo=d.number("temperature_2m_min",i)
        val code=d.number("weather_code",i)
        val known=WeatherCondition.of(code?.toInt())!=null
        return buildList {
            if(hi!=null)add(context.getString(R.string.high)+" "+temp(hi,spoken))
            if(lo!=null)add(context.getString(R.string.low)+" "+temp(lo,spoken))
            if(hi==null&&lo==null)add(context.getString(R.string.temperature_unavailable))
            else if(hi==null||lo==null||!known)add(context.getString(R.string.forecast_partial))
            if(known)add(condition(code))
            d.number("precipitation_probability_max",i)?.let { add(context.getString(R.string.probability)+" "+pct(it)) }
            d.number("precipitation_sum",i)?.takeIf { it>0 }?.let { add(context.getString(R.string.precipitation)+" "+mm(it)) }
        }
    }
    fun day(f:Forecast,i:Int,spoken:Boolean=false)=(listOf(date(f.dailyDate(i)))+dayValues(f,i,spoken)).joinToString(". ")
    fun dayCompact(f:Forecast,i:Int,now:Instant=this.now)=dayName(f.dailyDate(i),f.zone,now)+"\n"+dayValues(f,i,false).joinToString(" · ")
    fun hour(f:Forecast,i:Int,now:Instant=this.now,all:Boolean=false):String {
        val h=f.hourly
        val snow=h.number("snowfall",i)
        val rain=h.number("rain",i)
        return buildList {
            add(hourTime(f,i,true,now))
            h.number("temperature_2m",i)?.let { add(temp(it,true)) }
            h.number("weather_code",i)?.let { add(condition(it)) }
            h.number("precipitation_probability",i)?.let { add(context.getString(R.string.probability)+" "+pct(it)) }
            if(all||settings.string("hour_speech","detailed")=="detailed") {
                rain?.takeIf { all||it>0 }?.let { add(context.getString(R.string.rain)+" "+mm(it)) }
                snow?.takeIf { all||it>0 }?.let { add(context.getString(R.string.snow)+" "+cm(it)) }
                h.number("precipitation",i)?.takeIf { all||it>0&&(rain?:0.0)==0.0&&(snow?:0.0)==0.0 }
                    ?.let { add(context.getString(R.string.precipitation)+" "+mm(it)) }
                h.number("wind_speed_10m",i)?.let { add(context.getString(R.string.wind)+" "+speed(it)) }
            }
        }.joinToString(". ")
    }
}

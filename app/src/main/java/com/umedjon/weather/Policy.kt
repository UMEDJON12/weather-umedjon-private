package com.umedjon.weather

import java.text.Normalizer
import java.time.*
import java.util.Locale

object Policy {
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
    const val SHORT_TTL = 2 * HOUR
    const val WIDGET_TTL = 6 * HOUR
    const val LONG_TTL = 12 * HOUR
    const val MANUAL_GAP = 10 * 60 * 1000L
    const val FAILURE_GAP = 30_000L
    const val RETRY_DELAY = 1_500L
    fun utcDay(now:Long):LocalDate=Instant.ofEpochMilli(now).atOffset(ZoneOffset.UTC).toLocalDate()
    fun waitMinutes(until:Long,now:Long):Long=((until-now).coerceAtLeast(0)/60_000.0).let { kotlin.math.ceil(it).toLong() }
    fun coordinates(lat: Double, lon: Double) = lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
    fun normalize(s: String): String {
        val mapped = s.lowercase(Locale.ROOT).map { when(it) { 'ё'->'е'; 'ӣ'->'и'; 'ӯ'->'у'; 'қ'->'к'; 'ғ'->'г'; 'ҳ'->'х'; 'ҷ'->'ч'; else->it } }.joinToString("")
        return Normalizer.normalize(mapped, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }
    fun quiet(hour:Int,start:Int,end:Int):Boolean = if(start==end) true else if(start<end) hour in start until end else hour>=start||hour<end
    fun fresh(saved:Long, now:Long, ttl:Long) = saved > 0 && now >= saved && now-saved < ttl
    fun celsius(c:Double,f:Boolean) = if(f) c*1.8+32 else c
    fun wind(kmh:Double,unit:String) = when(unit) { "ms"->kmh/3.6; "mph"->kmh/1.609344; else->kmh }
    fun pressure(hpa:Double,mm:Boolean)=if(mm) hpa*0.750061683 else hpa
    fun placeKey(lat:Double,lon:Double) = String.format(Locale.ROOT,"%.4f,%.4f",lat,lon)
    fun retryAfter(value:String?,now:Long):Long {
        val header=value?.trim().orEmpty()
        if(header.isNotEmpty()&&header.all { it in '0'..'9' }) {
            val limit=(Long.MAX_VALUE-now)/1000
            val seconds=header.toLongOrNull()?.coerceIn(1,limit)?:limit
            return now+seconds*1000
        }
        val date=runCatching {
            ZonedDateTime.parse(header,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull()
        return date?.coerceAtLeast(now+1000)?:now+3600000
    }
}

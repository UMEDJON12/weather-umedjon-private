package com.umedjon.weather

import org.junit.Assert.*
import org.junit.Test
import org.json.*
import java.time.*

class Calendar102Test {
    @Test fun fourLiveProviderSnapshotsAgreeWithCalendarDates() {
        for(city in listOf("dushanbe","moscow","new_york","los_angeles")) {
            fun read(format:String)=javaClass.getResource("/weather/$city-$format.json")!!.readText()
            val unix=Forecast.parse(read("unixtime"),1);val iso=JSONObject(read("iso8601"))
            unix.dayIndexes().forEach { i->assertEquals("$city day $i",LocalDate.parse(iso.getJSONObject("daily").getJSONArray("time").getString(i)),unix.dailyDate(i)) }
        }
    }
    @Test fun fixedOffsetDailyDatesRemainCorrectAcrossDstTransition() {
        for(zone in listOf("America/New_York","America/Los_Angeles")) {
            val offset=if(zone.endsWith("York"))-18000 else -28800
            val date=LocalDate.of(2026,10,28)
            val stamps=(0..15).map { date.plusDays(it.toLong()).atStartOfDay().toEpochSecond(ZoneOffset.ofTotalSeconds(offset)) }
            val f=Forecast(JSONObject().put("timezone",zone).put("utc_offset_seconds",offset).put("daily",JSONObject().put("time",JSONArray(stamps))),1)
            stamps.indices.forEach { assertEquals(date.plusDays(it.toLong()),f.dailyDate(it)) }
        }
    }
    @Test fun fullDayHas23or25HoursAtDstAnd24InTajikistan() {
        for((zone,date,count) in listOf(Triple("America/New_York",LocalDate.of(2026,3,8),23),Triple("America/Los_Angeles",LocalDate.of(2026,11,1),25),Triple("Asia/Dushanbe",LocalDate.of(2026,11,1),24),Triple("Europe/Moscow",LocalDate.of(2026,11,1),24))) {
            val z=ZoneId.of(zone);val start=date.atStartOfDay(z).toInstant()
            val times=(0..49).map { start.plusSeconds(it*3600L).epochSecond }
            val f=Forecast(JSONObject().put("timezone",zone).put("hourly",JSONObject().put("time",JSONArray(times))),1)
            assertEquals(zone,count,f.hourIndexes(date).size)
        }
    }
    @Test fun hourlyMidnightAndDay16AreNotTruncated() {
        val z=ZoneId.of("Asia/Dushanbe");val start=LocalDate.of(2026,11,3).atStartOfDay(z).toInstant()
        val times=(0 until 384).map { start.plusSeconds(it*3600L).epochSecond }
        val f=Forecast(JSONObject().put("timezone",z.id).put("hourly",JSONObject().put("time",JSONArray(times))),1)
        assertEquals(24,f.hourIndexes(LocalDate.of(2026,11,18)).size)
        assertEquals(LocalDate.of(2026,11,4),f.instant(f.hourly,"time",24)!!.atZone(z).toLocalDate())
        assertEquals(24,f.upcomingHours(start.plusSeconds(22*3600L),24).size)
    }
}

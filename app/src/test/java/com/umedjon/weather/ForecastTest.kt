package com.umedjon.weather

import org.junit.Test
import org.junit.Assert.*
import java.time.*

class ForecastTest {
    private fun body(zone:String,times:List<Long>):String="""{"timezone":"$zone","daily":{"time":[${times.first()}],"temperature_2m_max":[null],"temperature_2m_min":[4]},"hourly":{"time":[${times.joinToString(",")}],"temperature_2m":[${times.joinToString(",") { "null" }}],"weather_code":[${times.joinToString(",") { "0" }}]}}"""
    @Test fun nullValuesRemainMissingRatherThanZero() { val f=Forecast.parse(body("Asia/Dushanbe",listOf(1704067200)),1);assertNull(f.daily.number("temperature_2m_max",0));assertNull(f.daily.number("missing",0));assertNull(f.daily.number("temperature_2m_min",40));assertEquals(4.0,f.daily.number("temperature_2m_min",0)!!,0.0) }
    @Test(expected=IllegalArgumentException::class) fun overlongArrayLengthsRejected() { Forecast.parse("""{"timezone":"UTC","daily":{"time":[1],"temperature_2m_max":[1,2],"temperature_2m_min":[1]}}""",1) }
    @Test fun timezoneDateFilteringHandlesNewYorkDstOverlap() {
        val start=Instant.parse("2026-11-01T04:00:00Z")
        val times=(0..24).map { start.plusSeconds(it*3600L).epochSecond }
        val f=Forecast.parse(body("America/New_York",times),1)
        assertEquals(25,f.hourIndexes(LocalDate.of(2026,11,1)).size)
        val a=f.instant(f.hourly,"time",1)!!.atZone(f.zone);val b=f.instant(f.hourly,"time",2)!!.atZone(f.zone)
        assertEquals(a.hour,b.hour);assertNotEquals(a.offset,b.offset)
    }
    @Test fun dushanbeDateUsesDestinationRatherThanDeviceTimezone() {
        val t=Instant.parse("2026-11-03T20:00:00Z").epochSecond
        val f=Forecast.parse(body("Asia/Dushanbe",listOf(t)),1)
        assertEquals(1,f.hourIndexes(LocalDate.of(2026,11,4)).size);assertEquals(0,f.hourIndexes(LocalDate.of(2026,11,3)).size)
    }
    @Test fun corruptTimestampsDoNotCrashDateRendering() {
        val f=Forecast.parse(body("UTC",listOf(Long.MAX_VALUE)),1)
        assertNull(f.instant(f.hourly,"time",0));assertEquals(0,f.hourIndexes().size)
    }
    @Test fun invalidPlaceCannotEnterFavorites() { try { Place.from(org.json.JSONObject("""{"id":"bad","name":"bad","lat":100,"lon":0}"""));fail("invalid latitude accepted") }catch(_:IllegalArgumentException){} }
}

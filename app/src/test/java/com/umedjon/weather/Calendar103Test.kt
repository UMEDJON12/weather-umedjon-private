package com.umedjon.weather
import java.time.*
import org.json.*
import org.junit.*
import org.junit.Assert.*
class Calendar103Test {
    @Test fun currentHoursNeverStartInYesterdayAtMidnightInDestinationZone() {
        for(zone in listOf("Asia/Dushanbe","Europe/Moscow","America/New_York","America/Los_Angeles","Asia/Kolkata")) {
            val z=ZoneId.of(zone);val day=LocalDate.of(2026,11,4);val start=day.minusDays(1).atStartOfDay(z).toInstant()
            val f=Forecast(JSONObject().put("timezone",zone).put("hourly",JSONObject().put("time",JSONArray((0 until 80).map { start.plusSeconds(it*3600L).epochSecond }))),1)
            for(time in listOf("2026-11-03T23:59:00","2026-11-04T00:00:00","2026-11-04T00:01:00","2026-11-04T00:39:00")) {
                val now=LocalDateTime.parse(time).atZone(z).toInstant();val indices=f.upcomingHours(now)
                assertEquals(24,indices.size)
                val first=f.instant(f.hourly,"time",indices.first())!!.atZone(z)
                assertEquals(zone+time,now.atZone(z).toLocalDate(),first.toLocalDate());assertEquals(now.atZone(z).hour,first.hour)
            }
        }
    }
    @Test fun fullDayStillContainsEarlierHoursWhileHomeMovesForward() {
        val date=LocalDate.of(2026,11,4);val z=ZoneId.of("Asia/Dushanbe");val t=date.atStartOfDay(z).toInstant()
        val f=Forecast(JSONObject().put("timezone",z.id).put("hourly",JSONObject().put("time",JSONArray((0 until 48).map { t.plusSeconds(it*3600L).epochSecond }))),1)
        assertEquals(24,f.hourIndexes(date).size);assertEquals(13,f.upcomingHours(t.plusSeconds(13*3600L)).first())
    }
}

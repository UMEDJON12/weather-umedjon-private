package com.umedjon.weather

import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate

class Forecast104Test {
    @Test fun dateSelectionPrefersCompleteFreshComparableRows() {
        val s=Forecast.parse("""{"timezone":"Asia/Dushanbe","daily":{"time":["2026-11-04"],"temperature_2m_max":[25],"temperature_2m_min":[10],"weather_code":[0]}}""",2000)
        val l=Forecast.parse("""{"timezone":"Asia/Dushanbe","daily":{"time":["2026-11-04","2026-11-05"],"temperature_2m_max":[24],"temperature_2m_min":[9,null],"weather_code":[61],"precipitation_probability_max":[20,42]}}""",1000)
        val rows=dailyRows(s,l)
        assertEquals(listOf(LocalDate.parse("2026-11-04"),LocalDate.parse("2026-11-05")),rows.map { it.date })
        assertSame(s,rows[0].forecast)
        assertNull(rows[1].high)
        assertNull(rows[1].low)
        assertEquals(42.0,rows[1].number("precipitation_probability_max")!!,0.0)
    }

    @Test fun incompatibleModelsOrZonesCannotReplaceShortDay() {
        fun parse(model:String,zone:String,saved:Long)=Forecast.parse(
            """{"timezone":"$zone","model":"$model","daily":{"time":["2026-11-04"],"temperature_2m_max":[24],"temperature_2m_min":[10]}}""",saved)
        val s=parse("a","UTC",100)
        assertSame(s,dailyRows(s,parse("b","UTC",200)).single().forecast)
        assertSame(s,dailyRows(s,parse("a","Asia/Dushanbe",200)).single().forecast)
        val fresh=parse("a","UTC",200)
        assertSame(fresh,dailyRows(s,fresh).single().forecast)
    }

    @Test fun onlyComparableModelTimesOverrideFetchTime() {
        fun parse(run:Int,saved:Long)=Forecast.parse(
            """{"timezone":"UTC","model_run_time":$run,"daily":{"time":["2026-11-04"],"temperature_2m_max":[24],"temperature_2m_min":[10]}}""",saved)
        val recentModel=parse(20,100)
        assertSame(recentModel,dailyRows(recentModel,parse(10,200)).single().forecast)
    }

    @Test fun iconsAndLabelsFollowWmoIntensity() {
        assertEquals(WeatherArt.DRIZZLE,WeatherCondition.of(51)!!.art)
        assertNotEquals(WeatherCondition.of(51)!!.label,WeatherCondition.of(55)!!.label)
        assertEquals(WeatherArt.ICE,WeatherCondition.of(56)!!.art)
        assertEquals(WeatherArt.RAIN,WeatherCondition.of(82)!!.art)
        assertEquals(WeatherArt.SNOW,WeatherCondition.of(86)!!.art)
        assertEquals(WeatherArt.STORM,WeatherCondition.of(97)!!.art)
        assertEquals(WeatherArt.HAIL,WeatherCondition.of(99)!!.art)
        assertNull(WeatherCondition.of(-1))
    }
}

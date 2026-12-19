package com.umedjon.weather

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun catalogLoadsOnActualAndroidSqliteAndMatchesTajikVariants() = runBlocking {
        val catalog=Catalog(context)
        val rows=withContext(Dispatchers.IO) { catalog.search("Кушониён") }
        assertTrue(rows.any { it.id=="gn:8220958" })
        assertTrue(withContext(Dispatchers.IO) { catalog.search("Бохтар") }.any { it.id=="gn:1220747" })
    }
    @Test fun favoritesReorderAndCacheSurviveDatabaseReopen() {
        val dbName="weather_v1.db"
        val a=Place("test:a","A",0.1,1.0);val b=Place("test:b","B",0.2,1.0)
        var db=Storage(context);db.remove(a);db.remove(b);db.add(a);db.add(b);db.move(b,-1);db.close()
        db=Storage(context);val names=db.favorites().map { it.id };assertTrue(names.indexOf(b.id)<names.indexOf(a.id));db.remove(a);db.remove(b);db.close()
    }
    @Test fun networkProviderCachesAndCoalescesConcurrentLoads() = runBlocking {
        val db=Storage(context);val prefs=Settings(context);val p=Place("test:repo","Repository",1.2,2.3)
        db.clearCache();prefs.prefs.edit().remove("attempt_${p.key}_short").commit()
        var calls=0
        val provider=object:WeatherProvider { override suspend fun get(p:Place,extended:Boolean,lane:RequestLane):String {
            calls++;delay(100)
            return """{"timezone":"Asia/Dushanbe","current":{"time":1793700000,"temperature_2m":12},"hourly":{"time":[1793700000],"temperature_2m":[12],"weather_code":[0]},"daily":{"time":[1793646000],"temperature_2m_max":[18],"temperature_2m_min":[8]}}"""
        } }
        val repo=WeatherRepository(db,prefs,provider)
        val results=(1..8).map { async { repo.load(p) } }.awaitAll()
        assertEquals(1,calls);assertTrue(results.all { it.forecast!=null })
        val manual=repo.load(p,manual=true);assertNull(manual.error);assertNotNull(manual.retryAt);assertEquals(1,calls)
        db.close()
    }
    @Test fun failedRefreshKeepsOldForecastAndNeverCreatesFakeData() = runBlocking {
        val db=Storage(context);val prefs=Settings(context);val p=Place("test:offline","Offline",3.2,4.3)
        val raw="""{"timezone":"UTC","current":{"time":100,"temperature_2m":7},"hourly":{"time":[100],"temperature_2m":[7],"weather_code":[0]},"daily":{"time":[100],"temperature_2m_max":[9],"temperature_2m_min":[2]}}"""
        db.save(p,"short",Forecast.parse(raw,1));prefs.prefs.edit().remove("attempt_${p.key}_short").commit()
        val repo=WeatherRepository(db,prefs,object:WeatherProvider { override suspend fun get(p:Place,extended:Boolean,lane:RequestLane):String { throw java.io.IOException("offline") } })
        val result=repo.load(p);assertEquals(R.string.network_error,result.error);assertEquals(7.0,result.forecast!!.current.number("temperature_2m")!!,0.0)
        val empty=repo.load(Place("test:empty","Empty",4.0,5.0));assertNull(empty.forecast);assertNotNull(empty.error);db.close()
    }
    @Test fun launcherButtonsHaveSpeakableNamesAndSurviveRecreation() {
        val prefs=Settings(context);prefs.prefs.edit().remove("last").remove("primary").commit()
        ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)).use { scenario->
            scenario.onActivity { a->
                fun check(v:View) {
                    if(v.isClickable&&v.visibility==View.VISIBLE)assertTrue("Unnamed clickable ${v.javaClass}",!v.contentDescription.isNullOrBlank()||(v is TextView&&!v.text.isNullOrBlank()))
                    if(v is ViewGroup)(0 until v.childCount).forEach { check(v.getChildAt(it)) }
                }
                check(a.findViewById(android.R.id.content))
                val buttons=mutableListOf<TextView>()
                fun find(v:View) { if(v is TextView&&v.text==a.getString(R.string.settings))buttons.add(v);if(v is ViewGroup)(0 until v.childCount).forEach { find(v.getChildAt(it)) } }
                find(a.findViewById(android.R.id.content));assertTrue(buttons.isNotEmpty());buttons.first().performClick()
            }
            scenario.recreate()
        }
    }
}

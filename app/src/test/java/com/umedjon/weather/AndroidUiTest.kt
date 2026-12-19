package com.umedjon.weather

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Framework-level tests. These complement, and do not claim to replace, device/SR testing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24,36], qualifiers = "ru-w360dp-h800dp")
class AndroidUiTest {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    @Before fun isolatedTestData() {
        // This is only the Robolectric sandbox, never an installed user's data.
        app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit()
        listOf("forecasts","favorites","searches","api_stats","api_window","api_clock","api_limits","api_success").forEach { table -> app.store.writableDatabase.delete(table,null,null) }
    }
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun click(activity:MainActivity,id:Int) {
        val label=activity.getString(id)
        val b=views(activity.findViewById(android.R.id.content)).filterIsInstance<MaterialButton>().firstOrNull { it.text.toString()==label||it.contentDescription?.toString()==label }
        assertNotNull("Missing named button: $label",b);b!!.performClick();shadowOf(Looper.getMainLooper()).idle()
    }
    @Test fun firstLaunchAndSettingsUseNamedNativeControls() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get();val all=views(a.findViewById(android.R.id.content))
            assertSame(app,androidx.lifecycle.ViewModelProvider(a)[WeatherModel::class.java].getApplication<WeatherApp>())
            assertTrue(all.filterIsInstance<TextView>().any { it.text.toString()==a.getString(R.string.welcome) })
            all.filter { it.isClickable && it.visibility==View.VISIBLE }.forEach { v->
                assertTrue("Unnamed control: ${v.javaClass.name}",!v.contentDescription.isNullOrBlank() || v is TextView && !v.text.isNullOrBlank())
            }
            click(a,R.string.settings)
            assertTrue(views(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().any { it.text.toString()==a.getString(R.string.notifications) })
        }
    }
    @Test fun cachedHomeHasOneSpeakableTemperatureSummaryAndOpensHourlyForecast() {
        val p=Place("test:home","Душанбе",38.5598,68.7878)
        val now=System.currentTimeMillis();val epoch=now/1000
        val raw="""{"timezone":"UTC","current":{"time":$epoch,"temperature_2m":12,"apparent_temperature":13,"weather_code":2},"hourly":{"time":[$epoch],"temperature_2m":[12],"weather_code":[2],"precipitation_probability":[20],"precipitation":[0],"snowfall":[0],"wind_speed_10m":[10]},"daily":{"time":[$epoch],"temperature_2m_max":[18],"temperature_2m_min":[7]}}"""
        app.settings.put("auto",false);app.store.save(p,"short",Forecast.parse(raw,now))
        val intent=Intent(app,MainActivity::class.java).putExtra("place",p.json().toString())
        Robolectric.buildActivity(MainActivity::class.java,intent).setup().use { controller ->
            val a=controller.get()
            repeat(60) {
                shadowOf(Looper.getMainLooper()).idle()
                val nodes=views(a.findViewById(android.R.id.content))
                if(nodes.any { it.importantForAccessibility!=View.IMPORTANT_FOR_ACCESSIBILITY_NO && it.contentDescription?.toString()?.contains("12 градусов Цельсия")==true && it.contentDescription?.toString()?.contains("13 градусов Цельсия")==true })return@repeat
                Thread.sleep(20)
            }
            val summaries=views(a.findViewById(android.R.id.content)).filter { it.importantForAccessibility!=View.IMPORTANT_FOR_ACCESSIBILITY_NO && it.contentDescription?.toString()?.contains("12 градусов Цельсия")==true && it.contentDescription?.toString()?.contains("13 градусов Цельсия")==true }
            assertEquals("Temperature should have one logical accessible summary",1,summaries.size)
            assertTrue(summaries.single().contentDescription.toString().contains("13 градусов Цельсия"))
            click(a,R.string.all_hours)
            assertTrue(views(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().any { it.text.toString().contains(a.getString(R.string.probability)) })
        }
    }
    @Test fun localCatalogAndFavoriteOrderWorkInAndroidSqlite() = runBlocking {
        val rows=withContext(Dispatchers.IO) { app.catalog.search("Кушониён") }
        assertTrue(rows.any { it.id=="gn:8220958" })
        val a=rows.first { it.id=="gn:8220958" };val b=Place("test:b","Second",1.0,2.0)
        app.store.add(a);app.store.add(b);app.store.move(b,-1)
        val reopened=Storage(app)
        assertEquals(listOf(b.id,a.id),reopened.favorites().map { it.id });reopened.close()
    }
    @Test fun duplicateFavoriteCoordinatesDoNotAddAnotherRow() {
        val a=Place("test:a","One",3.0,4.0);val alias=Place("test:alias","Alias",3.0,4.0)
        app.store.add(a);app.store.add(alias);assertEquals(1,app.store.favorites().size)
    }
    @Test fun newFavoriteIsAppendedAfterRemovalLeavesPositionGap() {
        val a=Place("one","First",1.0,1.0);val b=Place("two","Second",2.0,2.0)
        val c=Place("z-third","Third",3.0,3.0);val d=Place("a-new","New",4.0,4.0)
        app.store.add(a);app.store.add(b);app.store.add(c);app.store.remove(b);app.store.add(d)
        assertEquals(listOf(a.id,c.id,d.id),app.store.favorites().map { it.id })
    }
    @Test fun fahrenheitTemperatureChangeUsesDifferenceWithoutAbsoluteOffset() {
        app.settings.put("temp","f")
        val formatted=Presentation(app).tempDifference(10.0)
        assertEquals(app.getString(R.string.deg_f,"18"),formatted)
    }
    @Test fun cachedForecastIsSharedAcrossConcurrentLoadsAndManualRefreshIsThrottled() = runBlocking {
        val p=Place("test:parallel","Concurrent",5.0,6.0)
        val calls=java.util.concurrent.atomic.AtomicInteger(0)
        val provider=object:WeatherProvider { override suspend fun get(p:Place,extended:Boolean,lane:RequestLane):String {
            calls.incrementAndGet();kotlinx.coroutines.delay(100)
            return """{"timezone":"UTC","current":{"time":1793700000,"temperature_2m":12},"hourly":{"time":[1793700000],"temperature_2m":[12],"weather_code":[0]},"daily":{"time":[1793700000],"temperature_2m_max":[18],"temperature_2m_min":[7]}}"""
        } }
        val repo=WeatherRepository(app.store,app.settings,provider)
        val results=kotlinx.coroutines.coroutineScope { (1..8).map { async(Dispatchers.IO) { repo.load(p) } }.map { it.await() } }
        assertEquals(1,calls.get());assertTrue(results.all { it.forecast!=null })
        assertNotNull(repo.load(p,manual=true).retryAt);assertEquals(1,calls.get())
    }
    @Test fun corruptedJsonCacheIsIgnoredWithoutDeletingFavorites() {
        val p=Place("test:a","Saved",3.0,4.0);app.store.add(p)
        app.store.writableDatabase.execSQL("INSERT INTO forecasts VALUES(?,?,?,?)",arrayOf(p.key,"short","{broken",System.currentTimeMillis()))
        assertNull(app.store.forecast(p,"short"));assertEquals(listOf(p.id),app.store.favorites().map { it.id })
    }
}

package com.umedjon.weather

import android.content.Intent
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36],qualifiers="ru-w360dp-h800dp")
class Behaviour104Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    private val now=Instant.parse("2026-11-04T12:00:00Z")
    private val somoniyon=Place.SOMONIYON
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun idle() { repeat(35) { shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10) } }

    @Before fun configure() {
        app.clock=Clock.fixed(now,ZoneOffset.UTC)
        app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit()
        app.settings.put("auto",false)
        app.settings.put("weather_animation","off")
    }

    @Test fun somoniyonOldAndNewNamesResolveWithinKushoniyon() {
        val c=app.catalog
        for(q in listOf("С","Со","Сомониён","Сомониен","Ис","Исмоили Сомони","Исмоили Сомонӣ","Somoniyon","Ismoili Somoni"))
            assertTrue(q,c.lookup("TJ",parent="gn:8220958",query=q,limit=100).entries.any { it.place.id==somoniyon })
        val place=c.get("TJ",somoniyon)!!.place
        assertEquals("Сомониён",place.title("ru"))
        assertEquals("Сомониён",place.title("tg"))
        assertEquals(37.76627,place.lat,0.0)
        assertEquals(68.80126,place.lon,0.0)
        assertTrue(c.lookup("TJ",query="Сомониён").entries.any { it.place.id=="gn:1221089" })
        assertEquals(listOf("tajikistan_v4.db"),app.assets.list("")!!.filter { it.endsWith(".db") })
    }

    @Test fun gpsKeepsActualCoordinatesAndMarksNearbyVillage() {
        val c=app.catalog
        val lat=37.76629;val lon=68.80130
        val precise=c.reverseTajikistan(lat,lon,20f)!!
        assertEquals("TJ",precise.country)
        assertEquals("02",precise.region)
        assertEquals(lat,precise.lat,0.0)
        assertEquals(lon,precise.lon,0.0)
        assertEquals(somoniyon,precise.geographicId)
        assertEquals("nearby",precise.nameSource)
        assertTrue(Presentation(app).compactLocation(precise).contains("Рядом"))
        val coarse=c.reverseTajikistan(lat,lon,2_000f)!!
        assertEquals("boundary",coarse.nameSource)
        assertNotEquals(somoniyon,coarse.geographicId)
        assertNull(c.reverseTajikistan(55.75,37.62,10f))
    }

    @Test fun renamePreservesCoordinatesIdentityOrderAndLegacyUserName() {
        val original=Place.from(org.json.JSONObject("""{"id":"coord:legacy","name":"Точка: 37,7663, 68,8013","lat":37.7663,"lon":68.8013}"""))
        assertEquals("Моё местоположение",original.title("ru"))
        assertEquals("Дом 2026",original.copy(name="Дом 2026").title("ru"))
        val named=original.namedAfter(app.catalog.get("TJ",somoniyon)!!.place).copy(customName="Дом")
        assertEquals(original.key,named.key)
        assertEquals(original.id,named.id)
        assertEquals("Сомониён",named.geographicTitle("ru"))
        assertEquals(named,Place.from(named.json()))
        val second=Place("other","Душанбе",38.55,68.78)
        app.store.add(original);app.store.add(second);app.store.move(second,-1)
        app.settings.setPlace("last",original);app.settings.setPlace("primary",original)
        app.settings.setPlace("widget_11",original);app.settings.recentAdd(original)
        app.store.replaceFavorite(named);app.settings.replacePlace(named)
        assertEquals(listOf(second,named),app.store.favorites())
        assertEquals(named,app.settings.place())
        assertEquals(named,app.settings.place("last"))
        assertEquals(named,app.settings.place("widget_11"))
        assertEquals(listOf(named),app.settings.recent())
        assertEquals("Сомониён",Place(somoniyon,"Исмоили Сомони",37.76627,68.80126).title("ru"))
    }

    @Test fun genitiveMonthsAndSparseForecastAreReadable() {
        val fmt=Presentation(app)
        val expected="января февраля марта апреля мая июня июля августа сентября октября ноября декабря".split(' ')
        for(month in 1..12)assertTrue(fmt.date(LocalDate.of(2026,month,4)).endsWith("4 "+expected[month-1]))
        val partial=Forecast.parse("""{"timezone":"UTC","daily":{"time":["2026-11-19"],"temperature_2m_max":[],"precipitation_probability_max":[42]}}""",1)
        val speech=fmt.day(partial,0,true)
        assertTrue(speech.contains("Температурный прогноз"))
        assertTrue(speech.contains("42"))
        assertFalse(speech.contains("Нет данных",ignoreCase=true))
    }

    @Test fun hourlySpeechKeepsProbabilityAndLeavesZerosForDetails() {
        val fmt=Presentation(app)
        val f=Forecast.parse("""{"timezone":"UTC","daily":{"time":["2026-11-04"]},"hourly":{"time":[${now.epochSecond}],"temperature_2m":[14],"weather_code":[53],"precipitation_probability":[0],"precipitation":[0],"rain":[0],"snowfall":[0],"wind_speed_10m":[4.5]}}""",1)
        app.settings.put("hour_speech","brief")
        val brief=fmt.hour(f,0)
        assertTrue(brief.contains("0 процентов"));assertFalse(brief.contains("Ветер"))
        app.settings.put("hour_speech","detailed")
        val detailed=fmt.hour(f,0)
        assertTrue(detailed.contains("4,5"));assertFalse(detailed.contains("миллиметров"))
        assertTrue(fmt.hour(f,0,all=true).contains("0 миллиметров"))
    }

    @Test fun swipeRejectsHorizontalMotionAndInterceptsPullFromTop() {
        val swipe=WeatherRefresh(app)
        swipe.addView(androidx.core.widget.NestedScrollView(app))
        swipe.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY))
        swipe.layout(0,0,360,720)
        fun event(action:Int,x:Float,y:Float):Boolean {
            val input=MotionEvent.obtain(0,16,action,x,y,0)
            return try { swipe.onInterceptTouchEvent(input) } finally { input.recycle() }
        }
        event(MotionEvent.ACTION_DOWN,30f,30f)
        assertFalse(event(MotionEvent.ACTION_MOVE,130f,65f))
        event(MotionEvent.ACTION_UP,130f,65f)
        event(MotionEvent.ACTION_DOWN,30f,30f)
        assertTrue(event(MotionEvent.ACTION_MOVE,38f,135f))
    }

    @Test fun dailyAttributionAndBackdropSurviveTicksAndScreenChanges() {
        val p=app.catalog.get("TJ",somoniyon)!!.place
        for(kind in listOf("short","long"))app.store.save(p,kind,
            Forecast.parse(javaClass.getResource("/weather/live-$kind-102.json")!!.readText(),System.currentTimeMillis()))
        val intent=Intent(app,MainActivity::class.java).putExtra("place",p.json().toString())
        Robolectric.buildActivity(MainActivity::class.java,intent).setup().use { controller->
            val a=controller.get();idle()
            val root=a.findViewById<ViewGroup>(android.R.id.content)
            val background=views(root).filterIsInstance<WeatherBackdrop>().single()
            assertFalse(views(root).filterIsInstance<WeatherRefresh>().single().isRefreshing)
            views(root).filterIsInstance<MaterialButton>().first { it.text.toString()==a.getString(R.string.daily) }.performClick()
            idle()
            fun source()=views(root).filterIsInstance<TextView>().filter { it.text.toString()==a.getString(R.string.source_short) }.single()
            val first=source()
            ViewModelProvider(a)[WeatherModel::class.java].time.value=now.plusSeconds(60)
            idle()
            assertSame(first,source())
            assertSame(background,views(root).filterIsInstance<WeatherBackdrop>().single())
        }
    }
}

package com.umedjon.weather
import android.os.Looper
import android.content.Intent
import android.view.*
import android.widget.*
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.*
import java.io.File
import org.json.*
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36],qualifiers="ru-w360dp-h800dp")
class Behaviour103Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    private class MovingClock(var time:Instant):Clock() { override fun getZone()=ZoneOffset.UTC;override fun withZone(zone:ZoneId)=this;override fun instant()=time }
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun idle() { repeat(30) { shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10) } }
    @Before fun clear() { app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit();app.settings.put("auto",false) }
    @Test fun unchangedCacheRelabelsAfterMidnightWithoutNetworkOrRebuildingRoot() {
        val clock=MovingClock(Instant.parse("2026-11-03T18:59:00Z"));app.clock=clock
        val p=Place("gn:1221874","Душанбе",38.55,68.78,"TJ","04",zone="Asia/Dushanbe")
        val f=Forecast.parse(javaClass.getResource("/weather/live-short-102.json")!!.readText(),clock.millis());app.store.save(p,"short",f)
        Robolectric.buildActivity(MainActivity::class.java,Intent(app,MainActivity::class.java).putExtra("place",p.json().toString())).setup().use { controller->
            val a=controller.get();idle();val root=a.findViewById<ViewGroup>(android.R.id.content);val strip=views(root).filterIsInstance<HoursStrip>().single();val before=app.usage.stats().requests
            assertEquals(Instant.parse("2026-11-03T18:00:00Z").epochSecond,strip.adapter!!.getItemId(0))
            clock.time=Instant.parse("2026-11-03T19:39:00Z");ViewModelProvider(a)[WeatherModel::class.java].time.value=clock.time;idle()
            assertEquals(Instant.parse("2026-11-03T19:00:00Z").epochSecond,strip.adapter!!.getItemId(0));assertSame(strip,views(root).filterIsInstance<HoursStrip>().single());assertEquals(before,app.usage.stats().requests)
            views(root).filterIsInstance<MaterialButton>().first { it.text.toString()==a.getString(R.string.all_hours) }.performClick();idle()
            val spinner=views(root).filterIsInstance<Spinner>().single();assertTrue(spinner.selectedItem.toString().contains("4"));val list=views(root).filterIsInstance<RecyclerView>().single();assertEquals(24,list.adapter!!.itemCount)
            root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(800,View.MeasureSpec.EXACTLY));root.layout(0,0,360,800);idle()
            val card=views(list).filterIsInstance<com.google.android.material.card.MaterialCardView>().first()
            assertTrue(card.contentDescription.contains("градусов Цельсия"));assertTrue(card.contentDescription.contains(a.getString(R.string.wind)));assertFalse(card.contentDescription.contains(a.getString(R.string.precipitation)+" 0"))
            val visual=views(card).filterIsInstance<TextView>().map { it.text.toString() };assertTrue(visual.any { it=="00:00" });assertFalse(visual.any { it.contains("ноября") })
            list.scrollToPosition(23);idle();root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(800,View.MeasureSpec.EXACTLY));root.layout(0,0,360,800);idle();assertNotNull(list.findViewHolderForAdapterPosition(23))
        }
    }
    @Test fun sourceFixSeparatesDistantJamoatsAndKeepsUnknownRegionSearchable() {
        val c=app.catalog;assertEquals(4990,c.count("TJ"));assertEquals(5,c.lookup("TJ").count);assertEquals(4,c.lookup("TJ",parent=Catalog.UNASSIGNED).count)
        assertEquals("osm:r15525761",c.get("TJ","gn:1514920")!!.parent)
        val asht=c.get("TJ","osm:r15525761")!!;assertTrue(asht.place.tg.contains("Ашт"));assertEquals("gn:8213083",asht.parent)
        assertTrue(c.get("TJ","osm:r15517408")!!.place.tg.contains("Роҳатӣ"))
        assertTrue(c.lookup("TJ",query="Иарк").entries.any { it.place.id=="gn:1221652" })
        for(q in listOf("К","Ку","Кушониен","Kushoniyon"))assertTrue(c.lookup("TJ",query=q).count>0)
    }
    @Test fun everyLegacyIdAndCoordinateIsRetainedAndJamoatChainsAgree() {
        fun open(name:String):android.database.sqlite.SQLiteDatabase {
            val file=File(app.cacheDir,name)
            val input=if(name=="tajikistan_v2.db")File("../geodata/history",name).inputStream() else app.assets.open(name)
            input.use { file.outputStream().use(it::copyTo) }
            return android.database.sqlite.SQLiteDatabase.openDatabase(file.path,null,android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
        }
        open("tajikistan_v2.db").use { old->open("tajikistan_v4.db").use { next->
            old.rawQuery("SELECT id,lat,lon FROM places",null).use { c->var count=0;while(c.moveToNext()) { next.rawQuery("SELECT lat,lon FROM places WHERE id=?",arrayOf(c.getString(0))).use { n->assertTrue(n.moveToFirst());assertEquals(c.getDouble(1),n.getDouble(0),0.0);assertEquals(c.getDouble(2),n.getDouble(1),0.0) };count++ };assertEquals(4989,count) }
            val sql="SELECT COUNT(*) FROM places p JOIN places j ON j.id=p.local_id WHERE p.level=4 AND ((p.region_id!='' AND j.region_id!='' AND p.region_id!=j.region_id) OR (p.district_id!='' AND j.district_id!='' AND p.district_id!=j.district_id))"
            next.rawQuery(sql,null).use { assertTrue(it.moveToFirst());assertEquals(0,it.getInt(0)) }
        } }
    }
}

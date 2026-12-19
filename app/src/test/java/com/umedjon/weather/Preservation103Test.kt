package com.umedjon.weather
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.*
import java.io.File
import android.content.Context
import android.widget.*
import android.view.*
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import org.robolectric.Shadows.shadowOf
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36])
class Preservation103Test {
 private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
 @Before fun reset() { app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit();app.store.writableDatabase.delete("favorites",null,null) }
 @Test fun oldUserSchemaPreferencesAndCountryFilesSurviveCatalogueV3Installation() {
  val p=Place("old:home","Saved",12.34,34.56);val b=Place("old:second","Second",12.35,34.57)
  app.store.add(p);app.store.add(b);app.store.move(b,-1);app.settings.setPlace("primary",p)
  for((k,v) in mapOf("language" to "tg","theme" to "dark","temp" to "f","wind" to "ms","pressure" to "mmhg"))app.settings.put(k,v)
  app.settings.put("interval",6);app.settings.put("notify",true)
  val raw=javaClass.getResource("/weather/live-short-102.json")!!.readText();val saved=System.currentTimeMillis()-3*3600000L;app.store.save(p,"short",Forecast.parse(raw,saved))
  val countryFile=File(app.filesDir,"catalogues-v2/keep-user-catalog-marker");countryFile.parentFile!!.mkdirs();countryFile.writeText("unchanged")
  assertEquals(4990,app.catalog.count("TJ"));val reopened=Storage(app)
  assertEquals(listOf(b.id,p.id),reopened.favorites().map { it.id });assertEquals(saved,reopened.forecast(p,"short")!!.saved)
  assertEquals(2,reopened.readableDatabase.version);val settings=Settings(app);assertEquals(6,settings.interval);assertEquals("tg",settings.string("language"));assertEquals("dark",settings.string("theme"));assertEquals("f",settings.string("temp"));assertTrue(settings.bool("notify"));assertEquals(p.id,settings.place()!!.id);assertEquals("unchanged",countryFile.readText());reopened.close()
 }
 @Test fun threeWidgetProvidersUseChosenCityAndSharedCacheWithoutHttp() {
  val p=Place("widget:103","Душанбе",38.55,68.78,"TJ");app.settings.setPlace("primary",p);app.settings.setPlace("widget_103",p)
  app.store.save(p,"short",Forecast.parse(javaClass.getResource("/weather/live-short-102.json")!!.readText(),System.currentTimeMillis()))
  val before=app.usage.stats().requests;val manager=AppWidgetManager.getInstance(app)
  val shadow=shadowOf(manager)
  for((size,cls) in listOf(SmallWidget::class.java,MediumWidget::class.java,LargeWidget::class.java).withIndex()) {
   val id=shadow.createWidget(cls,R.layout.widget_weather);app.settings.setPlace("widget_$id",p);Widgets.render(app,manager,id,size)
   val view=shadow.getViewFor(id);assertEquals(p.name,view.findViewById<TextView>(R.id.widget_city).text.toString());assertTrue(view.findViewById<View>(R.id.widget_root).contentDescription.contains("Цельсия"))
  }
  for(cls in listOf(SmallWidget::class.java,MediumWidget::class.java,LargeWidget::class.java))assertNotNull(app.packageManager.getReceiverInfo(ComponentName(app,cls),0))
  assertEquals(before,app.usage.stats().requests);assertEquals(p.id,app.settings.place("widget_103")!!.id)
 }
}

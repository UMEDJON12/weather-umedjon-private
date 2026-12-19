package com.umedjon.weather

import android.app.*
import android.appwidget.*
import android.content.*
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.*

object Widgets {
    private val classes=listOf(SmallWidget::class.java,MediumWidget::class.java,LargeWidget::class.java)
    fun places(c:Context):List<Place> {
        val s=Settings(c);val m=AppWidgetManager.getInstance(c)
        return classes.flatMap { cls->m.getAppWidgetIds(ComponentName(c,cls)).map { id->s.place("widget_$id")?:s.place() }.filterNotNull() }.distinctBy { it.key }
    }
    fun updateAll(base:Context) { val c=Localization.context(base);val m=AppWidgetManager.getInstance(c);classes.forEach { cls->m.getAppWidgetIds(ComponentName(c,cls)).forEach { render(c,m,it,when(cls) { SmallWidget::class.java->0;MediumWidget::class.java->1;else->2 }) } } }
    fun render(base:Context,m:AppWidgetManager,id:Int,size:Int) {
        val c=Localization.context(base);val s=Settings(c);val fmt=Presentation(c);val p=s.place("widget_$id")?:s.place()
        val f=p?.let { c.weatherApp.store.forecast(it,"short") }
        val view=RemoteViews(c.packageName,R.layout.widget_weather)
        view.setViewVisibility(R.id.widget_icon,if(f?.current?.number("weather_code")==null)android.view.View.GONE else android.view.View.VISIBLE)
        if(f!=null) {
            val icon=WeatherIcon(c).apply { onDark=true;code=f.current.number("weather_code")?.toInt()?:-1;night=f.current.number("is_day")==0.0 }
            val bitmap=android.graphics.Bitmap.createBitmap(100,100,android.graphics.Bitmap.Config.ARGB_8888)
            icon.layout(0,0,100,100);icon.draw(android.graphics.Canvas(bitmap));view.setImageViewBitmap(R.id.widget_icon,bitmap)
        }
        view.setTextViewText(R.id.widget_city,p?.let(fmt::placeName)?:c.getString(R.string.app_name))
        view.setTextViewText(R.id.widget_temp,if(f==null)c.getString(R.string.no_weather) else fmt.temp(f.current.number("temperature_2m")))
        view.setTextViewText(R.id.widget_condition,if(f==null)c.getString(R.string.widget_empty) else fmt.condition(f.current.number("weather_code")))
        val now=c.weatherApp.clock.instant()
        val daily=dailyRows(f,p?.let { c.weatherApp.store.forecast(it,"long") })
        val today=f?.let { now.atZone(it.zone).toLocalDate() }
        val day=daily.firstOrNull { it.date==today }
        fun details(spoken:Boolean):List<String> = if(f==null)emptyList() else buildList {
            if(size>=1) {
                day?.high?.let { add(c.getString(R.string.high)+" "+fmt.temp(it,spoken)) }
                day?.low?.let { add(c.getString(R.string.low)+" "+fmt.temp(it,spoken)) }
                add(fmt.updated(f))
            }
            if(!Policy.fresh(f.saved,now.toEpochMilli(),s.interval*3600000L))
                add(c.getString(R.string.stale,fmt.date(java.time.Instant.ofEpochMilli(f.saved),f.zone,"d MMM HH:mm")))
            if(size>=2) {
                f.current.number("wind_speed_10m")?.let { add(c.getString(R.string.wind)+" "+fmt.speed(it)) }
                daily.filter { today!=null&&it.date>today }.take(3).forEach { add(fmt.day(it.forecast,it.index,spoken)) }
            }
        }
        val details=details(false).joinToString("\n")
        view.setTextViewText(R.id.widget_details,details)
        view.setViewVisibility(R.id.widget_details,if(details.isEmpty())android.view.View.GONE else android.view.View.VISIBLE)
        val description=buildList {
            add(p?.let(fmt::placeName)?:c.getString(R.string.widget_empty))
            if(f==null)add(c.getString(R.string.no_weather)) else {
                add(fmt.temp(f.current.number("temperature_2m"),true))
                add(fmt.condition(f.current.number("weather_code")))
                addAll(details(true))
            }
            add(c.getString(R.string.source_short))
        }.joinToString(". ")
        view.setContentDescription(R.id.widget_root,description)
        val intent=Intent(c,MainActivity::class.java).apply { if(p!=null)putExtra("place",p.json().toString());flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP }
        view.setOnClickPendingIntent(R.id.widget_root,PendingIntent.getActivity(c,id,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        m.updateAppWidget(id,view)
    }
}
open class WeatherWidget:AppWidgetProvider() {
    override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray) {
        val pending=goAsync();CoroutineScope(Dispatchers.IO).launch { try { Widgets.updateAll(c) } finally { pending?.finish() } }
    }
    override fun onDeleted(c:Context,ids:IntArray) { val editor=Settings(c).prefs.edit();ids.forEach { editor.remove("widget_$it") };editor.apply() }
}
class SmallWidget:WeatherWidget()
class MediumWidget:WeatherWidget()
class LargeWidget:WeatherWidget()
class WidgetConfigActivity:AppCompatActivity() {
    override fun attachBaseContext(base:Context) { super.attachBaseContext(Localization.context(base)) }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state);setResult(RESULT_CANCELED)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window,false)
        val id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,AppWidgetManager.INVALID_APPWIDGET_ID)
        if(id==AppWidgetManager.INVALID_APPWIDGET_ID) { finish();return }
        val unit=resources.displayMetrics.density
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding((16*unit).toInt(),(12*unit).toInt(),(16*unit).toInt(),(20*unit).toInt()) }
        list.addView(TextView(this).apply { text=getString(R.string.widget_choose);textSize=24f })
        val scroll=ScrollView(this);scroll.addView(list);val safe=FrameLayout(this);safe.addView(scroll,FrameLayout.LayoutParams(-1,-1));WindowSafety.install(safe);setContentView(safe)
        val light=androidx.core.graphics.ColorUtils.calculateLuminance(com.google.android.material.color.MaterialColors.getColor(safe,com.google.android.material.R.attr.colorSurface))>0.5
        androidx.core.view.WindowCompat.getInsetsController(window,safe).apply { isAppearanceLightStatusBars=light;isAppearanceLightNavigationBars=light }
        CoroutineScope(Dispatchers.Main).launch {
            val places=withContext(Dispatchers.IO) { weatherApp.store.favorites() }
            val choices=listOf<Pair<String,Place?>>(getString(R.string.widget_default) to null)+places.map { Presentation(this@WidgetConfigActivity).location(it) to it }
            choices.forEach { (label,place)->list.addView(com.google.android.material.button.MaterialButton(this@WidgetConfigActivity).apply {
                text=label;setOnClickListener {
                    weatherApp.settings.setPlace("widget_$id",place)
                    CoroutineScope(Dispatchers.IO).launch { Widgets.updateAll(this@WidgetConfigActivity) }
                    setResult(RESULT_OK,Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id));finish()
                }
            }) }
        }
    }
}

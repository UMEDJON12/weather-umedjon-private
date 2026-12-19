package com.umedjon.weather

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import java.time.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

object Background {
    fun schedule(context:Context) {
        val s=Settings(context);val wm=WorkManager.getInstance(context)
        if(!s.bool("auto",true)&&!s.bool("notify")) { wm.cancelUniqueWork("weather-periodic-v1");return }
        val request=PeriodicWorkRequestBuilder<WeatherWorker>(s.interval.toLong(),TimeUnit.HOURS)
            .setInitialDelay(20,TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork("weather-periodic-v1",ExistingPeriodicWorkPolicy.UPDATE,request)
    }
}
class WeatherWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result {
        val app=applicationContext.weatherApp;val s=app.settings
        if(!s.bool("auto",true)&&!s.bool("notify"))return Result.success()
        val primary=s.place()
        val notificationPlace=s.place("notify_place")?:primary
        val places=buildList {
            if(s.bool("auto",true))primary?.let(::add)
            if(s.bool("notify"))notificationPlace?.let(::add)
            if(s.bool("auto",true))addAll(Widgets.places(applicationContext))
        }.distinctBy { it.weatherKey }.take(3)
        try {
            for(place in places) {
                val widgetOnly=place.weatherKey!=primary?.weatherKey&&
                    (!s.bool("notify")||place.weatherKey!=notificationPlace?.weatherKey)
                val result=app.repository.load(place,background=true,widgetOnly=widgetOnly)
                if(s.bool("notify")&&place.key==notificationPlace?.key&&result.error==null)result.forecast?.let { Alerts.check(applicationContext,place,it) }
            }
            Widgets.updateAll(applicationContext)
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { return Result.failure() }
        // Transient errors already have one bounded retry; periodic work provides the next opportunity.
        return Result.success()
    }
}
object Alerts {
    @Synchronized fun check(base:Context,p:Place,f:Forecast,now:Instant=Instant.now()) {
        val c=Localization.context(base);val s=Settings(c)
        if(!s.bool("notify"))return
        if(Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(c,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return
        if(!NotificationManagerCompat.from(c).areNotificationsEnabled())return
        val local=now.atZone(f.zone)
        if(s.bool("quiet",true)&&Policy.quiet(local.hour,s.int("quiet_start",22),s.int("quiet_end",7)))return
        if(!Policy.fresh(f.saved,now.toEpochMilli(),4*3600000L))return
        val fmt=Presentation(c);val events=mutableListOf<Pair<String,String>>()
        val hours=f.hourIndexes(now=now).filter { f.instant(f.hourly,"time",it)?.let { t->t>=now && t<=now.plusSeconds(12*3600) }==true }
        if(s.bool("notify_precip",true)) hours.firstOrNull { i -> (f.hourly.number("precipitation_probability",i)?:-1.0)>=s.int("rain_threshold",60) && ((f.hourly.number("precipitation",i)?:0.0)>=0.2||(f.hourly.number("snowfall",i)?:0.0)>=0.1) }?.let { i ->
            val snow=(f.hourly.number("snowfall",i)?:0.0)>=0.1;val t=f.instant(f.hourly,"time",i)!!
            val type=WeatherCondition.of(f.hourly.number("weather_code",i)?.toInt())
            val label=type?.takeIf { if(snow)it.art==WeatherArt.SNOW else it.art in listOf(WeatherArt.RAIN,WeatherArt.DRIZZLE,WeatherArt.ICE) }?.label
                ?:if(snow)R.string.snow else if((f.hourly.number("rain",i)?:0.0)>0)R.string.rain else R.string.precipitation
            events.add("precip:${p.key}:${t.atZone(f.zone).toLocalDate()}" to c.getString(R.string.notify_event,c.getString(label),fmt.date(t,f.zone,"d MMM HH:mm z")))
        }
        if(s.bool("notify_wind",true)) hours.firstOrNull { i -> maxOf(f.hourly.number("wind_speed_10m",i)?:0.0,f.hourly.number("wind_gusts_10m",i)?:0.0)>=s.int("wind_threshold",50) }?.let { i ->
            val t=f.instant(f.hourly,"time",i)!!;events.add("wind:${p.key}:${t.atZone(f.zone).toLocalDate()}" to c.getString(R.string.notify_event,c.getString(R.string.notify_wind),fmt.date(t,f.zone,"d MMM HH:mm z")))
        }
        if(s.bool("notify_temp",true)) {
            val rows=dailyRows(f,c.weatherApp.store.forecast(p,"long"))
            val today=rows.firstOrNull { it.date==local.toLocalDate() }
            if(today!=null) {
                val a=today.high;val b=rows.firstOrNull { it.date==today.date.plusDays(1) }?.high
                if(a!=null&&b!=null&&kotlin.math.abs(b-a)>=s.int("temp_threshold",10))events.add("temp:${p.key}:${local.toLocalDate().plusDays(1)}" to c.getString(if(b>=a)R.string.notify_warmer else R.string.notify_colder,fmt.tempDifference(kotlin.math.abs(b-a))))
            }
        }
        if(events.isEmpty())return
        val manager=c.getSystemService(NotificationManager::class.java)
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(NotificationChannel("forecast-v1",c.getString(R.string.notifications),NotificationManager.IMPORTANCE_DEFAULT))
        for((key,body) in events) {
            if(s.string("sent_$key").isNotEmpty())continue
            val intent=Intent(c,MainActivity::class.java).putExtra("place",p.json().toString()).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pending=PendingIntent.getActivity(c,key.hashCode(),intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification=NotificationCompat.Builder(c,"forecast-v1").setSmallIcon(R.drawable.ic_weather).setContentTitle(c.getString(R.string.notify_title,p.title(fmt.language))).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body+". "+c.getString(R.string.notify_note))).setContentIntent(pending).setAutoCancel(true).build()
            try { manager.notify(key.hashCode(),notification);s.put("sent_$key",now.toEpochMilli().toString()) } catch(_:SecurityException) { }
        }
        // Keep deduplication state bounded and avoid retaining a location history.
        val cutoff=now.toEpochMilli()-3*86400000
        val editor=s.prefs.edit();s.prefs.all.filterKeys { it.startsWith("sent_") }.forEach { (k,v)->if((v as? String)?.toLongOrNull()?.let { it<cutoff }!=false)editor.remove(k) };editor.apply()
    }
}

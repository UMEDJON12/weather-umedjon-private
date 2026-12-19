package com.umedjon.weather
import android.app.NotificationManager
import android.content.Context
import org.json.*
import java.time.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24])
class Alerts103Test {
 private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
 private val manager get()=app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
 @Before fun reset() { app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit();manager.cancelAll() }
 private fun forecast(now:Instant)=Forecast(JSONObject().put("timezone","Asia/Dushanbe").put("hourly",JSONObject().put("time",JSONArray(listOf(now.plusSeconds(3600).epochSecond))).put("precipitation_probability",JSONArray(listOf(90))).put("precipitation",JSONArray(listOf(3))).put("snowfall",JSONArray(listOf(0))).put("wind_speed_10m",JSONArray(listOf(70)))),now.toEpochMilli())
 @Test fun userForecastNotificationIsDeduplicatedAndHasCityAndForecastAttribution() {
  val now=Instant.parse("2026-11-04T07:00:00Z");val p=Place("alert:103","Кушониён",37.8,68.7);app.settings.put("notify",true);app.settings.put("quiet",false);app.settings.put("notify_wind",false);app.settings.put("notify_temp",false)
  Alerts.check(app,p,forecast(now),now);Alerts.check(app,p,forecast(now),now)
  val notifications=shadowOf(manager).allNotifications;assertEquals(1,notifications.size)
  assertTrue(notifications.single().extras.getCharSequence("android.title").toString().contains("Кушониён"));assertTrue(notifications.single().extras.getCharSequence("android.bigText").toString().contains(app.getString(R.string.notify_note)))
 }
 @Test fun disabledNotificationsQuietHoursAndDisabledCategoriesDoNotSend() {
  val now=Instant.parse("2026-11-03T18:30:00Z");val p=Place("alert:none","Place",37.8,68.7)
  Alerts.check(app,p,forecast(now),now);assertEquals(0,shadowOf(manager).allNotifications.size)
  app.settings.put("notify",true);Alerts.check(app,p,forecast(now),now);assertEquals(0,shadowOf(manager).allNotifications.size)
  app.settings.put("quiet",false);app.settings.put("notify_precip",false);app.settings.put("notify_wind",false);app.settings.put("notify_temp",false)
  Alerts.check(app,p,forecast(now),now);assertEquals(0,shadowOf(manager).allNotifications.size)
 }
}

package com.umedjon.weather
import android.graphics.*
import android.os.Looper
import android.content.Intent
import android.view.*
import android.widget.*
import androidx.core.view.*
import androidx.core.graphics.Insets
import com.google.android.material.button.MaterialButton
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.*
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="ru-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Render103Test {
 private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
 private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
 private fun idle() { repeat(35) { shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10) } }
 private fun draw(a:MainActivity,name:String,ime:Int=0,width:Int=360,height:Int=800) {
  val frame=a.findViewById<ViewGroup>(android.R.id.content);val root=frame.getChildAt(0)
  ViewCompat.dispatchApplyWindowInsets(root,WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(),Insets.of(0,32,0,0)).setInsets(WindowInsetsCompat.Type.navigationBars(),Insets.of(0,0,0,48)).setInsets(WindowInsetsCompat.Type.ime(),Insets.of(0,0,0,ime)).setVisible(WindowInsetsCompat.Type.ime(),ime>0).build())
  frame.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));frame.layout(0,0,width,height);idle()
  val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);frame.draw(Canvas(bitmap));File("build/qa/103").mkdirs();File("build/qa/103/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
  val group=root as ViewGroup;assertTrue(group.getChildAt(0).top>=32);assertTrue(group.getChildAt(group.childCount-1).bottom<=height-maxOf(48,ime))
 }
 private fun click(a:MainActivity,id:Int) { views(a.findViewById(android.R.id.content)).filterIsInstance<MaterialButton>().first { it.text.toString()==a.getString(id)||it.contentDescription?.toString()?.startsWith(a.getString(id))==true }.performClick();idle() }
 private fun launch()=run {
  app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit();app.settings.put("auto",false);app.clock=Clock.fixed(Instant.parse("2026-11-03T19:39:00Z"),ZoneOffset.UTC)
  val p=Place("render103","Душанбе",38.5598,68.7878,"TJ","04")
  app.store.save(p,"short",Forecast.parse(javaClass.getResource("/weather/live-short-102.json")!!.readText(),app.clock.millis()))
  Robolectric.buildActivity(MainActivity::class.java,Intent(app,MainActivity::class.java).putExtra("place",p.json().toString())).setup()
 }
 @Test fun lightHomeAndCompactHoursRenderOutsideBothSystemBars() {
  launch().use { c->val a=c.get();idle();draw(a,"home-light");click(a,R.string.all_hours);draw(a,"hourly-light") }
 }
 @Test @Config(qualifiers="ru-w360dp-h800dp-night-mdpi") fun darkCountriesAndHoursAreLegibleWithInsets() {
  launch().use { c->val a=c.get();idle();click(a,R.string.all_hours);draw(a,"hourly-dark");click(a,R.string.back);click(a,R.string.search);click(a,R.string.choose_country);draw(a,"countries-dark") }
 }
 @Test fun searchWithTwoHundredPercentFontImeAndLandscapeKeepsUsableViewport() {
  RuntimeEnvironment.setFontScale(2f)
  launch().use { c->val a=c.get();idle();click(a,R.string.search);val input=views(a.findViewById(android.R.id.content)).filterIsInstance<EditText>().single();input.setText("Ку");input.requestFocus();idle();draw(a,"search-font200-ime",300)
   val list=views(a.findViewById(android.R.id.content)).filterIsInstance<androidx.recyclerview.widget.RecyclerView>().single();assertTrue(list.height>40);assertTrue(input.hasFocus())
  }
 }
 @Test @Config(qualifiers="ru-w800dp-h360dp-land-mdpi") fun landscapeLayoutKeepsLastControlsOutsideNavigationBar() {
  launch().use { c->val a=c.get();idle();click(a,R.string.search);draw(a,"search-landscape",0,800,360);val list=views(a.findViewById(android.R.id.content)).filterIsInstance<androidx.recyclerview.widget.RecyclerView>().single();assertTrue(list.height>20) }
 }

}

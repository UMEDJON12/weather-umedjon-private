package com.umedjon.weather

import android.graphics.*
import android.os.Looper
import android.content.Intent
import android.view.*
import android.widget.*
import java.io.File
import java.time.*
import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.Shadows.shadowOf

/** A framework render, never presented as a screenshot from a physical device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="ru-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Render102Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    @Test fun compactHomeRendersWithRealCachedDataAndKeepsSectionOrder() {
        app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit();app.settings.put("auto",false)
        val p=Place("gn:1221874","Душанбе",38.5598,68.7878,"TJ","04",zone="Asia/Dushanbe")
        val raw=JSONObject(javaClass.getResource("/weather/live-short-102.json")!!.readText())
        app.store.save(p,"short",Forecast.parse(raw.toString(),System.currentTimeMillis()))
        val intent=Intent(app,MainActivity::class.java).putExtra("place",p.json().toString())
        Robolectric.buildActivity(MainActivity::class.java,intent).setup().use { controller->
            val a=controller.get();repeat(80) { shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10) }
            val root=a.findViewById<ViewGroup>(android.R.id.content)
            root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(800,View.MeasureSpec.EXACTLY));root.layout(0,0,360,800)
            val nodes=views(root);val strip=nodes.filterIsInstance<HoursStrip>().single();val hero=nodes.filterIsInstance<TextView>().first { it.text.toString().contains("°C") }
            val all=nodes.filterIsInstance<TextView>().first { it.text.toString()==a.getString(R.string.all_hours) }
            assertTrue(nodes.indexOf(hero)<nodes.indexOf(all));assertTrue(nodes.indexOf(all)<nodes.indexOf(strip))
            val bitmap=Bitmap.createBitmap(360,800,Bitmap.Config.ARGB_8888);root.draw(Canvas(bitmap));File("build/qa").mkdirs();File("build/qa/home-360.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            val inputButtons=nodes.filter { it.isClickable&&it.visibility==View.VISIBLE }
            inputButtons.forEach { v->assertTrue("unnamed ${v.javaClass}",!v.contentDescription.isNullOrBlank()||v is TextView&&!v.text.isNullOrBlank()) }
            assertTrue(strip.height<240)
        }
    }
    @Test fun largeFontSearchLeavesSpaceForResultsAndPreservesInputFocus() {
        RuntimeEnvironment.setFontScale(2f)
        app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit()
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller->
            val a=controller.get();val nodes=views(a.findViewById(android.R.id.content))
            nodes.filterIsInstance<com.google.android.material.button.MaterialButton>().first { it.contentDescription?.toString()==a.getString(R.string.search) }.performClick()
            repeat(40) { shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10) }
            val root=a.findViewById<ViewGroup>(android.R.id.content)
            root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(800,View.MeasureSpec.EXACTLY));root.layout(0,0,360,800)
            val input=views(root).filterIsInstance<EditText>().single();input.requestFocus();input.setText("Ку")
            repeat(40) { shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10) }
            root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(480,View.MeasureSpec.EXACTLY));root.layout(0,0,360,480)
            val recycler=views(root).filterIsInstance<androidx.recyclerview.widget.RecyclerView>().single()
            val bitmap=Bitmap.createBitmap(360,480,Bitmap.Config.ARGB_8888);root.draw(Canvas(bitmap));File("build/qa").mkdirs();File("build/qa/search-font200-keyboard.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            assertTrue("Results must remain reachable with large fonts and reduced keyboard viewport",recycler.height>40)
            assertTrue(input.hasFocus());assertSame(input,views(root).filterIsInstance<EditText>().single())

        }
    }

}

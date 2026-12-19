package com.umedjon.weather

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36],qualifiers="ru-w360dp-h800dp")
class Catalog102Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    @Before fun isolate() { app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit() }
    @Test fun allCountriesAndOneLetterPrefixesAndAliases() {
        assertEquals(250,app.catalog.countries.size)
        assertTrue(app.catalog.countries.any { it.code=="US" });assertTrue(app.catalog.countries.any { it.code=="RU" })
        for(q in listOf("К","Ку","Куш","Кушониён","Кушониен","Kushoniyon"))assertTrue(q,app.catalog.lookup("TJ",query=q).count>0)
        assertTrue(app.catalog.lookup("TJ",query="Душанбе").entries.any { it.place.id=="gn:1221874" })
        for(q in listOf("Бохтар","Куляб"))assertTrue(q,app.catalog.lookup("TJ",query=q).count>0)
        assertTrue(app.catalog.count("TJ")>=4989)
    }
    @Test fun hierarchyAndPaginationExposeEverySettlementWithoutDuplicates() {
        val root=app.catalog.lookup("TJ");assertTrue(root.entries.count { it.level==1 }>=5)
        val khatlon=root.entries.first { it.place.id=="gn:1347488" }
        val districts=app.catalog.lookup("TJ",khatlon.place.id);assertTrue(districts.count>10)
        val page=app.catalog.lookup("TJ",khatlon.place.id,allPlaces=true)
        assertTrue(page.count>1000);val ids=mutableSetOf<String>();var offset=0
        while(offset<page.count) { val p=app.catalog.lookup("TJ",khatlon.place.id,offset=offset,allPlaces=true);p.entries.forEach { assertTrue(ids.add(it.place.id));assertTrue(it.place.kind.startsWith("P")) };offset+=60 }
        assertEquals(page.count,ids.size)
    }
    private fun zip(cc:String,text:String,name:String):File=File(app.cacheDir,name).also { file->ZipOutputStream(file.outputStream()).use { it.putNextEntry(ZipEntry("$cc.txt"));it.write(text.toByteArray());it.closeEntry() } }
    private fun line(id:Int,name:String,fc:String,code:String,a1:String="01",a2:String="")=listOf(id,name,name,name,"55.75","37.61",fc,code,"RU","",a1,a2,"","","100","","","Europe/Moscow","2026-11-03").joinToString("\t")+"\n"
    @Test fun atomicCountryInstallRetainsPreviousCatalogueOnInvalidOrCancelledImport()=runBlocking {
        val file=zip("RU",line(1,"Область","A","ADM1")+line(2,"Район","A","ADM2",a2="02")+line(3,"Москва","P","PPL",a2="02"),"country-good.zip")
        assertEquals(3,app.catalog.installArchive("RU",file))
        assertEquals(1,app.catalog.lookup("RU",query="Мо").count)
        assertEquals("gn:2",app.catalog.lookup("RU",query="Москва").entries.single().parent)
        val broken=File(app.cacheDir,"broken.zip").apply { writeText("corrupt") }
        try { app.catalog.installArchive("RU",broken);fail("corrupt import accepted") }catch(_:Exception){}
        assertEquals(3,Catalog(app).count("RU"))
        try { app.catalog.installArchive("RU",file) { throw kotlinx.coroutines.CancellationException() };fail("cancel not honoured") }catch(_:kotlinx.coroutines.CancellationException){}
        assertEquals(1,Catalog(app).lookup("RU",query="М").count)
        assertTrue(app.catalog.lookup("TJ",query="Москва").entries.none { it.place.id=="gn:3"||it.place.country!="TJ" })
    }
    @Test fun realGeoNamesCountryArchiveWorksOfflineAfterReopening()=runBlocking {
        val archive=File(app.cacheDir,"SM-real.zip");javaClass.getResourceAsStream("/geonames/SM.zip")!!.use { input->archive.outputStream().use { input.copyTo(it) } }
        val count=app.catalog.installArchive("SM",archive);assertTrue(count>10)
        val reopened=Catalog(app);assertEquals(count,reopened.count("SM"));assertTrue(reopened.lookup("SM",query="San").count>0)
        assertTrue(reopened.lookup("SM",allPlaces=true).entries.all { it.place.country=="SM" })
    }
    @Test fun RussianSpeechUsesSingularFewManyAndFractionalUnits() {
        val f=Presentation(app)
        assertEquals("1 градус Цельсия",f.temp(1.0,true));assertEquals("2 градуса Цельсия",f.temp(2.0,true));assertEquals("5 градусов Цельсия",f.temp(5.0,true));assertEquals("21 градус Цельсия",f.temp(21.0,true))
        assertEquals("2,5 миллиметра",f.mm(2.5));assertEquals("1 процент",f.pct(1.0))
    }
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    @Test fun shortQueryDoesNotRebuildInputOrDismissKeyboardFocus() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller->
            val a=controller.get();val model=ViewModelProvider(a)[WeatherModel::class.java];model.route="search"
            shadowMain()
            val screen=controller.get();val edit=views(screen.findViewById(android.R.id.content)).filterIsInstance<EditText>().firstOrNull()
            // Recreate semantics differ across SDKs; test picker directly in the same native activity.
            val picker=LocationPicker(screen,screen.lifecycleScope,model,{}, {}, {}, {})
            screen.setContentView(picker)
            val input=views(picker).filterIsInstance<EditText>().first();input.requestFocus();input.setText("К");shadowMain();val same=views(picker).filterIsInstance<EditText>().first()
            assertSame(input,same);assertTrue(input.hasFocus());picker.close()
        }
    }
    private fun shadowMain()=org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
}

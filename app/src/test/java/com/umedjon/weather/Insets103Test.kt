package com.umedjon.weather
import android.content.Context
import android.graphics.Color
import android.view.*
import android.widget.*
import androidx.core.graphics.Insets
import androidx.core.graphics.ColorUtils
import androidx.core.view.*
import com.google.android.material.button.MaterialButton
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,35,36],qualifiers="ru-w360dp-h800dp")
class Insets103Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    @Before fun reset() { app.settings.prefs.edit().clear().putBoolean("updates_auto",false).commit() }
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun insets(bottom:Int,keyboard:Int=0):WindowInsetsCompat {
        if(android.os.Build.VERSION.SDK_INT<30)return WindowInsetsCompat.Builder().setSystemWindowInsets(Insets.of(0,32,0,maxOf(bottom,keyboard))).setStableInsets(Insets.of(0,32,0,bottom)).build()
        return WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(),Insets.of(0,32,0,0)).setInsets(WindowInsetsCompat.Type.navigationBars(),Insets.of(0,0,0,bottom)).setInsets(WindowInsetsCompat.Type.ime(),Insets.of(0,0,0,keyboard)).setVisible(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars(),true).setVisible(WindowInsetsCompat.Type.ime(),keyboard>0).build()
    }
    @Test fun persistentRootKeepsBarsAcrossScreenChangesAndDoesNotDoubleIme() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller->
            val a=controller.get();val content=a.findViewById<ViewGroup>(android.R.id.content);val root=content.getChildAt(0) as ViewGroup
            ViewCompat.dispatchApplyWindowInsets(root,insets(48));assertEquals(32,root.paddingTop);assertEquals(48,root.paddingBottom)
            val settings=views(root).filterIsInstance<MaterialButton>().first { it.contentDescription?.toString()==a.getString(R.string.settings) };settings.performClick()
            assertSame(root,content.getChildAt(0));assertEquals(32,root.paddingTop);assertEquals(48,root.paddingBottom)
            ViewCompat.dispatchApplyWindowInsets(root,insets(48,300));assertEquals(300,root.paddingBottom)
            ViewCompat.dispatchApplyWindowInsets(root,insets(48,300));assertEquals(300,root.paddingBottom)
            ViewCompat.dispatchApplyWindowInsets(root,insets(24));assertEquals(24,root.paddingBottom)
            root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(800,View.MeasureSpec.EXACTLY));root.layout(0,0,360,800)
            assertTrue(root.getChildAt(0).top>=32);assertTrue(root.getChildAt(root.childCount-1).bottom<=776)
        }
    }
    @Test @Config(sdk=[35,36]) fun landscapeCutoutAndGestureInsetsReplaceRatherThanAccumulate() {
        val root=LinearLayout(app);WindowSafety.install(root)
        val i=WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.displayCutout(),Insets.of(47,0,0,0)).setInsets(WindowInsetsCompat.Type.navigationBars(),Insets.of(0,0,0,24)).build()
        ViewCompat.dispatchApplyWindowInsets(root,i);assertEquals(47,root.paddingLeft);assertEquals(24,root.paddingBottom)
        ViewCompat.dispatchApplyWindowInsets(root,insets(48));assertEquals(0,root.paddingLeft);assertEquals(32,root.paddingTop)
    }
    private fun contrast(a:MainActivity) {
        fun color(attr:Int)=a.obtainStyledAttributes(intArrayOf(attr)).let { x->val c=x.getColor(0,Color.TRANSPARENT);x.recycle();c }
        val surface=color(com.google.android.material.R.attr.colorSurface)
        assertTrue(ColorUtils.calculateContrast(color(com.google.android.material.R.attr.colorOnSurface),surface)>=4.5)
        assertTrue(ColorUtils.calculateContrast(color(com.google.android.material.R.attr.colorOnSurfaceVariant),surface)>=4.5)
        assertTrue(ColorUtils.calculateContrast(color(com.google.android.material.R.attr.colorOnPrimary),color(com.google.android.material.R.attr.colorPrimary))>=4.5)
    }
    @Test fun lightThemeMeetsContrastForTextAndButtons() { Robolectric.buildActivity(MainActivity::class.java).setup().use { contrast(it.get()) } }
    @Test @Config(qualifiers="ru-w360dp-h800dp-night") fun darkCountryRowsMeetContrastAndHaveNamedNativeControls() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller->
            val a=controller.get();contrast(a)
            val adapter=PickerAdapter();val parent=LinearLayout(a);val holder=adapter.onCreateViewHolder(parent,0)
            adapter.submit(listOf(PickerItem("TJ","Таджикистан") {}));adapter.onBindViewHolder(holder,0)
            val x=a.obtainStyledAttributes(intArrayOf(com.google.android.material.R.attr.colorSurface));val bg=x.getColor(0,0);x.recycle()
            assertTrue(ColorUtils.calculateContrast(holder.button.currentTextColor,bg)>=4.5);assertEquals("Таджикистан",holder.button.contentDescription)
        }
    }
}

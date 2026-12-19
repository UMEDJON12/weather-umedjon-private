package com.umedjon.weather

import android.content.Intent
import android.os.Build
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36],qualifiers="ru-w360dp-h800dp")
class Features107Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    private val place=Place("test:107","Душанбе",38.56,68.77)
    private val raw get()=javaClass.getResource("/weather/live-short-102.json")!!.readText()

    @Before fun reset() {
        app.settings.prefs.edit().clear().putBoolean("auto",false).putBoolean("updates_auto",false).commit()
        app.store.writableDatabase.delete("favorites",null,null)
    }

    private fun descendants(v:View):List<View> =
        listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()

    @Test fun liveMasterDefaultsOffAndRestoresIndependentOptions() {
        val s=app.settings
        val scene=LiveScene(61,false,0.0)
        assertEquals("off",LivePolicy.animation(s))
        assertFalse(LivePolicy.sound(s,scene))
        s.put("live_enabled",true)
        assertEquals("low",LivePolicy.animation(s))
        assertFalse(LivePolicy.sound(s,scene))
        s.put("live_sound",true)
        s.put("live_animation",false)
        assertTrue(LivePolicy.sound(s,scene))
        assertEquals("off",LivePolicy.animation(s))
        s.put("live_enabled",false)
        assertFalse(LivePolicy.sound(s,scene))
        s.put("live_enabled",true)
        val restored=Settings(app)
        assertTrue(LivePolicy.sound(restored,scene))
        assertEquals("off",LivePolicy.animation(restored))
        s.put("live_animation",true)
        s.put("live_sound",false)
        assertEquals("low",LivePolicy.animation(s))
        assertFalse(LivePolicy.sound(s,scene))
    }

    @Test fun allWmoScenesNightAndStaleDataChooseHonestAtmosphere() {
        val screen=Robolectric.buildActivity(android.app.Activity::class.java).setup()
        for(code in listOf(0,1,2,3,45,48,51,53,55,56,57,61,63,65,66,67,71,73,75,77,80,81,82,85,86,95,96,97,99)) {
            val scene=LiveScene(code,false,5.0)
            assertNotNull(scene.condition)
            assertNotNull(scene.sound)
            val view=WeatherBackdrop(screen.get())
            screen.get().setContentView(view)
            view.layout(0,0,400,800);view.active(true)
            view.update(code,"low",false,false)
            view.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(400,800,android.graphics.Bitmap.Config.ARGB_8888)))
            assertFalse(view.isFocusable)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO,view.importantForAccessibility)
            view.active(false)
        }
        screen.pause().stop().destroy()
        assertEquals(R.raw.nature_birds,LiveScene(0,false,0.0).sound)
        assertEquals(R.raw.nature_wind,LiveScene(0,true,0.0).sound)
        assertEquals(R.raw.nature_storm,LiveScene(95,false,0.0).sound)
        assertEquals(R.raw.nature_wind,LiveScene(75,false,0.0).sound)
        assertNull(LiveScene(-1,false,0.0).sound)
        val time=Instant.parse("2026-11-06T12:00:00Z").toEpochMilli()
        assertNull(LiveScene.from(Forecast.parse(raw,time-5*Policy.HOUR),time))
        assertNotNull(LiveScene.from(Forecast.parse(raw,time),time))
    }

    @Test fun favoriteHeaderControlsCurrentCityAndLowerButtonOpensList() {
        app.settings.setPlace("primary",place);app.settings.setPlace("last",place)
        app.store.save(place,"short",Forecast.parse(raw,System.currentTimeMillis()))
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        fun root()=a.findViewById<ViewGroup>(android.R.id.content)
        val add=descendants(root()).single { it.contentDescription==a.getString(R.string.favorite_add) }
        assertEquals("",(add as TextView).text.toString())
        add.performClick()
        repeat(20) { Thread.sleep(20);shadowOf(Looper.getMainLooper()).idle() }
        assertTrue(app.store.favorite(place))
        assertEquals(a.getString(R.string.favorite_remove),add.contentDescription)
        assertTrue(descendants(root()).none { it is TextView&&it.text==a.getString(R.string.favorite_add) })
        descendants(root()).filterIsInstance<TextView>().single { it.text==a.getString(R.string.favorites) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(descendants(root()).filterIsInstance<TextView>().any { it.text.contains("Душанбе") })
        controller.pause().stop().destroy()
    }

    @Test fun voiceResultUpdatesOnlySearchTextAndCancelKeepsIt() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=controller.get()
        val model=ViewModelProvider(a,ViewModelProvider.AndroidViewModelFactory(app))[WeatherModel::class.java]
        fun root()=a.findViewById<ViewGroup>(android.R.id.content)
        descendants(root()).single { it.contentDescription==a.getString(R.string.search) }.performClick()
        val voice=descendants(root()).single { it.contentDescription==a.getString(R.string.voice_search) }
        voice.performClick()
        val request=shadowOf(a).nextStartedActivityForResult
        assertEquals(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH,request.intent.action)
        assertEquals("ru-RU",request.intent.getStringExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE))
        val result=Intent().putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS,arrayListOf("Кушониён"))
        shadowOf(a).receiveResult(request.intent,android.app.Activity.RESULT_OK,result)
        assertEquals("Кушониён",model.query)
        assertNull(model.state.value.place)
        voice.performClick()
        val cancelled=shadowOf(a).nextStartedActivityForResult
        shadowOf(a).receiveResult(cancelled.intent,android.app.Activity.RESULT_CANCELED,null)
        assertEquals("Кушониён",model.query)
        voice.performClick()
        val failed=shadowOf(a).nextStartedActivityForResult
        shadowOf(a).receiveResult(failed.intent,android.speech.RecognizerIntent.RESULT_AUDIO_ERROR,null)
        assertEquals("Кушониён",model.query)
        assertTrue(descendants(root()).filterIsInstance<TextView>().any { it.text==a.getString(R.string.voice_failed) })
        controller.pause().stop().destroy()
    }

    @Test fun audioFocusVolumeAndForegroundLifecycleAreHonored() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider {
            org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(28_000,0)
        }
        val manager=app.getSystemService(android.media.AudioManager::class.java)
        val engine=NatureAudio(app)
        fun player():android.media.MediaPlayer? {
            var type:Class<*>?=engine.javaClass
            while(type!=null) {
                val field=runCatching { type.getDeclaredField("player") }.getOrNull()
                if(field!=null) { field.isAccessible=true;return field.get(engine) as? android.media.MediaPlayer }
                type=type.superclass
            }
            return null
        }
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
        val media=player()!!
        assertTrue(media.isPlaying)
        val initial=shadowOf(media).leftVolume
        val request=shadowOf(manager).lastAudioFocusRequest
        val listener=request.listener
        // The shareable request must not ask the system to pause the ducked app.
        assertEquals(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            if(Build.VERSION.SDK_INT>=26)request.audioFocusRequest.focusGain else request.durationHint)
        listener.onAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
        assertTrue(media.isPlaying)
        assertTrue(shadowOf(media).leftVolume<initial)
        listener.onAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_GAIN)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
        assertTrue(media.isPlaying)
        assertEquals(initial,shadowOf(media).leftVolume,1e-6f)
        app.settings.put("live_volume",60)
        engine.settingsChanged()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
        assertTrue(media.isPlaying)
        assertTrue(shadowOf(media).leftVolume>initial)
        app.settings.put("live_sound",false)
        engine.settingsChanged()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
        assertNull(player())
        app.settings.put("live_sound",true)
        engine.settingsChanged()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
        engine.active(false)
        assertNull(player())
        engine.close()
    }

    @Test fun natureSoundResourcesExistAndLifecycleReleasesPlayer() {
        for(id in listOf(R.raw.nature_birds,R.raw.nature_wind,R.raw.nature_rain,R.raw.nature_storm)) {
            app.resources.openRawResource(id).use { assertEquals('O'.code,it.read());assertEquals('g'.code,it.read()) }
        }
        val audio=NatureAudio(app)
        audio.update(LiveScene(61,false,0.0))
        audio.active(true)
        audio.active(false)
        audio.close()
    }
}

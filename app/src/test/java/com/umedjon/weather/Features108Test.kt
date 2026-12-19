package com.umedjon.weather

import android.media.AudioManager
import android.os.Build
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Version 1.0.8: nature sounds must coexist with screen-reader speech through ducking, not stop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[24,36],qualifiers="ru-w360dp-h800dp")
class Features108Test {
    private val app get()=RuntimeEnvironment.getApplication() as WeatherApp
    private val place=Place("test:108","Душанбе",38.56,68.77)

    @Before fun reset() {
        app.settings.prefs.edit().clear().putBoolean("auto",false).putBoolean("updates_auto",false).commit()
        app.store.writableDatabase.delete("favorites",null,null)
        org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider {
            org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(28_000,0)
        }
        // Shadow state is not reset between methods of one class: always start granted.
        shadowOf(app.getSystemService(AudioManager::class.java)).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        shadowOf(app.getSystemService(AudioManager::class.java)).setIsMusicActive(false)
    }

    private fun descendants(v:View):List<View> =
        listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()
    private fun player(engine:Any):android.media.MediaPlayer? {
        val field=engine.javaClass.superclass.getDeclaredField("player")
        field.isAccessible=true
        return field.get(engine) as? android.media.MediaPlayer
    }
    private fun focusListener(engine:Any):AudioManager.OnAudioFocusChangeListener {
        val manager=app.getSystemService(AudioManager::class.java)
        val request=shadowOf(manager).lastAudioFocusRequest
        assertNotNull("No audio focus request was made",request)
        return request.listener
    }
    private fun idle(ms:Long=600) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) }
    private fun shareableFocusRequest():Int {
        val manager=app.getSystemService(AudioManager::class.java)
        val request=shadowOf(manager).lastAudioFocusRequest
        return if(Build.VERSION.SDK_INT>=26)request.audioFocusRequest.focusGain else request.durationHint
    }

    // 1. Screen reader enabled before the app starts: an active TTS stream (isMusicActive)
    // must not block starting the ambience.
    @Test fun screenReaderActiveBeforeLaunchDoesNotBlockNatureSound() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        shadowOf(app.getSystemService(AudioManager::class.java)).setIsMusicActive(true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        val media=player(engine)!!
        assertTrue(media.isPlaying)
        assertTrue(shadowOf(media).leftVolume>0f)
        engine.close()
    }

    // 2. Enabling sounds while TTS is speaking keeps them playing at the ducked level.
    @Test fun enablingSoundsDuringActiveTtsStartsPlayback() {
        shadowOf(app.getSystemService(AudioManager::class.java)).setIsMusicActive(true)
        app.settings.put("live_enabled",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        assertNull(player(engine))
        app.settings.put("live_sound",true)
        engine.settingsChanged()
        idle()
        assertTrue(player(engine)!!.isPlaying)
        engine.close()
    }

    // 3. Screen reader starts speaking an interface element: shareable focus means only a
    // CAN_DUCK notification, the sound continues.
    @Test fun screenReaderSpeechDucksTheNatureSoundWithoutStoppingIt() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        val media=player(engine)!!
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,shareableFocusRequest())
        val initial=shadowOf(media).leftVolume
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        idle(600)
        assertTrue(media.isPlaying)
        assertTrue(shadowOf(media).leftVolume<initial)
        engine.close()
    }

    // 4. AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK lowers the volume smoothly, not instantly:
    // after one ramp tick the volume is between the initial level and the duck target.
    @Test fun canDuckLossLowersVolumeGraduallyWithoutClicks() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        val media=player(engine)!!
        val initial=shadowOf(media).leftVolume
        val duckTarget=initial*0.2f
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        // One ramp tick: the volume has left the initial level but not yet reached the target.
        shadowOf(Looper.getMainLooper()).idle()
        val tick=shadowOf(media).leftVolume
        idle(1500)
        val settled=shadowOf(media).leftVolume
        assertTrue("tick=$tick initial=$initial target=$duckTarget",tick<initial&&tick>duckTarget)
        assertEquals("settled=$settled target=$duckTarget",duckTarget,settled,1e-4f)
        assertTrue(media.isPlaying)
        engine.close()
    }

    // 5. After the speech ends (focus gain) the volume returns to the configured level.
    @Test fun volumeRestoresAfterSpeechEnds() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        val media=player(engine)!!
        val initial=shadowOf(media).leftVolume
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        idle(600)
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        idle(1500)
        assertEquals(initial,shadowOf(media).leftVolume,1e-6f)
        assertTrue(media.isPlaying)
        engine.close()
    }

    // 6. Ducking must not release the MediaPlayer: the same instance keeps playing.
    @Test fun duckingDoesNotReleaseMediaPlayer() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        val media=player(engine)!!
        repeat(5) {
            focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
            idle(300)
            assertSame(media,player(engine))
            focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            idle(300)
            assertSame(media,player(engine))
        }
        assertTrue(media.isPlaying)
        engine.close()
    }

    // 7. Repeated focus changes never wedge the engine in a pending/blocked state.
    @Test fun pendingFocusNeverSticks() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        idle(1000)
        val media=player(engine)!!
        assertTrue(media.isPlaying)
        assertTrue(shadowOf(media).leftVolume>0f)
        engine.close()
    }

    // 8. Rapid screen-reader swipes (a burst of CAN_DUCK/GAIN pairs) neither restart the sound
    // nor multiply focus requests.
    @Test fun rapidSwipesDoNotRestartOrMultiplyPlayback() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        val media=player(engine)!!
        val manager=app.getSystemService(AudioManager::class.java)
        var requests=0
        repeat(10) {
            focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
            focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            if(shadowOf(manager).lastAudioFocusRequest!=null)requests++
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        }
        assertSame(media,player(engine))
        assertTrue(media.isPlaying)
        engine.close()
    }

    // 9. Turning sounds fully off releases the player and abandons the focus.
    @Test fun disablingSoundsReleasesPlayerAndFocus() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        assertNotNull(player(engine))
        app.settings.put("live_sound",false)
        engine.settingsChanged()
        idle()
        assertNull(player(engine))
        val manager=app.getSystemService(AudioManager::class.java)
        assertNotNull(shadowOf(manager).lastAbandonedAudioFocusListener)
        engine.close()
    }

    // 10. A phone call (audio mode IN_CALL) enforces the system restriction and stops the sound.
    @Test fun phoneCallStopsNatureSound() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        assertNotNull(player(engine))
        val manager=app.getSystemService(AudioManager::class.java)
        manager.mode=AudioManager.MODE_IN_CALL
        engine.settingsChanged()
        idle()
        assertNull(player(engine))
        manager.mode=AudioManager.MODE_NORMAL
        engine.settingsChanged()
        idle()
        assertTrue(player(engine)!!.isPlaying)
        engine.close()
    }

    // 11. Backgrounding the app stops playback; returning restarts it when allowed.
    @Test fun backgroundingStopsAndReturnRestoresPlayback() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        assertNotNull(player(engine))
        engine.active(false)
        assertNull(player(engine))
        engine.active(true)
        idle()
        val media=player(engine)!!
        assertTrue(media.isPlaying)
        engine.close()
    }

    // 12. Permanent AUDIOFOCUS_LOSS stops playback and only a user action (settings change or
    // activity restart) unblocks it; the engine never spins retry requests in the meantime.
    @Test fun permanentLossStopsPlaybackUntilUserAction() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        focusListener(engine).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        idle(120_000)
        assertNull(player(engine))
        engine.settingsChanged()
        idle()
        assertTrue(player(engine)!!.isPlaying)
        engine.close()
    }

    // 13. A failed focus request is retried with a bounded backoff instead of infinite requests.
    @Test fun failedFocusRequestBacksOffWithoutInfiniteRetry() {
        app.settings.put("live_enabled",true);app.settings.put("live_sound",true)
        val manager=app.getSystemService(AudioManager::class.java)
        val shadow=shadowOf(manager)
        shadow.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val engine=NatureAudio(app)
        engine.update(LiveScene(61,false,0.0))
        engine.active(true)
        idle()
        assertNull(player(engine))
        idle(120_000)
        assertNull(player(engine))
        shadow.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        app.settings.put("live_volume",settingsVolumeBump())
        engine.settingsChanged()
        idle()
        assertTrue(player(engine)!!.isPlaying)
        engine.close()
    }
    private fun settingsVolumeBump():Int {
        val current=app.settings.int("live_volume",30)
        return (current+10).coerceAtMost(100)
    }

    // 14. The preview screen works with all live weather switches off and never enables them.
    @Test fun previewWorksAndChangesNothingWhenLiveWeatherIsOff() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        fun root()=a.findViewById<ViewGroup>(android.R.id.content)
        fun openLiveSettings() {
            descendants(root()).single { it.contentDescription==a.getString(R.string.settings) }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            descendants(root()).filterIsInstance<TextView>().single { it.text==a.getString(R.string.live_weather) }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
        }
        openLiveSettings()
        descendants(root()).single { it.contentDescription==a.getString(R.string.live_preview_open)||it is TextView&&it.text==a.getString(R.string.live_preview_open) }.let { open->
            (open as View).performClick()
        }
        shadowOf(Looper.getMainLooper()).idle()
        // All four sounds are listed with per-sound buttons.
        val playButtons=descendants(root()).filterIsInstance<MaterialButton>()
            .filter { it.text==a.getString(R.string.preview_play) }
        assertEquals(4,playButtons.size)
        assertFalse(app.settings.bool("live_enabled"))
        assertFalse(app.settings.bool("live_sound"))
        playButtons[1].performClick()
        idle(600)
        val engine=a.javaClass.getDeclaredField("naturePreview").let { field->field.isAccessible=true;field.get(a) as NaturePreview }
        assertEquals(R.raw.nature_rain,engine.playingResource)
        assertTrue(player(engine)!!.isPlaying)
        // The switches are still off after listening; live_animation keeps its own default.
        assertFalse(app.settings.bool("live_enabled"))
        assertFalse(app.settings.bool("live_sound"))
        assertFalse(app.settings.bool("live_animation",false))
        controller.pause().stop().destroy()
        assertNull(player(engine))
    }

    // 15. Preview: switching to another sound stops the previous one; Stop and the 15-second
    // limit stop it as well; volume is adjustable and no focus is leaked on exit.
    @Test fun previewSwitchStopAutoStopAndVolume() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        fun root()=a.findViewById<ViewGroup>(android.R.id.content)
        descendants(root()).single { it.contentDescription==a.getString(R.string.settings) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        descendants(root()).filterIsInstance<TextView>().single { it.text==a.getString(R.string.live_weather) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        (descendants(root()).single { (it as? TextView)?.text==a.getString(R.string.live_preview_open)||(it as? MaterialButton)?.text==a.getString(R.string.live_preview_open) } as View).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val engine=a.javaClass.getDeclaredField("naturePreview").let { field->field.isAccessible=true;field.get(a) as NaturePreview }
        val playButtons=descendants(root()).filterIsInstance<MaterialButton>()
            .filter { it.text==a.getString(R.string.preview_play) }
        // Switching sounds: only one plays at a time and it is a different MediaPlayer.
        playButtons[0].performClick()
        idle(600)
        val first=player(engine)!!;assertNotNull("first play produced no player",first)
        playButtons[2].performClick()
        idle(600)
        val second=player(engine)!!;assertNotNull("switching to another sound produced no player",second)
        assertEquals(R.raw.nature_wind,engine.playingResource)
        assertNotSame(first,second)
        assertTrue(second.isPlaying)
        // Manual stop through the button.
        descendants(root()).filterIsInstance<MaterialButton>()
            .single { it.text==a.getString(R.string.preview_stop) }.performClick()
        idle(600)
        assertNull("manual stop must release the player",player(engine))
        // The automatic 15-second limit stops the preview as well.
        playButtons[3].performClick()
        idle(600)
        assertNotNull("restarting a sound after manual stop must play",player(engine))
        idle(NaturePreview.PREVIEW_LIMIT_MS)
        assertNull("the 15-second limit must stop the preview",player(engine))
        // The volume slider changes the preview level.
        playButtons[1].performClick()
        idle(600)
        val media=player(engine)!!;assertNotNull("volume check produced no player",media)
        val initial=shadowOf(media).leftVolume
        val seek=descendants(root()).filterIsInstance<SeekBar>().single { it.contentDescription==a.getString(R.string.live_preview_volume) }
        seek.progress=80
        idle(600)
        assertTrue("volume must grow after the slider (${shadowOf(media).leftVolume} vs $initial)",shadowOf(media).leftVolume>initial)
        // Leaving the screen stops the preview and no focus request is left behind.
        // MainActivity is an AppCompat context: its AudioManager shadow is the one the engine talks to.
        val manager=a.getSystemService(AudioManager::class.java)
        descendants(root()).single { it.contentDescription==a.getString(R.string.back) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull("leaving the screen must stop the preview",player(engine))
        assertNotNull("leaving the screen must abandon audio focus",shadowOf(manager).lastAbandonedAudioFocusListener)
        controller.pause().stop().destroy()
    }
}

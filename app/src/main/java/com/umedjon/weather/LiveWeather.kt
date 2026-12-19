package com.umedjon.weather

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

data class LiveScene(val code:Int,val night:Boolean,val wind:Double,val expires:Long=Long.MAX_VALUE) {
    val condition get()=WeatherCondition.of(code)
    val sound:Int? get()=when(condition?.art) {
        WeatherArt.DRIZZLE,WeatherArt.RAIN,WeatherArt.ICE->R.raw.nature_rain
        WeatherArt.STORM,WeatherArt.HAIL->R.raw.nature_storm
        WeatherArt.SNOW->R.raw.nature_wind
        WeatherArt.CLEAR,WeatherArt.PARTLY->if(night||wind>=20)R.raw.nature_wind else R.raw.nature_birds
        WeatherArt.CLOUD,WeatherArt.FOG->R.raw.nature_wind
        else->null
    }
    companion object {
        fun from(f:Forecast?,now:Long=System.currentTimeMillis()):LiveScene? {
            if(f==null||!Policy.fresh(f.saved,now,4*Policy.HOUR))return null
            val code=f.current.number("weather_code")?.toInt()?:return null
            val day=f.current.number("is_day")?:return null
            if(WeatherCondition.of(code)==null||day !in listOf(0.0,1.0))return null
            return LiveScene(code,day==0.0,f.current.number("wind_speed_10m")?:0.0,f.saved+4*Policy.HOUR)
        }
    }
}

object LivePolicy {
    fun animation(settings:Settings)=if(settings.bool("live_enabled")&&settings.bool("live_animation",true))
        settings.string("weather_animation","low") else "off"
    fun sound(settings:Settings,scene:LiveScene?)=
        settings.bool("live_enabled")&&settings.bool("live_sound")&&scene?.sound!=null
}

/** Every nature sound the live weather can actually use, with its user-facing caption. */
object NatureSounds {
    class Entry(val resource:Int,val title:Int,val summary:Int)
    private val order=listOf(R.raw.nature_birds,R.raw.nature_rain,R.raw.nature_wind,R.raw.nature_storm)
    private val titles=mapOf(
        R.raw.nature_birds to R.string.nature_birds_title,
        R.raw.nature_rain to R.string.nature_rain_title,
        R.raw.nature_wind to R.string.nature_wind_title,
        R.raw.nature_storm to R.string.nature_storm_title)
    private val summaries=mapOf(
        R.raw.nature_birds to R.string.nature_birds_summary,
        R.raw.nature_rain to R.string.nature_rain_summary,
        R.raw.nature_wind to R.string.nature_wind_summary,
        R.raw.nature_storm to R.string.nature_storm_summary)
    /** Derived from LiveScene itself, so a sound wired into a weather condition always appears here. */
    val entries:List<Entry> by lazy {
        val used=mutableSetOf<Int>()
        for(code in 0..99)for(night in listOf(false,true))for(wind in listOf(0.0,30.0))
            LiveScene(code,night,wind).sound?.let(used::add)
        (order.filter(used::contains)+used.filter { it !in order }).map { res->
            Entry(res,titles[res]?:R.string.nature_extra_title,summaries[res]?:R.string.nature_extra_summary)
        }
    }
}

/**
 * One foreground nature sound owner with screen-reader-friendly audio focus.
 *
 * The app asks for shareable focus (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK) instead of permanent
 * exclusive focus: while the ambience plays, a screen reader that starts speaking only makes the
 * system lower this app's volume, its speech is never interrupted by this request, and no
 * setWillPauseWhenDucked(true) opts out of the system ducking. On AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
 * the player keeps playing at a fraction of its level; only an exclusive transient loss pauses it,
 * and only a permanent loss, a failing request or a non-normal audio mode (a phone call) stops it.
 */
internal abstract class NaturePlayback(private val context:Context) {
    protected val audio=context.getSystemService(AudioManager::class.java)
    private val power=context.getSystemService(PowerManager::class.java)
    protected val handler=Handler(Looper.getMainLooper())
    private val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    protected var player:MediaPlayer?=null
    protected var resource:Int?=null
    protected var prepared=false
    protected var foreground=false
    protected var focused=false
    private var pendingGain=false
    private var ducked=false
    private var pausedForFocus=false
    private var blocked=false
    private var volume=0f
    private var target=0f
    private var releaseAfterFade=false
    private var retryAt=0L
    private var failures=0
    private var focusRequest:AudioFocusRequest?=null

    protected abstract fun desiredResource():Int?
    protected abstract fun level():Float
    protected open val looping:Boolean=true
    protected open fun onStopped() {}
    protected open fun onPlaybackStarted() {}
    protected open fun onLimitReached() { stopImmediately() }

    private val focus=AudioManager.OnAudioFocusChangeListener { state ->
        when(state) {
            AudioManager.AUDIOFOCUS_GAIN->{
                focused=true;pendingGain=false;blocked=false;failures=0;ducked=false;pausedForFocus=false
                if(player!=null)maintainPlayback()
                else if(foreground&&environmentAllows())desiredResource()?.let(::createPlayer)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK->{
                focused=false;pendingGain=false;ducked=true
                if(player!=null&&!pausedForFocus)fadeTo(level()*DUCK_FRACTION)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT->{
                focused=false;pendingGain=false;pausedForFocus=true
                runCatching { player?.pause() }
            }
            else->{
                // Permanent AUDIOFOCUS_LOSS or an unknown code: stop and wait for a user-driven restart.
                focused=false;pendingGain=false
                stopImmediately();blocked=true
            }
        }
    }
    private val ramp=object:Runnable {
        override fun run() {
            val step=if(target<volume)DUCK_STEP else RESTORE_STEP
            volume=if(volume<target)minOf(target,volume+step) else maxOf(target,volume-step)
            player?.let { p->runCatching { p.setVolume(volume,volume) } }
            if(volume!=target)handler.postDelayed(this,30)
            else if(releaseAfterFade)stopImmediately()
        }
    }
    protected val autoStop=object:Runnable { override fun run() { onLimitReached() } }
    protected val monitor=object:Runnable {
        override fun run() {
            if(!foreground)return
            if(!environmentAllows())stopImmediately()
            else refresh()
            handler.postDelayed(this,1000)
        }
    }

    open fun active(value:Boolean) {
        foreground=value
        handler.removeCallbacks(monitor)
        if(value) { unblock();handler.post(monitor) } else stopImmediately()
    }
    open fun settingsChanged() { unblock();refresh() }
    protected fun unblock() { blocked=false;retryAt=0L;failures=0 }
    fun close() { foreground=false;handler.removeCallbacksAndMessages(null);stopImmediately() }

    protected fun refresh() {
        val wanted=desiredResource()
        if(wanted==null) { fadeOut();return }
        if(player!=null&&resource!=wanted) { fadeOut();return }
        if(player!=null) { maintainPlayback();return }
        if(!foreground||!environmentAllows()||blocked||pendingGain||SystemClock.elapsedRealtime()<retryAt)return
        when(requestFocus()) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED->{ focused=true;failures=0;createPlayer(wanted) }
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED->{ pendingGain=true;retryAt=SystemClock.elapsedRealtime()+30_000 }
            else->{
                abandon();failures++
                retryAt=SystemClock.elapsedRealtime()+when(failures) { 1->2_000;2->10_000;else->60_000 }
            }
        }
    }
    private fun requestFocus():Int {
        // Shareable focus: another app such as a screen reader only receives a CAN_DUCK loss
        // from this request, so enabling ambience never interrupts speech that is playing.
        return if(Build.VERSION.SDK_INT>=26) {
            val request=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(focus,handler).build()
            focusRequest=request
            audio.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }
    private fun createPlayer(wanted:Int) {
        val next=MediaPlayer()
        try {
            next.setAudioAttributes(attributes)
            context.resources.openRawResourceFd(wanted).use {
                next.setDataSource(it.fileDescriptor,it.startOffset,it.length)
            }
            next.isLooping=looping
            next.setVolume(0f,0f)
            next.setOnErrorListener { _,_,_->scheduleRetry();stopImmediately();true }
            next.setOnCompletionListener { stopImmediately() }
            next.setOnPreparedListener { ready ->
                if(player===ready) {
                    prepared=true
                    if(foreground&&focused&&!pausedForFocus&&environmentAllows()) {
                        runCatching { ready.start() };fadeTo(level()*(if(ducked)DUCK_FRACTION else 1f))
                    } else fadeOut()
                } else runCatching { ready.release() }
            }
            player=next;resource=wanted
            onPlaybackStarted()
            next.prepareAsync()
        } catch(_:Exception) {
            next.release();scheduleRetry();abandonIfIdle()
        }
    }
    private fun maintainPlayback() {
        val p=player?:return
        if(!foreground||!focused||!prepared||pausedForFocus||!environmentAllows())return
        runCatching { if(!p.isPlaying)p.start() }
        fadeTo(level()*(if(ducked)DUCK_FRACTION else 1f))
    }
    private fun environmentAllows()=power?.isInteractive==true&&audio.mode==AudioManager.MODE_NORMAL
    private fun scheduleRetry() {
        failures++
        retryAt=SystemClock.elapsedRealtime()+when(failures) { 1->30_000;else->60_000 }
    }
    protected fun fadeTo(value:Float) {
        releaseAfterFade=false;target=value.coerceIn(0f,1f)
        handler.removeCallbacks(ramp);handler.post(ramp)
    }
    protected fun fadeOut() {
        if(player==null) { abandonIfIdle();return }
        releaseAfterFade=true;target=0f
        handler.removeCallbacks(ramp);handler.post(ramp)
    }
    protected fun stopImmediately() {
        handler.removeCallbacks(ramp)
        handler.removeCallbacks(autoStop)
        player?.release();player=null;resource=null;prepared=false
        volume=0f;target=0f;releaseAfterFade=false
        ducked=false;pausedForFocus=false
        abandon()
        onStopped()
    }
    private fun abandon() {
        if(Build.VERSION.SDK_INT>=26)focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        else {
            @Suppress("DEPRECATION")
            audio.abandonAudioFocus(focus)
        }
        focusRequest=null;focused=false;pendingGain=false
    }
    private fun abandonIfIdle() { if(player==null)abandon() }

    companion object {
        private const val DUCK_FRACTION=0.2f
        private const val DUCK_STEP=0.04f
        private const val RESTORE_STEP=0.015f
    }
}

/** Ambience of the current weather scene; loops the prepared fragment while the app is open. */
internal class NatureAudio(context:Context):NaturePlayback(context) {
    private val settings=Settings(context)
    private var scene:LiveScene?=null
    override fun desiredResource():Int? {
        val s=scene?:return null
        if(!LivePolicy.sound(settings,s)||System.currentTimeMillis()>s.expires)return null
        return s.sound
    }
    override val looping=true
    override fun level():Float {
        val intensity=scene?.condition?.intensity?:1
        val weatherLevel=when(scene?.condition?.art) {
            WeatherArt.DRIZZLE->.6f
            WeatherArt.RAIN,WeatherArt.STORM,WeatherArt.HAIL->.7f+intensity*.1f
            else->.65f
        }
        return settings.int("live_volume",30).coerceIn(0,100)/100f*.35f*weatherLevel
    }
    fun update(next:LiveScene?) {
        val changed=next?.sound!=scene?.sound
        scene=next
        if(changed)unblock()
        refresh()
    }
    internal fun unblockFromTests()=unblock()
}

/**
 * Short preview of one nature sound from the live weather settings. It works regardless of the
 * live weather switches, never changes them, plays at most one sound at a time, stops itself
 * after PREVIEW_LIMIT_MS and uses the same screen-reader-friendly focus handling as the ambience.
 */
internal class NaturePreview(context:Context):NaturePlayback(context) {
    private val settings=Settings(context)
    private var current:Int?=null
    var onChange:(()->Unit)?=null
    val playingResource:Int? get()=resource?.takeIf { player!=null }
    override fun desiredResource():Int?=current
    override val looping=false
    override fun level():Float=settings.int("live_preview_volume",35).coerceIn(0,100)/100f*.4f
    override fun onStopped() { onChange?.invoke() }
    override fun onPlaybackStarted() { handler.postDelayed(autoStop,PREVIEW_LIMIT_MS) }
    override fun onLimitReached() { current=null;fadeOut() }
    fun play(resource:Int) {
        // A play press is an explicit user action: start even if active() was not called yet.
        if(!foreground) { foreground=true;handler.removeCallbacks(monitor);handler.post(monitor) }
        stopImmediately()
        current=resource
        refresh()
        if(player==null)onStopped()
    }
    fun stop() { current=null;stopImmediately() }
    override fun active(value:Boolean) { if(!value)current=null;super.active(value) }
    companion object { const val PREVIEW_LIMIT_MS=15_000L }
}

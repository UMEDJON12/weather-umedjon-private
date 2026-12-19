package com.umedjon.weather

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.*
import android.os.*
import android.text.*
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.*
import androidx.lifecycle.*
import androidx.recyclerview.widget.*
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import org.json.JSONObject
import java.time.*

class MainActivity:AppCompatActivity() {
    private lateinit var natureAudio:NatureAudio
    private lateinit var naturePreview:NaturePreview
    private var resumed=false
    private var offeredCode=0L
    private var updateDialog:androidx.appcompat.app.AlertDialog?=null
    private val voiceSearch=registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        if(result.resultCode==RESULT_OK) {
            val name=result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if(!name.isNullOrBlank()&&::model.isInitialized&&model.route=="search") {
                picker?.acceptVoice(name)
            } else if(name.isNullOrBlank())setStatus(getString(R.string.voice_empty))
        } else if(result.resultCode!=RESULT_CANCELED)setStatus(getString(R.string.voice_failed))
    }
    private lateinit var model:WeatherModel
    private lateinit var root:LinearLayout
    private lateinit var surface:FrameLayout
    private lateinit var backdrop:WeatherBackdrop
    private lateinit var body:LinearLayout
    private lateinit var status:TextView
    private lateinit var title:TextView
    private var screenJob:Job?=null
    private var searchJob:Job?=null
    private val settings get()=weatherApp.settings
    private val fmt get()=Presentation(this)
    private val store get()=weatherApp.store
    private var summary:LinearLayout?=null
    private var temperature:TextView?=null
    private var condition:TextView?=null
    private var feels:TextView?=null
    private var locationText:TextView?=null
    private var weatherIcon:WeatherIcon?=null
    private var timeText:TextView?=null
    private var attribution:TextView?=null
    private var favoriteButton:MaterialButton?=null
    private val metrics=mutableMapOf<Int,MetricCell>()
    private var picker:LocationPicker?=null
    private var hoursStrip:HoursStrip?=null
    private var daysPreview:LinearLayout?=null
    private var refreshGesture:WeatherRefresh?=null
    private var rangeText:TextView?=null
    private var locationJob:Job?=null
    private var nameJob:Job?=null
    private var locationMessage:String?=null
    private var locationListener:LocationListener?=null
    private var locationManager:LocationManager?=null
    private var pendingRestoreFocus:View?=null

    override fun attachBaseContext(base:Context) { super.attachBaseContext(Localization.context(base)) }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        natureAudio=NatureAudio(this)
        naturePreview=NaturePreview(this)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        model=ViewModelProvider(this,ViewModelProvider.AndroidViewModelFactory(application))[WeatherModel::class.java]
        if(state!=null) { model.route=state.getString("route",model.route);model.query=state.getString("query",model.query) }
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true) { override fun handleOnBackPressed() { if(model.route=="search"&&model.geoPath.isNotEmpty()) { model.geoPath.removeAt(model.geoPath.lastIndex);model.geoOffset=0;model.query="";render() } else if(model.route!="home")navigateBack() else finish() } })
        consumeIntent(intent)
        render()
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.state.collect { updateBackdrop() }
        } }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.RESUMED) {
            weatherApp.updates.state.collect { offerUpdate(it) }
        } }
        if(model.state.value.place!=null&&model.state.value.short==null)model.load(model.route=="daily")
    }
    override fun onStart() {
        super.onStart()
        weatherApp.updates.visible(true)
        if(::model.isInitialized&&model.route=="home"&&model.state.value.place!=null&&!model.state.value.loading)model.load()
    }
    override fun onResume() {
        super.onResume();resumed=true;backdrop.active(true)
        if(::model.isInitialized) { natureAudio.active(model.route!="sounds");naturePreview.active(model.route=="sounds") }
    }
    override fun onPause() { resumed=false;backdrop.active(false);natureAudio.active(false);naturePreview.active(false);super.onPause() }
    override fun onSaveInstanceState(out:Bundle) { out.putString("route",model.route);out.putString("query",model.query);super.onSaveInstanceState(out) }
    override fun onNewIntent(intent:Intent) { super.onNewIntent(intent);setIntent(intent);consumeIntent(intent);render() }
    private fun consumeIntent(intent:Intent) {
        if(intent.getBooleanExtra("open_updates",false)) {
            model.route="updates";intent.removeExtra("open_updates")
        }
        intent.getStringExtra("place")?.let { runCatching { Place.from(JSONObject(it)) }.getOrNull()?.let { p->model.route="home";model.stack.clear();model.select(p) };intent.removeExtra("place") } }
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    private fun vertical()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun color(attr:Int):Int { val a=obtainStyledAttributes(intArrayOf(attr));val c=a.getColor(0,Color.BLACK);a.recycle();return c }
    private fun label(text:String,size:Float=16f,heading:Boolean=false)=TextView(this).apply {
        this.text=text;textSize=size;setPadding(0,dp(6),0,dp(6));setTextColor(color(com.google.android.material.R.attr.colorOnSurface));isFocusable=true
        ViewCompat.setAccessibilityHeading(this,heading)
    }
    private fun heading(id:Int,parent:LinearLayout=body)=label(getString(id),23f,true).also { it.setTypeface(null,Typeface.BOLD);parent.addView(it) }
    private fun button(text:String,parent:LinearLayout=body,action:()->Unit):MaterialButton = MaterialButton(this).apply {
        this.text=text;isAllCaps=false;minHeight=dp(48);layoutParams=LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(3);bottomMargin=dp(3) }
        setOnClickListener { pendingRestoreFocus=this;action() };parent.addView(this)
    }
    private fun button(id:Int,parent:LinearLayout=body,action:()->Unit)=button(getString(id),parent,action)
    private fun card(parent:LinearLayout=body):LinearLayout {
        val outer=MaterialCardView(this).apply { radius=dp(20).toFloat();cardElevation=0f;strokeWidth=dp(1);strokeColor=color(com.google.android.material.R.attr.colorOutlineVariant);layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(12) } }
        val inner=vertical().apply { setPadding(dp(18),dp(14),dp(18),dp(14)) };outer.addView(inner);parent.addView(outer);return inner
    }
    private fun navigate(route:String) { if(model.route!=route)model.stack.add(model.route);model.route=route;render() }
    private fun navigateBack() { if(model.route=="search")model.renaming=false;model.route=if(model.stack.isEmpty())"home" else model.stack.removeAt(model.stack.lastIndex);render() }
    private fun select(p:Place) {
        hideKeyboard()
        if(model.renaming) {
            val original=model.state.value.place?:return
            model.renaming=false
            lifecycleScope.launch { model.rename(original.namedAfter(p));navigateBack() }
            return
        }
        nameJob?.cancel();locationMessage=null;stopLocation()
        model.stack.clear();model.route="home";model.select(p);render()
    }
    private fun hideKeyboard() { (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(root.windowToken,0) }
    private fun iconButton(id:Int,drawable:Int,parent:LinearLayout,action:()->Unit):MaterialButton = MaterialButton(this,null,com.google.android.material.R.attr.borderlessButtonStyle).apply {
        contentDescription=getString(id);icon=ContextCompat.getDrawable(this@MainActivity,drawable);iconSize=dp(24);iconPadding=0;iconGravity=MaterialButton.ICON_GRAVITY_TEXT_START
        minWidth=dp(48);minimumWidth=dp(48);minHeight=dp(48);setPadding(dp(12),0,dp(12),0);insetTop=0;insetBottom=0
        setOnClickListener { pendingRestoreFocus=this;action() };parent.addView(this,LinearLayout.LayoutParams(dp(48),dp(48)))
    }
    private fun render() {
        picker?.close();picker=null;screenJob?.cancel();searchJob?.cancel();metrics.clear();summary=null;temperature=null;condition=null;feels=null;locationText=null;timeText=null;weatherIcon=null;favoriteButton=null;rangeText=null;hoursStrip=null;daysPreview=null;refreshGesture=null
        if(!::root.isInitialized) {
            root=vertical()
            surface=FrameLayout(this);WindowSafety.install(surface)
            backdrop=WeatherBackdrop(this)
            surface.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
            surface.addView(root,FrameLayout.LayoutParams(-1,-1))
            setContentView(surface)
        } else root.removeAllViews()
        surface.setBackgroundColor(color(com.google.android.material.R.attr.colorSurface))
        val header=vertical().apply { setPadding(dp(12),dp(4),dp(8),0) };root.addView(header)
        val nav=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL };header.addView(nav)
        if(model.route!="home")iconButton(R.string.back,R.drawable.ic_back,nav) { onBackPressedDispatcher.onBackPressed() }
        val route=model.route.substringBefore(':')
        // Ambience pauses while the preview screen is open so only one nature sound plays at a time.
        natureAudio.active(route!="sounds")
        naturePreview.active(route=="sounds")
        if(route!="sounds")naturePreview.onChange=null
        val heading=if(route=="home")model.state.value.place?.let { fmt.compactLocation(it) }?:getString(R.string.app_name) else getString(when(route) { "search"->R.string.location_picker;"countries"->R.string.countries;"location"->R.string.location_details;"live"->R.string.live_weather;"sounds"->R.string.live_preview_title;"updates"->R.string.app_updates;"settings"->R.string.settings;"favorites"->R.string.favorites;"hourly"->R.string.hourly;"daily"->R.string.daily;"day"->R.string.details;"sources"->R.string.sources;"privacy"->R.string.privacy;else->R.string.about })
        title=label(heading,19f,true).apply { setTypeface(null,Typeface.BOLD);if(route!="home") { maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;contentDescription=heading } };nav.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        if(route=="home"&&model.state.value.place!=null) {
            title.minimumHeight=dp(48);title.gravity=Gravity.CENTER_VERTICAL
            title.setOnClickListener { navigate("location") }
            ViewCompat.setAccessibilityDelegate(title,object:AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(v:View,info:androidx.core.view.accessibility.AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(v,info);info.className="android.widget.Button"
                    info.addAction(androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK,getString(R.string.location_details)))
                }
            })
        }
        if(route=="home") {
            iconButton(R.string.search,R.drawable.ic_search,nav) { navigate("search") }
            model.state.value.place?.let { p->
                favoriteButton=iconButton(R.string.favorite_add,R.drawable.ic_star,nav) { toggleFavorite(p) }
                updateFavorite(p)
            }
            iconButton(R.string.settings,R.drawable.ic_settings,nav) { navigate("settings") }
        }
        status=label("",13f).apply { accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE;visibility=View.GONE };header.addView(status)
        body=vertical()
        if(route=="search"||route=="countries"||route=="hourly")root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        else {
            val scroll=androidx.core.widget.NestedScrollView(this).apply { isFillViewport=true }
            body.setPadding(dp(16),dp(8),dp(16),dp(24));scroll.addView(body)
            val content=if(route=="home"&&model.state.value.place!=null)WeatherRefresh(this).also { gesture->
                refreshGesture=gesture
                gesture.addView(scroll,ViewGroup.LayoutParams(-1,-1))
                gesture.setOnChildScrollUpCallback { _,_->scroll.canScrollVertically(-1) }
                gesture.setColorSchemeColors(color(com.google.android.material.R.attr.colorPrimary))
                gesture.setOnRefreshListener {
                    model.load(manual=true)
                }
            } else scroll
            root.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        }
        ViewCompat.requestApplyInsets(surface)
        val lightSurface=androidx.core.graphics.ColorUtils.calculateLuminance(color(com.google.android.material.R.attr.colorSurface))>0.5
        WindowCompat.getInsetsController(window,root).apply { isAppearanceLightStatusBars=lightSurface;isAppearanceLightNavigationBars=lightSurface }
        when(route) {
            "home"->home();"search"->search();"countries"->body.addView(CountryChooser(this,lifecycleScope,weatherApp.catalog,model.country) { model.chooseCountry(it?.code?:"");navigateBack() },LinearLayout.LayoutParams(-1,-1))
            "location"->locationDetails();"live"->liveSettings();"sounds"->soundsPreview();"updates"->updatesScreen();"settings"->settingsScreen();"favorites"->favorites();"hourly"->hourly();"daily"->daily();"day"->dayDetail();"sources"->info(R.string.sources_body);"privacy"->info(R.string.privacy_body);"about"->info(R.string.about_body)
        }
        updateBackdrop()
        if(route!="search"&&route!="countries")title.post { title.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED) }
    }
    private fun updateBackdrop() {
        val scene=LiveScene.from(model.state.value.short)
        val dark=androidx.core.graphics.ColorUtils.calculateLuminance(color(com.google.android.material.R.attr.colorSurface))<=0.5
        backdrop.update(scene?.code,LivePolicy.animation(settings),model.route!="home",dark,
            scene?.night?:false,scene?.wind?:0.0,settings.bool("live_enabled"))
        natureAudio.update(scene)
    }
    private fun setStatus(message:String?) {
        if(!::status.isInitialized)return
        val shown=locationMessage?:message
        if(status.text.toString()!=shown.orEmpty())status.text=shown.orEmpty()
        status.visibility=if(shown.isNullOrBlank())View.GONE else View.VISIBLE
    }
    private fun observe(action:suspend (WeatherState)->Unit) {
        screenJob=lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) {
          launch { while(isActive) { model.time.value=weatherApp.clock.instant();delay(60_000L-Math.floorMod(weatherApp.clock.millis(),60_000L)) } }
          combine(model.state,model.time) { state,_->state }.collect { state->
            val route=model.route.substringBefore(':')
            val selectedDay=model.route.substringAfter(':',"").toLongOrNull()?.let(LocalDate::ofEpochDay)
            val long=route=="daily"||route=="day"||route=="hourly"&&selectedDay!=null&&
                state.short?.hourIndexes(selectedDay).isNullOrEmpty()
            val result=if(long)state.longStatus else state.shortStatus
            val forecast=if(long)state.extended?:state.short else state.short?:state.extended
            val ttl=if(forecast!=null&&forecast===state.extended)Policy.LONG_TTL else settings.interval*3600000L
            setStatus(fmt.weatherStatus(result,forecast,ttl))
            action(state)
        } } }
    }
    private fun home() {
        val p=model.state.value.place
        if(p==null) { heading(R.string.welcome);body.addView(label(getString(R.string.welcome_body)));button(R.string.choose_place) { navigate("search") };button(R.string.locate) { explainLocation() };button(R.string.coordinates) { coordinatesDialog() };return }
        val empty=label(getString(R.string.no_weather),18f,true).apply { visibility=View.GONE }
        body.addView(empty)
        val hero=card()
        val heroCard=(hero.parent as MaterialCardView).apply { setCardBackgroundColor(Color.rgb(9,52,72));strokeWidth=0;visibility=View.GONE }
        val top=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL };hero.addView(top)
        summary=vertical().apply { ViewCompat.setScreenReaderFocusable(this,true);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES };top.addView(summary,LinearLayout.LayoutParams(0,-2,1f))
        temperature=label(getString(R.string.unknown),48f).also { it.setTextColor(Color.WHITE);it.setPadding(0,0,0,0);summary!!.addView(it) }
        condition=label("",18f).also { it.setTextColor(Color.WHITE);it.setPadding(0,dp(2),0,dp(2));summary!!.addView(it) }
        feels=label("",14f).also { it.setTextColor(Color.rgb(219,238,251));it.setPadding(0,dp(2),0,dp(2));summary!!.addView(it) }
        rangeText=label("",14f).also { it.setTextColor(Color.rgb(219,238,251));it.setPadding(0,dp(2),0,dp(2));summary!!.addView(it) }
        weatherIcon=WeatherIcon(this).apply { onDark=true }.also { it.visibility=View.GONE;top.addView(it,LinearLayout.LayoutParams(dp(76),dp(76))) }
        timeText=label("",12f).also { it.setTextColor(Color.rgb(219,238,251));it.setPadding(0,dp(8),0,0);hero.addView(it) }
        val hours=vertical().apply { visibility=View.GONE };body.addView(hours)
        headingText(getString(R.string.hourly),hours)
        button(R.string.all_hours,hours) { navigate("hourly") }
        hoursStrip=HoursStrip(this) { navigate("hourly:${it.toEpochDay()}") }.also {
            hours.addView(it,LinearLayout.LayoutParams(-1,dp(if(resources.configuration.fontScale>1.4f)244 else 182)))
        }
        val days=vertical().apply { visibility=View.GONE };body.addView(days)
        headingText(getString(R.string.forecast_next_days),days);daysPreview=vertical().also { days.addView(it) }
        button(R.string.daily,days) { navigate("daily") }
        val actions=LinearLayout(this);body.addView(actions)
        button(R.string.refresh_short,actions) { model.load(manual=true) }.apply { contentDescription=getString(R.string.refresh);layoutParams=LinearLayout.LayoutParams(0,-2,1f) }
        button(R.string.favorites,actions) { navigate("favorites") }.apply { layoutParams=LinearLayout.LayoutParams(0,-2,1f) }
        val metricSection=vertical().apply { visibility=View.GONE };body.addView(metricSection)
        val extras=vertical().apply { visibility=if(settings.bool("details_open",false))View.VISIBLE else View.GONE }
        if(settings.bool("extra",true)) {
            val expand=button(R.string.weather_details,metricSection) { val open=extras.visibility!=View.VISIBLE;extras.visibility=if(open)View.VISIBLE else View.GONE;settings.put("details_open",open) }
            fun expansionState() { ViewCompat.setStateDescription(expand,getString(if(extras.visibility==View.VISIBLE)R.string.expanded else R.string.collapsed)) }
            expand.setOnClickListener { extras.visibility=if(extras.visibility==View.VISIBLE)View.GONE else View.VISIBLE;settings.put("details_open",extras.visibility==View.VISIBLE);expansionState() };expansionState();metricSection.addView(extras)
            for(pair in listOf(listOf(R.string.wind,R.string.probability),listOf(R.string.humidity,R.string.pressure),listOf(R.string.wind_direction,R.string.gusts),listOf(R.string.clouds,R.string.precipitation),listOf(R.string.visibility,R.string.uv),listOf(R.string.sunrise,R.string.sunset))) {
                val row=LinearLayout(this).apply { orientation=if(resources.configuration.fontScale>1.4f)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL };extras.addView(row)
                pair.forEach { id->val cell=MetricCell(this,getString(id));metrics[id]=cell;row.addView(cell,if(row.orientation==LinearLayout.HORIZONTAL)LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-1,-2)) }
            }
            button(R.string.location_details,extras) { navigate("location") }
        }
        attribution=label(getString(R.string.source_short),12f).also { it.visibility=View.GONE;body.addView(it) }
        observe { state->
            if(!state.shortStatus.loading)refreshGesture?.isRefreshing=false
            val f=state.short?:state.extended
            val now=weatherApp.clock.instant()
            val daily=if(f==null)emptyList() else dailyRows(state.short,state.extended)
                .filter { it.date>=now.atZone(f.zone).toLocalDate() }
            val currentDay=daily.firstOrNull { it.date==now.atZone(it.forecast.zone).toLocalDate() }
            val c=state.short?.current
            val temp=c?.number("temperature_2m")
            val code=c?.number("weather_code")?.takeIf { WeatherCondition.of(it.toInt())!=null }
            val apparent=c?.number("apparent_temperature")
            val hi=currentDay?.high
            val lo=currentDay?.low
            val merged=settings.bool("brief",true)
            val spoken=mutableListOf<String>()
            fun show(view:TextView?,visual:String?,speech:String?=visual) {
                view?:return
                view.visibility=if(visual==null)View.GONE else View.VISIBLE
                if(visual!=null&&view.text.toString()!=visual)view.text=visual
                view.contentDescription=speech
                view.importantForAccessibility=if(merged)View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_YES
                if(speech!=null)spoken.add(speech)
            }
            show(temperature,temp?.let { fmt.temp(it) },temp?.let { fmt.temp(it,true) })
            show(condition,code?.let(fmt::condition))
            show(feels,apparent?.let { getString(R.string.feels)+" "+fmt.temp(it) },
                apparent?.let { getString(R.string.feels)+" "+fmt.temp(it,true) })
            fun range(spoken:Boolean)=listOfNotNull(hi?.let { getString(R.string.high)+" "+fmt.temp(it,spoken) },
                lo?.let { getString(R.string.low)+" "+fmt.temp(it,spoken) }).joinToString(if(spoken)". " else " · ").ifBlank { null }
            show(rangeText,range(false),range(true))
            summary?.let {
                ViewCompat.setScreenReaderFocusable(it,merged)
                it.importantForAccessibility=if(merged)View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
                it.contentDescription=if(merged)spoken.joinToString(". ") else null
            }
            heroCard.visibility=if(spoken.isEmpty())View.GONE else View.VISIBLE
            weatherIcon?.visibility=if(code==null)View.GONE else View.VISIBLE
            weatherIcon?.code=code?.toInt()?:-1
            weatherIcon?.night=c?.number("is_day")==0.0
            timeText?.text=f?.let(fmt::updated).orEmpty()
            val hourForecast=listOfNotNull(state.short,state.extended).firstOrNull { it.upcomingHours(now).isNotEmpty() }
            if(hourForecast!=null)hoursStrip?.show(hourForecast,now)
            hours.visibility=if(hourForecast!=null)View.VISIBLE else View.GONE
            daysPreview?.let { bindDays(it,daily.take(4)) }
            days.visibility=if(daily.isEmpty())View.GONE else View.VISIBLE
            val i=f?.currentHour(now)
            fun hour(key:String)=i?.let { f?.hourly?.number(key,it) }
            fun metric(id:Int,value:Double?,format:(Double?)->String,speak:(Double?)->String=format) {
                metrics[id]?.let { cell->
                    cell.visibility=if(value==null)View.GONE else View.VISIBLE
                    if(value!=null)cell.bind(format(value),speak(value))
                }
            }
            metric(R.string.wind,c?.number("wind_speed_10m"),fmt::speedShort,fmt::speed)
            metric(R.string.probability,hour("precipitation_probability"),fmt::pct)
            metric(R.string.humidity,c?.number("relative_humidity_2m"),fmt::pct)
            metric(R.string.pressure,c?.number("pressure_msl"),fmt::pressureShort,fmt::pressure)
            metric(R.string.wind_direction,c?.number("wind_direction_10m"),fmt::direction)
            metric(R.string.gusts,c?.number("wind_gusts_10m"),fmt::speedShort,fmt::speed)
            metric(R.string.clouds,c?.number("cloud_cover"),fmt::pct)
            metric(R.string.precipitation,hour("precipitation"),fmt::mm)
            metric(R.string.visibility,hour("visibility"),fmt::distance)
            metric(R.string.uv,hour("uv_index"),{ fmt.number(it,1) })
            for((id,key) in listOf(R.string.sunrise to "sunrise",R.string.sunset to "sunset")) {
                val time=currentDay?.let { it.forecast.instant(it.forecast.daily,key,it.index) }
                val cell=metrics[id]
                cell?.visibility=if(time==null)View.GONE else View.VISIBLE
                if(time!=null)cell?.bind(fmt.date(time,currentDay?.forecast?.zone?:ZoneOffset.UTC,"HH:mm"))
            }
            val hasMetrics=metrics.values.any { it.visibility==View.VISIBLE }
            metricSection.visibility=if(hasMetrics)View.VISIBLE else View.GONE
            val hasData=spoken.isNotEmpty()||hourForecast!=null||daily.isNotEmpty()||hasMetrics
            empty.visibility=if(!hasData&&!state.shortStatus.loading)View.VISIBLE else View.GONE
            attribution?.visibility=if(hasData)View.VISIBLE else View.GONE
        }
    }
    private fun toggleFavorite(p:Place) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { if(store.favorite(p))store.remove(p) else store.add(p) }
            updateFavorite(p)
        }
    }
    private fun updateFavorite(p:Place) {
        val yes=store.favorite(p)
        favoriteButton?.apply {
            contentDescription=getString(if(yes)R.string.favorite_remove else R.string.favorite_add)
            icon=ContextCompat.getDrawable(this@MainActivity,if(yes)R.drawable.ic_star else R.drawable.ic_star_outline)
            iconTint=android.content.res.ColorStateList.valueOf(color(if(yes)
                com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurface))
            ViewCompat.setStateDescription(this,getString(if(yes)R.string.favorite_on else R.string.favorite_off))
        }
    }
    private fun input(parent:LinearLayout,id:Int,value:String="",numeric:Boolean=false):TextInputEditText {
        val outer=TextInputLayout(this);outer.hint=getString(id)
        val edit=TextInputEditText(outer.context).apply { setText(value);isSingleLine=true;if(numeric)inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED }
        outer.addView(edit);parent.addView(outer,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(6);bottomMargin=dp(6) });return edit
    }
    private fun coordinatesDialog() {
        val layout=vertical().apply { setPadding(dp(22),dp(6),dp(22),dp(6)) };val name=input(layout,R.string.place_name);val lat=input(layout,R.string.latitude,numeric=true);val lon=input(layout,R.string.longitude,numeric=true)
        val dialog=MaterialAlertDialogBuilder(this).setTitle(R.string.coordinates).setView(layout).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.open,null).create()
        dialog.setOnShowListener { dialog.getButton(-1).setOnClickListener {
            val a=lat.text.toString().replace(',','.').toDoubleOrNull();val b=lon.text.toString().replace(',','.').toDoubleOrNull()
            if(a==null||b==null||!Policy.coordinates(a,b)) { lat.error=getString(R.string.invalid_coordinates);lat.requestFocus() } else {
                val title=name.text.toString().trim().take(100)
                dialog.dismiss();select(Place("coord:"+Policy.placeKey(a,b),"",a,b,nameSource="coordinates",customName=title))
            }
        } };dialog.setOnDismissListener { restoreFocus() };dialog.show()
    }
    private fun restoreFocus() { pendingRestoreFocus?.takeIf { it.isAttachedToWindow }?.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED) }
    private fun explainLocation() { MaterialAlertDialogBuilder(this).setTitle(R.string.locate).setMessage(R.string.location_explain).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.ok) { _,_->
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION),41) else locate()
    }.setOnDismissListener { restoreFocus() }.show() }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grants:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grants)
        if(requestCode==41) { if(grants.any { it==PackageManager.PERMISSION_GRANTED })locate() else locationUnavailable(R.string.location_denied,true) }
        if(requestCode==42&&grants.none { it==PackageManager.PERMISSION_GRANTED }) { settings.put("notify",false);Background.schedule(this);render();setStatus(getString(R.string.notification_permission)) }
    }
    @Suppress("MissingPermission") private fun locate() {
        stopLocation();nameJob?.cancel();locationMessage=getString(R.string.locating);setStatus(null)
        val manager=getSystemService(LOCATION_SERVICE) as LocationManager;locationManager=manager
        val precise=ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
        val providers=buildList {
            if(Build.VERSION.SDK_INT>=31)add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if(precise)add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if(providers.isEmpty()) { stopLocation();locationUnavailable(R.string.location_disabled);return }
        fun accept(l:Location) {
            if(!Policy.coordinates(l.latitude,l.longitude)||locationManager!==manager)return
            stopLocation()
            resolveName(l.latitude,l.longitude,l.accuracy.takeIf { l.hasAccuracy()&&it>0&&it.isFinite() })
        }
        val cached=providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { SystemClock.elapsedRealtimeNanos()-it.elapsedRealtimeNanos in 0..120_000_000_000L }
            .minByOrNull { if(it.hasAccuracy())it.accuracy else Float.POSITIVE_INFINITY }
        if(cached!=null&&(!precise||cached.hasAccuracy()&&cached.accuracy<=100f)) { accept(cached);return }
        var best=cached
        val listener=object:LocationListener {
            override fun onLocationChanged(l:Location) {
                if(!Policy.coordinates(l.latitude,l.longitude))return
                val current=best
                if(current==null||l.hasAccuracy()&&(!current.hasAccuracy()||l.accuracy<current.accuracy))best=l
                if(!precise||l.hasAccuracy()&&l.accuracy<=100f)accept(l)
            }
            @Deprecated("Android API") override fun onStatusChanged(p:String?,s:Int,e:Bundle?) { }
            override fun onProviderEnabled(p:String) { }
            override fun onProviderDisabled(p:String) { }
        };locationListener=listener
        var registered=false
        for(provider in providers)runCatching { manager.requestLocationUpdates(provider,0L,0f,listener,Looper.getMainLooper());registered=true }
        if(!registered) {
            best?.let(::accept)?:run { stopLocation();locationUnavailable(R.string.location_failed) }
            return
        }
        locationJob=lifecycleScope.launch {
            delay(if(best!=null)8_000 else 15_000)
            best?.let(::accept)?:run { stopLocation();locationUnavailable(R.string.location_failed) }
        }
    }
    private fun stopLocation() { locationJob?.cancel();locationJob=null;locationListener?.let { runCatching { locationManager?.removeUpdates(it) } };locationListener=null;locationManager=null }
    override fun onStop() { weatherApp.updates.visible(false);stopLocation();nameJob?.cancel();locationMessage=null;setStatus(null);super.onStop() }
    override fun onDestroy() { picker?.close();updateDialog?.dismiss();natureAudio.close();naturePreview.close();super.onDestroy() }
    private fun locationUnavailable(message:Int,permission:Boolean=false) {
        locationMessage=null;setStatus(getString(message))
        MaterialAlertDialogBuilder(this).setTitle(R.string.locate).setMessage(message)
            .setPositiveButton(R.string.choose_place) { _,_->navigate("search") }
            .setNeutralButton(if(permission)R.string.settings else R.string.retry_location) { _,_->
                if(permission)startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package",packageName,null))) else explainLocation()
            }.setNegativeButton(R.string.cancel,null).setOnDismissListener { restoreFocus() }.show()
    }
    private fun resolveName(lat:Double,lon:Double,accuracy:Float?,allowCached:Boolean=true) {
        locationMessage=getString(R.string.resolving_location);setStatus(null)
        nameJob=lifecycleScope.launch {
            val found=LocationNames(this@MainActivity,weatherApp.catalog).resolve(lat,lon,accuracy,allowCached)
            val favorite=withContext(Dispatchers.IO) { store.favorites().firstOrNull { it.key==found.key } }
            locationMessage=null;setStatus(null)
            val preferred=listOf(model.state.value.place,settings.place("last"),settings.place(),favorite).firstOrNull {
                it?.key==found.key&&(it.nameSource=="manual"||it.customName.isNotBlank())
            }
            if(preferred!=null)select(preferred.copy(lat=lat,lon=lon,accuracy=accuracy))
            else if(!found.unresolved)select(found)
            else MaterialAlertDialogBuilder(this@MainActivity).setTitle(R.string.my_location)
                .setMessage(R.string.location_name_missing)
                .setPositiveButton(R.string.continue_weather) { _,_->select(found) }
                .setNegativeButton(R.string.choose_place) { _,_->navigate("search") }
                .setNeutralButton(R.string.retry_name) { _,_->resolveName(lat,lon,accuracy,false) }
                .setOnDismissListener { restoreFocus() }.show()
        }
    }
    private fun locationDetails() {
        val p=model.state.value.place?:return
        body.addView(label(fmt.placeName(p),21f,true))
        if(p.customName.isNotBlank()&&Policy.normalize(p.customName)!=Policy.normalize(p.geographicTitle(fmt.language)))
            body.addView(label(getString(R.string.geographic_name,p.geographicTitle(fmt.language))))
        fmt.locationHierarchy(p).forEach { body.addView(label(it)) }
        val source=when(p.nameSource) {
            "boundary","nearby"->R.string.location_osm
            "android"->R.string.location_android
            "saved"->R.string.location_saved
            "manual"->R.string.location_manual
            "catalog"->R.string.location_catalog
            else->R.string.location_coordinates
        }
        body.addView(label(getString(source)))
        p.accuracy?.let { body.addView(label(getString(R.string.location_accuracy,fmt.number(it.toDouble())))) }
        body.addView(label(getString(R.string.latitude)+": "+fmt.number(p.lat,5)))
        body.addView(label(getString(R.string.longitude)+": "+fmt.number(p.lon,5)))
        button(R.string.change_place_name) { model.renaming=true;model.query="";model.geoOffset=0;navigate("search") }
        button(R.string.custom_place_name) {
            val layout=vertical().apply { setPadding(dp(22),dp(6),dp(22),0) }
            val text=input(layout,R.string.custom_place_name,p.customName)
            text.filters=arrayOf(InputFilter.LengthFilter(100))
            MaterialAlertDialogBuilder(this).setTitle(R.string.custom_place_name).setView(layout)
                .setPositiveButton(R.string.save) { _,_->
                    lifecycleScope.launch { model.rename(p.copy(customName=text.text.toString().trim()));render() }
                }.setNegativeButton(R.string.cancel,null).setOnDismissListener { restoreFocus() }.show()
        }
        button(R.string.locate) { explainLocation() }
        button(R.string.choose_place) { navigate("search") }
    }
    private fun startVoiceSearch() {
        if(fmt.language=="tg") {
            MaterialAlertDialogBuilder(this).setTitle(R.string.voice_search)
                .setMessage(R.string.voice_languages)
                .setPositiveButton(R.string.tajik) { _,_->launchVoice("tg-TJ") }
                .setNeutralButton(R.string.russian) { _,_->launchVoice("ru-RU") }
                .setNegativeButton(R.string.cancel,null).setOnDismissListener { restoreFocus() }.show()
        } else launchVoice("ru-RU")
    }
    private fun launchVoice(language:String) {
        val intent=Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE,language)
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,getString(R.string.voice_prompt))
            .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS,3)
        try {
            hideKeyboard()
            voiceSearch.launch(intent)
        } catch(_:android.content.ActivityNotFoundException) { setStatus(getString(R.string.voice_unavailable)) }
        catch(_:SecurityException) { setStatus(getString(R.string.voice_unavailable)) }
    }
    private fun liveSettings() {
        toggle(R.string.live_enabled,"live_enabled") { updateBackdrop() }
        toggle(R.string.live_animation,"live_animation",true) { updateBackdrop() }
        toggle(R.string.live_sound,"live_sound") { natureAudio.settingsChanged() }
        body.addView(label(getString(R.string.live_audio_note),14f))
        val level=label(getString(R.string.live_volume_value,settings.int("live_volume",30))).apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO;isFocusable=false
        }
        body.addView(level)
        val volume=SeekBar(this).apply {
            max=100;progress=settings.int("live_volume",30).coerceIn(0,100)
            contentDescription=getString(R.string.live_volume)
            minimumHeight=dp(48)
            ViewCompat.setStateDescription(this,getString(R.string.percent_value,progress))
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,value:Int,fromUser:Boolean) {
                    settings.put("live_volume",value)
                    level.text=getString(R.string.live_volume_value,value)
                    ViewCompat.setStateDescription(bar,getString(R.string.percent_value,value))
                    natureAudio.settingsChanged()
                }
                override fun onStartTrackingTouch(bar:SeekBar) {}
                override fun onStopTrackingTouch(bar:SeekBar) {}
            })
        }
        body.addView(volume,LinearLayout.LayoutParams(-1,dp(56)))
        choice(R.string.weather_animation,"weather_animation",listOf(R.string.animation_off,R.string.animation_low,R.string.animation_regular),listOf("off","low","regular"),"low") { updateBackdrop() }
        button(R.string.live_preview_open) { navigate("sounds") }
        body.addView(label(getString(R.string.live_sources),14f))
    }

    /** Preview screen: every nature sound, playable regardless of the live weather switches. */
    private fun soundsPreview() {
        naturePreview.active(true)
        body.addView(label(getString(R.string.live_preview_intro),14f))
        val level=label(getString(R.string.live_preview_volume_value,settings.int("live_preview_volume",35))).apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO;isFocusable=false
        }
        body.addView(level)
        val volume=SeekBar(this).apply {
            max=100;progress=settings.int("live_preview_volume",35).coerceIn(0,100)
            contentDescription=getString(R.string.live_preview_volume)
            minimumHeight=dp(48)
            ViewCompat.setStateDescription(this,getString(R.string.percent_value,progress))
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,value:Int,fromUser:Boolean) {
                    settings.put("live_preview_volume",value)
                    level.text=getString(R.string.live_preview_volume_value,value)
                    ViewCompat.setStateDescription(bar,getString(R.string.percent_value,value))
                    naturePreview.settingsChanged()
                }
                override fun onStartTrackingTouch(bar:SeekBar) {}
                override fun onStopTrackingTouch(bar:SeekBar) {}
            })
        }
        body.addView(volume,LinearLayout.LayoutParams(-1,dp(56)))
        val entries=NatureSounds.entries
        val buttons=mutableMapOf<Int,MaterialButton>()
        for(entry in entries) {
            val group=card()
            group.addView(label(getString(entry.title),18f,true))
            group.addView(label(getString(entry.summary),14f))
            val action=button(R.string.preview_play,group) {
                if(naturePreview.playingResource==entry.resource)naturePreview.stop()
                else naturePreview.play(entry.resource)
                refreshPreviewButtons(entries,buttons)
            }
            buttons[entry.resource]=action
        }
        naturePreview.onChange={ refreshPreviewButtons(entries,buttons) }
        refreshPreviewButtons(entries,buttons)
    }
    private fun refreshPreviewButtons(entries:List<NatureSounds.Entry>,buttons:Map<Int,MaterialButton>) {
        val playing=naturePreview.playingResource
        for(entry in entries)buttons[entry.resource]?.apply {
            val active=playing==entry.resource
            text=getString(if(active)R.string.preview_stop else R.string.preview_play)
            contentDescription=getString(if(active)R.string.preview_stop_named else R.string.preview_play_named,getString(entry.title))
            ViewCompat.setStateDescription(this,getString(if(active)R.string.preview_state_playing else R.string.preview_state_stopped))
        }
    }

    private fun offerUpdate(state:UpdateState) {
        val spec=state.spec?:return
        if(!resumed||model.route=="updates"||state.checking||state.downloading||state.verifying||
            !settings.bool("updates_auto",true)||spec.code==offeredCode||!weatherApp.updates.shouldOffer(spec))return
        offeredCode=spec.code
        updateDialog=MaterialAlertDialogBuilder(this).setTitle(getString(R.string.update_available,spec.version))
            .setMessage(spec.notes)
            .setPositiveButton(if(state.ready)R.string.update_install else R.string.update_download) { _,_->
                navigate("updates")
                if(state.ready)installUpdate() else weatherApp.updates.download()
            }
            .setNegativeButton(R.string.update_later) { _,_->weatherApp.updates.defer(spec) }
            .setOnDismissListener { updateDialog=null;restoreFocus() }.create()
        updateDialog?.show()
    }

    private fun updatesScreen() {
        val updates=weatherApp.updates
        body.addView(label(getString(R.string.installed_version,BuildConfig.VERSION_NAME)))
        toggle(R.string.updates_auto,"updates_auto",true)
        button(R.string.update_check) { updates.checkNow() }
        val detail=label("")
        body.addView(detail)
        val progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { max=100 }
        progress.contentDescription=getString(R.string.update_progress)
        progress.visibility=View.GONE
        body.addView(progress,LinearLayout.LayoutParams(-1,dp(8)))
        val action=button(R.string.update_download) {
            if(updates.state.value.ready)installUpdate() else updates.download()
        }
        action.visibility=View.GONE
        val cancel=button(R.string.cancel) { updates.cancel() }.apply { visibility=View.GONE }
        screenJob=lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) {
            updates.state.collect { state->
                val description=buildList {
                    state.spec?.let { add(getString(R.string.update_available,it.version));add(it.notes) }
                    when {
                        state.checking->add(getString(R.string.update_checking))
                        state.verifying->add(getString(R.string.update_verifying))
                        state.downloading->add(getString(R.string.update_downloading,state.percent))
                    }
                    state.message?.let { add(getString(it)) }
                }.joinToString("\n\n")
                if(detail.text.toString()!=description)detail.text=description
                progress.visibility=if(state.downloading)View.VISIBLE else View.GONE
                progress.progress=state.percent
                ViewCompat.setStateDescription(progress,getString(R.string.percent_value,state.percent))
                action.visibility=if(state.spec!=null&&!state.downloading&&!state.verifying&&!state.checking)View.VISIBLE else View.GONE
                action.text=getString(if(state.ready)R.string.update_install else R.string.update_download)
                cancel.visibility=if(state.downloading||state.verifying)View.VISIBLE else View.GONE
            }
        } }
    }

    private fun installUpdate() {
        if(Build.VERSION.SDK_INT>=26&&!packageManager.canRequestPackageInstalls()) {
            MaterialAlertDialogBuilder(this).setMessage(R.string.update_install_permission)
                .setPositiveButton(R.string.settings) { _,_->
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:$packageName"))) }
                        .onFailure { setStatus(getString(R.string.update_install_error)) }
                }.setNegativeButton(R.string.cancel,null).show()
            return
        }
        lifecycleScope.launch {
            try {
                setStatus(getString(R.string.update_verifying))
                val file=weatherApp.updates.installFile()
                val uri=androidx.core.content.FileProvider.getUriForFile(this@MainActivity,"$packageName.updates",file)
                val install=Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri,"application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(install)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { setStatus(getString((e as? UpdateFailure)?.messageId?:R.string.update_install_error)) }
        }
    }

    private fun search() {
        picker=LocationPicker(this,lifecycleScope,model,{ navigate("countries") },{ coordinatesDialog() },{ explainLocation() },::select,::startVoiceSearch)
        body.addView(picker,LinearLayout.LayoutParams(-1,-1))
    }
    private fun placeButton(p:Place,parent:LinearLayout=body)=button(fmt.location(p),parent) { select(p) }
    private fun hourly() {
        val explicit=runCatching { LocalDate.ofEpochDay(model.route.substringAfter(':').toLong()) }.getOrNull()
        val chooser=Spinner(this).apply { contentDescription=getString(R.string.choose_day);minimumHeight=dp(48) };body.addView(chooser,LinearLayout.LayoutParams(-1,-2))
        val updated=label("",12f);updated.setPadding(dp(16),0,dp(16),dp(4));body.addView(updated)
        val list=RecyclerView(this).apply { layoutManager=LinearLayoutManager(this@MainActivity);clipToPadding=false;setPadding(dp(16),0,dp(16),dp(12)) }
        val rows=HourListAdapter();list.adapter=rows;body.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        var selected=explicit;var manual=explicit!=null;var dates=emptyList<LocalDate>();var spinnerChange=false;var shown=""
        fun draw() {
            val now=weatherApp.clock.instant();val fs=listOfNotNull(model.state.value.short,model.state.value.extended)
            val zone=fs.firstOrNull()?.zone?:return
            val date=if(manual)selected?:now.atZone(zone).toLocalDate() else now.atZone(zone).toLocalDate();selected=date
            val f=fs.filter { it.hourIndexes(date).isNotEmpty() }.maxByOrNull { it.saved }?:fs.first()
            updated.text=fmt.updated(f)
            rows.show(this,f,date,now)
            if(rows.itemCount==0)updated.text=fmt.date(date)+". "+getString(R.string.no_hours)
            if(!spinnerChange&&date in dates&&chooser.selectedItemPosition!=dates.indexOf(date)) { spinnerChange=true;chooser.setSelection(dates.indexOf(date));spinnerChange=false }
        }
        fun requireExtended(date:LocalDate?) {
            if(date!=null&&model.state.value.short?.hourIndexes(date).isNullOrEmpty()&&model.state.value.extended?.hourIndexes(date).isNullOrEmpty()&&!model.state.value.loading)model.load(extended=true)
        }
        chooser.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) {
                val date=dates.getOrNull(position)?:return
                if(date!=selected&&!spinnerChange) { manual=true;selected=date;model.route="hourly:${date.toEpochDay()}";draw();requireExtended(date) }
            }
        }
        observe { state->
            val f=state.short?:state.extended
            if(f!=null) {
                val today=weatherApp.clock.instant().atZone(f.zone).toLocalDate()
                val available=listOfNotNull(state.short,state.extended).flatMap { x->x.dayIndexes().mapNotNull { x.dailyDate(it) } }
                val next=(available+(0L..15L).map { today.plusDays(it) }).distinct().sorted()
                val key=next.joinToString()
                if(key!=shown) { shown=key;dates=next;spinnerChange=true;chooser.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,dates.map { fmt.date(it) });val d=if(manual)selected else today;selected=d;chooser.setSelection(dates.indexOf(d).coerceAtLeast(0));spinnerChange=false }
                draw()
            }
        }
        if(explicit!=null)requireExtended(explicit)
        else if(model.state.value.short==null)model.load()
    }
    private fun bindDays(parent:LinearLayout,rows:List<DailyRow>) {
        val wanted=rows.map { it.date }.toSet()
        for(i in parent.childCount-1 downTo 0)if((parent.getChildAt(i) as DayCard).date !in wanted)parent.removeViewAt(i)
        rows.forEachIndexed { i,row->
            val existing=parent.getChildAt(i) as? DayCard
            if(existing?.date==row.date)existing.bind(row)
            else {
                val current=(i until parent.childCount).map { parent.getChildAt(it) as DayCard }.firstOrNull { it.date==row.date }
                if(current!=null)parent.removeView(current)
                val card=current?:DayCard(row.date)
                card.bind(row);parent.addView(card,i)
            }
        }
    }
    private inner class DayCard(val date:LocalDate):MaterialCardView(this@MainActivity) {
        private val icon=WeatherIcon(this@MainActivity)
        private val text=label("",15f)
        private var previous:DailyRow?=null
        private var calendar:LocalDate?=null
        init {
            radius=dp(14).toFloat();cardElevation=0f;strokeWidth=dp(1)
            strokeColor=color(com.google.android.material.R.attr.colorOutlineVariant)
            isClickable=true;isFocusable=true
            layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(6) }
            setOnClickListener { navigate("day:${date.toEpochDay()}") }
            val inner=LinearLayout(context).apply {
                gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            inner.addView(icon,LinearLayout.LayoutParams(dp(40),dp(40)))
            text.setPadding(dp(10),0,0,0);inner.addView(text,LinearLayout.LayoutParams(0,-2,1f))
            addView(inner);ViewCompat.setScreenReaderFocusable(this,true)
            ViewCompat.setAccessibilityDelegate(this,object:AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(v:View,info:androidx.core.view.accessibility.AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(v,info);info.className="android.widget.Button"
                }
            })
        }
        fun bind(row:DailyRow) {
            val f=row.forecast
            val now=weatherApp.clock.instant()
            val today=now.atZone(f.zone).toLocalDate()
            if(previous==row&&calendar==today)return
            previous=row;calendar=today
            icon.code=row.number("weather_code")?.toInt()?:-1
            icon.visibility=if(WeatherCondition.of(icon.code)==null)View.GONE else View.VISIBLE
            text.text=fmt.dayCompact(f,row.index,now)
            contentDescription=fmt.day(f,row.index,true)
        }
    }
    private fun headingText(text:String,parent:LinearLayout=body) { parent.addView(label(text,19f,true)) }
    private fun daily() {
        body.addView(label(getString(R.string.long_forecast_note),14f))
        button(R.string.refresh) { model.load(extended=true,manual=true) }
        body.addView(label(getString(R.string.forecast_times),13f))
        val days=vertical();body.addView(days)
        body.addView(label(getString(R.string.source_short),12f))
        observe { state->
            bindDays(days,dailyRows(state.short,state.extended)
                .filter { it.date>=weatherApp.clock.instant().atZone(it.forecast.zone).toLocalDate() }.take(16))
        }
        model.load(extended=true)
    }
    private fun dayDetail() {
        val date=runCatching { LocalDate.ofEpochDay(model.route.substringAfter(':').toLong()) }.getOrNull()?:return
        headingText(fmt.date(date))
        val information=label("");body.addView(information)
        val updated=label("",13f);body.addView(updated)
        val icon=WeatherIcon(this);body.addView(icon,LinearLayout.LayoutParams(dp(72),dp(72)))
        val details=label("");body.addView(details)
        button(R.string.all_hours) { navigate("hourly:${date.toEpochDay()}") }
        body.addView(label(getString(R.string.long_forecast_note),14f));body.addView(label(getString(R.string.source_short),12f))
        var shown:DailyRow?=null
        observe { state->
            val row=dailyRows(state.short,state.extended).firstOrNull { it.date==date }
            if(row==null) { information.text=getString(R.string.no_weather);icon.visibility=View.GONE;return@observe }
            if(row==shown)return@observe
            shown=row
            val f=row.forecast;val index=row.index
            information.text=fmt.dayValues(f,index,true).joinToString(". ")
            updated.text=fmt.updated(f)
            icon.code=row.number("weather_code")?.toInt()?:-1
            icon.visibility=if(WeatherCondition.of(icon.code)==null)View.GONE else View.VISIBLE
            val metrics=listOf(
                R.string.wind to row.number("wind_speed_10m_max")?.let(fmt::speed),
                R.string.gusts to row.number("wind_gusts_10m_max")?.let(fmt::speed),
                R.string.uv to row.number("uv_index_max")?.let { fmt.number(it,1) },
                R.string.sunrise to f.instant(f.daily,"sunrise",index)?.let { fmt.date(it,f.zone,"HH:mm") },
                R.string.sunset to f.instant(f.daily,"sunset",index)?.let { fmt.date(it,f.zone,"HH:mm") }
            )
            details.text=metrics.mapNotNull { (id,value)->value?.let { getString(id)+": "+it } }.joinToString("\n")
            details.visibility=if(details.text.isEmpty())View.GONE else View.VISIBLE
        }
    }
    private fun favorites() {
        lifecycleScope.launch {
            val all=withContext(Dispatchers.IO) { store.favorites() }
            if(model.route!="favorites")return@launch
            if(all.isEmpty())body.addView(label(getString(R.string.no_favorites)))
            all.forEachIndexed { i,p->
                val row=card();placeButton(p,row)
                if(settings.place()?.key==p.key)row.addView(label(getString(R.string.primary),14f))
                val cached=withContext(Dispatchers.IO) { store.forecast(p,"short") }
                cached?.let {
                    val icon=WeatherIcon(this@MainActivity).apply {
                        code=it.current.number("weather_code")?.toInt()?:-1;night=it.current.number("is_day")==0.0
                    }
                    if(WeatherCondition.of(icon.code)!=null)row.addView(icon,LinearLayout.LayoutParams(dp(46),dp(46)))
                    row.addView(label(fmt.temp(it.current.number("temperature_2m"),true)+". "+fmt.condition(it.current.number("weather_code"))+". "+fmt.updated(it),14f))
                }
                button(R.string.set_primary,row) { settings.setPlace("primary",p);model.select(p);Background.schedule(this@MainActivity);render();lifecycleScope.launch(Dispatchers.IO) { Widgets.updateAll(this@MainActivity) } }
                if(i>0)button(R.string.move_up,row) { lifecycleScope.launch { withContext(Dispatchers.IO) { store.move(p,-1) };render() } }
                if(i<all.lastIndex)button(R.string.move_down,row) { lifecycleScope.launch { withContext(Dispatchers.IO) { store.move(p,1) };render() } }
                button(R.string.remove,row) { lifecycleScope.launch { withContext(Dispatchers.IO) { store.remove(p) };render() } }
            }
            button(R.string.search) { navigate("search") }
        }
    }
    private fun choice(id:Int,key:String,labels:List<Int>,values:List<String>,default:String,changed:(()->Unit)?=null) {
        val current=values.indexOf(settings.string(key,default)).coerceAtLeast(0)
        button(getString(id)+": "+getString(labels[current])) {
            MaterialAlertDialogBuilder(this).setTitle(id).setSingleChoiceItems(labels.map { getString(it) }.toTypedArray(),current) { dialog,index->
                settings.put(key,values[index]);dialog.dismiss();changed?.invoke()?:render()
            }.setNegativeButton(R.string.cancel,null).setOnDismissListener { restoreFocus() }.show()
        }
    }
    private fun toggle(id:Int,key:String,default:Boolean=false,action:(Boolean)->Unit={}) {
        val sw=MaterialSwitch(this).apply { text=getString(id);isChecked=settings.bool(key,default);minHeight=dp(56);layoutParams=LinearLayout.LayoutParams(-1,-2);setOnCheckedChangeListener { _,checked->settings.put(key,checked);action(checked) } };body.addView(sw)
    }
    private fun integer(id:Int,key:String,default:Int,min:Int,max:Int) {
        button(getString(id)+": "+settings.int(key,default)) {
            val holder=vertical().apply { setPadding(dp(22),0,dp(22),0) };val input=input(holder,id,settings.int(key,default).toString(),true)
            val dialog=MaterialAlertDialogBuilder(this).setTitle(id).setView(holder).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.save,null).create()
            dialog.setOnShowListener { dialog.getButton(-1).setOnClickListener {
                val value=input.text.toString().toIntOrNull()
                if(value==null||value !in min..max)input.error="$min–$max" else { settings.put(key,value);dialog.dismiss();render() }
            } };dialog.setOnDismissListener { restoreFocus() };dialog.show()
        }
    }
    private fun settingsScreen() {
        heading(R.string.general)
        choice(R.string.language,"language",listOf(R.string.system,R.string.russian,R.string.tajik),listOf("system","ru","tg"),"system") { recreate();lifecycleScope.launch(Dispatchers.IO) { Widgets.updateAll(this@MainActivity) } }
        choice(R.string.theme,"theme",listOf(R.string.system,R.string.light,R.string.dark),listOf("system","light","dark"),"system") { weatherApp.applyTheme();render() }
        button(getString(R.string.primary)+": "+(settings.place()?.title(fmt.language)?:getString(R.string.unknown))) { chooseCity("primary") }
        button(R.string.locate) { explainLocation() };button(R.string.coordinates) { coordinatesDialog() }
        heading(R.string.weather_units)
        choice(R.string.temperature_unit,"temp",listOf(R.string.celsius,R.string.fahrenheit),listOf("c","f"),"c") { render();updateWidgets() }
        choice(R.string.wind_unit,"wind",listOf(R.string.kmh,R.string.ms,R.string.mph),listOf("kmh","ms","mph"),"kmh") { render();updateWidgets() }
        choice(R.string.pressure_unit,"pressure",listOf(R.string.hpa,R.string.mmhg),listOf("hpa","mmhg"),"hpa")
        toggle(R.string.extra_metrics,"extra",true);toggle(R.string.brief,"brief",true);body.addView(label(getString(R.string.brief_help),14f))
        choice(R.string.hour_speech,"hour_speech",listOf(R.string.hour_brief,R.string.hour_detailed),listOf("brief","detailed"),"detailed")
        button(R.string.live_weather) { navigate("live") }
        button(R.string.app_updates) { navigate("updates") }
        heading(R.string.updates)
        toggle(R.string.auto_update,"auto",true) { Background.schedule(this) }
        val intervals=listOf(2,4,6,12)
        button(getString(R.string.interval)+": "+getString(listOf(R.string.hours_2,R.string.hours_4,R.string.hours_6,R.string.hours_12)[intervals.indexOf(settings.interval).coerceAtLeast(0)])) {
            MaterialAlertDialogBuilder(this).setTitle(R.string.interval).setSingleChoiceItems(arrayOf(getString(R.string.hours_2),getString(R.string.hours_4),getString(R.string.hours_6),getString(R.string.hours_12)),intervals.indexOf(settings.interval)) { d,i->settings.put("interval",intervals[i]);Background.schedule(this);d.dismiss();render() }.setNegativeButton(R.string.cancel,null).show()
        }
        body.addView(label(getString(R.string.background_note),14f));model.state.value.short?.let { body.addView(label(fmt.updated(it))) }
        button(R.string.refresh) { model.load(manual=true) }
        heading(R.string.notifications)
        toggle(R.string.notifications_enable,"notify") { enabled->
            if(enabled&&Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(this,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),42)
            Background.schedule(this)
        }
        toggle(R.string.notify_precip,"notify_precip",true);toggle(R.string.notify_wind,"notify_wind",true);toggle(R.string.notify_temp,"notify_temp",true)
        button(getString(R.string.notify_city)+": "+(settings.place("notify_place")?.title(fmt.language)?:getString(R.string.same_primary))) { chooseCity("notify_place") }
        toggle(R.string.quiet,"quiet",true);integer(R.string.quiet_start,"quiet_start",22,0,23);integer(R.string.quiet_end,"quiet_end",7,0,23)
        integer(R.string.threshold_wind,"wind_threshold",50,10,200);integer(R.string.threshold_temp,"temp_threshold",10,2,30);integer(R.string.threshold_rain,"rain_threshold",60,1,100)
        body.addView(label(getString(R.string.notify_note),14f))
        heading(R.string.data)
        val cache=label(getString(R.string.cache_size,fmt.number(store.cacheBytes()/1024.0,1)));body.addView(cache)
        button(R.string.clear_cache) { lifecycleScope.launch { withContext(Dispatchers.IO) { store.clearCache();Widgets.updateAll(this@MainActivity) };cache.text=getString(R.string.cache_size,"0");setStatus(getString(R.string.saved)) } }
        heading(R.string.api_diagnostics)
        val usageSummary=label("",14f).also(body::addView)
        val usageLast=label("",14f).also(body::addView)
        val usagePause=label("",14f).also(body::addView)
        button(R.string.reset) { MaterialAlertDialogBuilder(this).setMessage(R.string.reset_confirm).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.ok) { _,_->
            val keep=settings.prefs.all.filterKeys { it.startsWith("widget_")||it=="primary"||it=="last"||(it=="cooldown"||it.startsWith("cooldown_")||it.startsWith("unavailable_"))||it=="recent_v1"||it=="search_country"||it.startsWith("sent_")||it.startsWith("attempt_") }
            val e=settings.prefs.edit().clear();keep.forEach { (k,v)->if(v is String)e.putString(k,v) };e.apply();Background.schedule(this);weatherApp.applyTheme();recreate()
        }.setOnDismissListener { restoreFocus() }.show() }
        observe {
            val api=withContext(Dispatchers.IO) { weatherApp.usage.stats() }
            fun showText(view:TextView,message:String) {
                if(view.text.toString()!=message)view.text=message
            }
            showText(usageSummary,getString(R.string.api_summary,api.requests,fmt.number(api.cost/100.0,2),
                api.hits,api.rejected,api.limited))
            showText(usageLast,getString(R.string.api_last,api.lastSuccess?.let(fmt::apiDate)?:getString(R.string.unknown)))
            showText(usagePause,api.restriction?.let(fmt::apiRestriction)?:getString(R.string.api_no_restriction))
        }
        heading(R.string.about);button(R.string.about) { navigate("about") };button(R.string.sources) { navigate("sources") };button(R.string.privacy) { navigate("privacy") }
    }
    private fun updateWidgets() { lifecycleScope.launch(Dispatchers.IO) { Widgets.updateAll(this@MainActivity) } }
    private fun chooseCity(key:String) {
        lifecycleScope.launch {
            val favorites=withContext(Dispatchers.IO) { store.favorites() }
            val options=(listOfNotNull(model.state.value.place,settings.place())+favorites).distinctBy { it.key }
            val names=if(key=="notify_place")listOf(getString(R.string.same_primary))+options.map { fmt.location(it) } else options.map { fmt.location(it) }
            if(names.isEmpty()) { setStatus(getString(R.string.choose_primary));navigate("search");return@launch }
            MaterialAlertDialogBuilder(this@MainActivity).setTitle(if(key=="primary")R.string.primary else R.string.notify_city).setItems(names.toTypedArray()) { _,i ->
                val selected=if(key=="notify_place")options.getOrNull(i-1) else options.getOrNull(i)
                settings.setPlace(key,selected);if(key=="primary"&&selected!=null)model.select(selected);Background.schedule(this@MainActivity);updateWidgets();render()
            }.setNegativeButton(R.string.cancel,null).setOnDismissListener { restoreFocus() }.show()
        }
    }
    private fun info(id:Int) {
        body.addView(label(if(id==R.string.about_body)getString(id,BuildConfig.VERSION_NAME) else getString(id)))
        if(id==R.string.privacy_body)body.addView(label(getString(R.string.updates_privacy)))
        if(id==R.string.sources_body) {
            body.addView(label(getString(R.string.audio_credits)))
            button("CC0 1.0 / CC BY 3.0") {
                startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://creativecommons.org/licenses/by/3.0/")))
            }
            button(getString(R.string.live_sound)) {
                startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://commons.wikimedia.org/wiki/File:Thunder.ogg")))
            }
        }
        if(id==R.string.sources_body) {
            body.addView(label(getString(R.string.source_osm)))
            for((name,url) in listOf("Open-Meteo" to "https://open-meteo.com/","GeoNames" to "https://www.geonames.org/","OpenStreetMap · ODbL" to "https://www.openstreetmap.org/copyright","CC BY 4.0" to "https://creativecommons.org/licenses/by/4.0/"))button(name) { runCatching { startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url))) } }
        }
    }
}

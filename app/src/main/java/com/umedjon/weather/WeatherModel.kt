package com.umedjon.weather

import android.app.Application
import androidx.lifecycle.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class RefreshStatus(val loading:Boolean=false,val error:Int?=null,val retryAt:Long?=null,val notice:Int?=null,val observedAt:Long=0)
data class WeatherState(
    val place:Place?=null,val short:Forecast?=null,val extended:Forecast?=null,
    val shortStatus:RefreshStatus=RefreshStatus(),val longStatus:RefreshStatus=RefreshStatus()
) {
    val loading get()=shortStatus.loading||longStatus.loading
}
class WeatherModel(application:Application):AndroidViewModel(application) {
    private val app=application as WeatherApp
    val state=MutableStateFlow(WeatherState(place=app.settings.place("last")?:app.settings.place()))
    val time=MutableStateFlow(app.clock.instant())
    private var job:Job?=null
    private var extendedJob:Job?=null
    var country=app.settings.string("search_country","TJ")
    val geoPath=mutableListOf<GeoPath>()
    var allPlaces=false
    var geoOffset=0
    val catalogProgress=MutableStateFlow(CatalogProgress())
    private var catalogJob:Job?=null
    private var generation=0L
    private val manualPending=BooleanArray(2)
    fun downloadCatalog() {
        if(catalogJob?.isActive==true||country.isBlank())return
        val cc=country
        catalogProgress.value=CatalogProgress(cc,R.string.catalog_downloading,0,true)
        catalogJob=viewModelScope.launch { app.catalog.download(cc) { catalogProgress.value=it } }
    }
    fun cancelCatalog() { app.catalog.cancel(catalogProgress.value.country.ifBlank { country });catalogJob?.cancel();catalogProgress.value=CatalogProgress(country) }
    fun chooseCountry(cc:String) { country=cc;geoPath.clear();geoOffset=0;allPlaces=false;query="";app.settings.put("search_country",cc) }
    var route="home"
    var query=""
    var renaming=false
    val stack=mutableListOf<String>()
    fun select(p:Place) {
        generation++
        job?.cancel();extendedJob?.cancel();job=null;extendedJob=null
        manualPending.fill(false)
        app.settings.setPlace("last",p)
        if(app.settings.place()==null)app.settings.setPlace("primary",p)
        app.settings.recentAdd(p);state.value=WeatherState(place=p);load()
    }
    suspend fun rename(p:Place) {
        withContext(Dispatchers.IO) { app.store.replaceFavorite(p);app.settings.replacePlace(p) }
        if(state.value.place?.key==p.key)state.value=state.value.copy(place=p)
        withContext(Dispatchers.IO) { Widgets.updateAll(app) }
    }
    fun load(extended:Boolean=false,manual:Boolean=false) {
        val p=state.value.place?:return
        val slot=if(extended)1 else 0
        if(manual)manualPending[slot]=true
        if((if(extended)extendedJob else job)?.isActive==true)return
        val selected=generation
        fun show(status:RefreshStatus,forecast:Forecast?) {
            if(selected!=generation)return
            val current=state.value
            state.value=if(extended)current.copy(extended=forecast?:current.extended,longStatus=status)
                else current.copy(short=forecast?:current.short,shortStatus=status)
        }
        val pending=viewModelScope.launch {
            try {
                show(RefreshStatus(loading=true),null)
                val cache=app.repository.cached(p,extended)
                if(!extended&&state.value.extended==null) {
                    val long=app.repository.cached(p,true)
                    if(selected==generation&&state.value.extended==null)state.value=state.value.copy(extended=long)
                }
                if(cache!=null)show(RefreshStatus(loading=true),cache)
                if(cache!=null&&!extended&&!manualPending[slot]&&!app.settings.bool("auto",true))return@launch
                val r=app.repository.load(p,extended,manualPending[slot])
                val notice=if(manualPending[slot]&&r.error==null)
                    if(r.downloaded)R.string.weather_updated else R.string.weather_fresh else null
                show(RefreshStatus(error=r.error,retryAt=r.retryAt,notice=notice,observedAt=System.currentTimeMillis()),r.forecast)
                if(r.error==null)viewModelScope.launch(Dispatchers.IO) {
                    Widgets.updateAll(app)
                    val notifyPlace=app.settings.place("notify_place")?:app.settings.place()
                    if(!extended&&notifyPlace?.key==p.key&&r.forecast!=null)Alerts.check(app,p,r.forecast)
                }
            } finally {
                if(selected==generation) {
                    manualPending[slot]=false
                    val current=if(extended)state.value.longStatus else state.value.shortStatus
                    if(current.loading)show(current.copy(loading=false),null)
                }
            }
        }
        if(extended)extendedJob=pending else job=pending
    }
}

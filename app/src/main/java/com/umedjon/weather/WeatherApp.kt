package com.umedjon.weather

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.appcompat.app.AppCompatDelegate

class WeatherApp:Application(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().setMinimumLoggingLevel(android.util.Log.ERROR).build()

    var clock:java.time.Clock=java.time.Clock.systemUTC()
    lateinit var updates:AppUpdates;private set
    lateinit var settings:Settings;private set
    lateinit var store:Storage;private set
    lateinit var repository:WeatherRepository;private set
    lateinit var usage:ApiUsage;private set
    lateinit var geocoding:Geocoding;private set
    lateinit var catalog:Catalog;private set
    override fun onCreate() {
        super.onCreate();Diagnostics.init(this);settings=Settings(this);store=Storage(this)
        usage=ApiUsage(store,UsageSample.system(this))
        val connectivity=getSystemService(ConnectivityManager::class.java)
        val http=Http(store,settings,online={
            connectivity==null||connectivity.activeNetwork?.let { network->
                connectivity.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }==true
        },usage=usage)
        repository=WeatherRepository(store,settings,OpenMeteo(http),usage=usage);geocoding=Geocoding(http,store,usage);catalog=Catalog(this)
        updates=AppUpdates(this)
        applyTheme();Background.schedule(this)
    }
    fun applyTheme() { AppCompatDelegate.setDefaultNightMode(when(settings.string("theme","system")) { "light"->AppCompatDelegate.MODE_NIGHT_NO;"dark"->AppCompatDelegate.MODE_NIGHT_YES;else->AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM }) }
}
val Context.weatherApp get()=applicationContext as WeatherApp

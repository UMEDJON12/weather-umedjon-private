package com.umedjon.weather

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlin.coroutines.resume

internal class LocationNames(private val context:Context,private val catalog:Catalog) {
    private val settings=Settings(context)

    suspend fun resolve(lat:Double,lon:Double,accuracy:Float?,allowCached:Boolean):Place {
        val point=Place("coord:"+Policy.placeKey(lat,lon),"",lat,lon,accuracy=accuracy)
        val local=withContext(Dispatchers.IO) { runCatching { catalog.reverseTajikistan(lat,lon,accuracy) }.getOrNull() }
        if(local!=null)return local
        val now=System.currentTimeMillis()
        val cached=settings.place("gps_name")
        if(allowCached&&cached!=null&&settings.string("gps_name_language")==settings.language()&&
            now-(settings.string("gps_name_time").toLongOrNull()?:0) in 0..86_400_000L&&
            GeoBoundary.distance(lat,lon,cached.lat,cached.lon)<=100&&
            (accuracy?:Float.POSITIVE_INFINITY)<=150&&(cached.accuracy?:Float.POSITIVE_INFINITY)<=150)
            return cached.copy(id=point.id,lat=lat,lon=lon,accuracy=accuracy,nameSource="saved")
        if(!Geocoder.isPresent())return point
        val result=withTimeoutOrNull(5_000) { addresses(lat,lon) }.orEmpty()
        val match=result.firstNotNullOfOrNull { address(point,it) }?:return point
        settings.prefs.edit().putString("gps_name",match.json().toString()).putString("gps_name_time",now.toString())
            .putString("gps_name_language",settings.language()).apply()
        return match
    }

    private fun address(p:Place,a:Address):Place? {
        fun clean(s:String?)=s?.trim().orEmpty().takeIf { it.any(Char::isLetter)&&it.none(Char::isISOControl) }.orEmpty()
        val cc=a.countryCode.orEmpty().uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z]{2}")) }.orEmpty()
        val region=clean(a.adminArea)
        val district=clean(a.subAdminArea)
        val locality=clean(a.locality).takeIf { (p.accuracy?:Float.POSITIVE_INFINITY)<=150 }.orEmpty()
        val name=listOf(locality,district,region,clean(a.countryName)).firstOrNull { it.isNotBlank() }?:return null
        return p.copy(name=name,country=cc,region=region,district=district,nameSource="android")
    }

    @Suppress("DEPRECATION")
    private suspend fun addresses(lat:Double,lon:Double):List<Address> = suspendCancellableCoroutine { continuation->
        val g=Geocoder(context,Locale.forLanguageTag(settings.language()))
        if(Build.VERSION.SDK_INT>=33) {
            try {
                g.getFromLocation(lat,lon,3,object:Geocoder.GeocodeListener {
                    override fun onGeocode(addresses:MutableList<Address>) { continuation.resume(addresses) }
                    override fun onError(errorMessage:String?) { continuation.resume(emptyList()) }
                })
            } catch(_:Exception) { continuation.resume(emptyList()) }
        } else {
            val task=legacy.submit { continuation.resume(runCatching { g.getFromLocation(lat,lon,3).orEmpty() }.getOrDefault(emptyList())) }
            continuation.invokeOnCancellation { task.cancel(true) }
        }
    }

    companion object { private val legacy=Executors.newSingleThreadExecutor() }
}

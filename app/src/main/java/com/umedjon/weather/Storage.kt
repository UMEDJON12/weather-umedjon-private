package com.umedjon.weather

import android.content.*
import android.content.res.Configuration
import android.database.sqlite.*
import org.json.*
import java.util.Locale

class Settings(context:Context) {
    val prefs=context.getSharedPreferences("preferences_v1",Context.MODE_PRIVATE)
    fun string(k:String,default:String="")=prefs.getString(k,default)?:default
    fun bool(k:String,default:Boolean=false)=prefs.getBoolean(k,default)
    fun int(k:String,default:Int)=prefs.getInt(k,default)
    fun put(k:String,v:String) { prefs.edit().putString(k,v).apply() }
    fun put(k:String,v:Boolean) { prefs.edit().putBoolean(k,v).apply() }
    fun put(k:String,v:Int) { prefs.edit().putInt(k,v).apply() }
    fun place(key:String="primary"):Place?=runCatching { Place.from(JSONObject(string(key))) }.getOrNull()
    fun setPlace(key:String,p:Place?) { put(key,p?.json()?.toString()?:"") }
    fun replacePlace(p:Place) {
        val editor=prefs.edit()
        val json=p.json().toString()
        for(key in prefs.all.keys) {
            if((key=="primary"||key=="last"||key=="notify_place"||key.startsWith("widget_"))&&place(key)?.key==p.key)editor.putString(key,json)
        }
        val entries=JSONArray()
        recent().forEach { entries.put(if(it.key==p.key)p.json() else it.json()) }
        editor.putString("recent_v1",entries.toString()).apply()
    }
    fun recent():List<Place> = runCatching { val a=JSONArray(string("recent_v1","[]"));(0 until a.length()).map { Place.from(a.getJSONObject(it)) } }.getOrDefault(emptyList())
    fun recentAdd(p:Place) { val a=JSONArray();(listOf(p)+recent().filter { it.key!=p.key }).take(10).forEach { a.put(it.json()) };put("recent_v1",a.toString()) }
    val interval get()=int("interval",2).coerceIn(2,12)
    fun language():String=when(string("language","system")) { "ru"->"ru"; "tg"->"tg"; else->if(Locale.getDefault().language=="tg") "tg" else "ru" }
}
object Localization {
    fun context(base:Context):Context {
        val config=Configuration(base.resources.configuration)
        config.setLocale(Locale(Settings(base).language()))
        return base.createConfigurationContext(config)
    }
}
class Storage(context:Context):SQLiteOpenHelper(context,"weather_v1.db",null,2) {
    init { setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE forecasts(place_key TEXT NOT NULL,kind TEXT NOT NULL,body TEXT NOT NULL,saved INTEGER NOT NULL,PRIMARY KEY(place_key,kind))")
        db.execSQL("CREATE TABLE favorites(id TEXT PRIMARY KEY,place_key TEXT UNIQUE NOT NULL,body TEXT NOT NULL,position INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE searches(query TEXT PRIMARY KEY,body TEXT NOT NULL,saved INTEGER NOT NULL)")
        createUsageTables(db)
    }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int) {
        require(old==1&&new==2) { "Migration required" }
        createUsageTables(db)
    }
    private fun createUsageTables(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE api_clock(id INTEGER PRIMARY KEY, boot INTEGER, elapsed INTEGER, stamp INTEGER, utc INTEGER)")
        db.execSQL("CREATE TABLE api_window(stamp INTEGER NOT NULL, lane TEXT NOT NULL, cost INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX api_window_time ON api_window(stamp)")
        db.execSQL("""CREATE TABLE api_stats(day TEXT PRIMARY KEY, requests INTEGER NOT NULL DEFAULT 0,
            cost INTEGER NOT NULL DEFAULT 0, hits INTEGER NOT NULL DEFAULT 0, rejected INTEGER NOT NULL DEFAULT 0,
            limited INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE TABLE api_limits(scope TEXT PRIMARY KEY, until INTEGER NOT NULL, reason TEXT NOT NULL)")
        db.execSQL("CREATE TABLE api_success(id INTEGER PRIMARY KEY, saved INTEGER NOT NULL)")
    }
    fun forecast(p:Place,kind:String):Forecast? {
        // Pre-1.0.5 cache rows only have a rounded coordinate key. Reuse them
        // until this coordinate cell has a forecast with verified request coordinates.
        val sql="""SELECT body,saved FROM forecasts
            WHERE kind=? AND (place_key=? OR (place_key=? AND NOT EXISTS
                (SELECT 1 FROM forecasts exact WHERE exact.kind=? AND exact.place_key LIKE ?)))
            ORDER BY place_key=? DESC LIMIT 1"""
        return readableDatabase.rawQuery(sql,arrayOf(kind,p.weatherKey,p.key,kind,p.key+":%",p.weatherKey)).use { c ->
            if(!c.moveToFirst())null else runCatching { Forecast.parse(c.getString(0),c.getLong(1)) }.getOrNull()
        }
    }
    fun save(p:Place,kind:String,f:Forecast) {
        writableDatabase.insertWithOnConflict("forecasts",null,ContentValues().apply { put("place_key",p.weatherKey);put("kind",kind);put("body",f.raw.toString());put("saved",f.saved) },SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.execSQL("DELETE FROM forecasts WHERE saved < ?",arrayOf(f.saved-30L*86400000))
    }
    fun favorites():List<Place> = readableDatabase.rawQuery("SELECT body FROM favorites ORDER BY position,id",null).use { c -> buildList { while(c.moveToNext())runCatching { Place.from(JSONObject(c.getString(0))) }.getOrNull()?.let(::add) } }
    fun favorite(p:Place)=readableDatabase.rawQuery("SELECT id FROM favorites WHERE place_key=?",arrayOf(p.key)).use { it.moveToFirst() }
    fun add(p:Place) {
        // A single INSERT appends after the highest position, even after deletions
        // and when two additions arrive concurrently. Coordinate/ID conflicts stay ignored.
        writableDatabase.execSQL(
            "INSERT OR IGNORE INTO favorites(id,place_key,body,position) SELECT ?,?,?,COALESCE(MAX(position),-1)+1 FROM favorites",
            arrayOf(p.id,p.key,p.json().toString())
        )
    }
    fun replaceFavorite(p:Place) {
        writableDatabase.update("favorites",ContentValues().apply { put("body",p.json().toString()) },
            "place_key=?",arrayOf(p.key))
    }
    fun remove(p:Place) { writableDatabase.delete("favorites","place_key=?",arrayOf(p.key)) }
    fun move(p:Place,delta:Int) {
        val all=favorites().toMutableList();val i=all.indexOfFirst { it.key==p.key };val j=i+delta
        if(i<0||j !in all.indices)return
        java.util.Collections.swap(all,i,j)
        writableDatabase.beginTransaction();try { all.forEachIndexed { n,place->writableDatabase.execSQL("UPDATE favorites SET position=? WHERE place_key=?",arrayOf(n,place.key)) };writableDatabase.setTransactionSuccessful() } finally { writableDatabase.endTransaction() }
    }
    fun search(q:String):List<Place>? = readableDatabase.rawQuery("SELECT body,saved FROM searches WHERE query=?",arrayOf(q)).use { c ->
        if(!c.moveToFirst()||!Policy.fresh(c.getLong(1),System.currentTimeMillis(),7*86400000L))null
        else runCatching { val a=JSONArray(c.getString(0));(0 until a.length()).map { Place.from(a.getJSONObject(it)) } }.getOrNull()
    }
    fun saveSearch(q:String,places:List<Place>) {
        val a=JSONArray();places.forEach { a.put(it.json()) }
        writableDatabase.insertWithOnConflict("searches",null,ContentValues().apply { put("query",q);put("body",a.toString());put("saved",System.currentTimeMillis()) },SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.execSQL("DELETE FROM searches WHERE query NOT IN (SELECT query FROM searches ORDER BY saved DESC LIMIT 100)")
    }
    fun cacheBytes():Long=readableDatabase.rawQuery("SELECT COALESCE(SUM(LENGTH(body)),0) FROM forecasts",null).use { it.moveToFirst();it.getLong(0) }
    fun clearCache() { writableDatabase.delete("forecasts",null,null) }
}

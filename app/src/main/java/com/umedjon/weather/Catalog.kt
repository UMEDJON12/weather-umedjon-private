package com.umedjon.weather

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.StatFs
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import org.json.*
import java.io.*
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class Country(val code:String,val name:String,val ru:String,val tg:String) {
    fun title(language:String)=if(language=="tg")tg.ifBlank { ru.ifBlank { name } } else ru.ifBlank { name }
}
data class GeoEntry(val place:Place,val parent:String,val level:Int) { val isArea get()=level<4 }
data class GeoPage(val entries:List<GeoEntry>,val count:Int)
data class GeoPath(val id:String,val title:String)
data class CatalogProgress(val country:String="",val phase:Int=0,val percent:Int=0,val busy:Boolean=false,val error:Int?=null)
class CatalogException(val messageId:Int):IOException()

/** Independent country databases. Installing a new catalogue never changes user weather/favorites DBs. */
class Catalog(private val context:Context) {
    companion object { const val UNASSIGNED="@unassigned" }
    private val prefs=context.getSharedPreferences("catalogues_v2",Context.MODE_PRIVATE)
    private val directory=File(context.filesDir,"catalogues-v2").apply { mkdirs() }
    private val installGate=Mutex()
    private val calls=ConcurrentHashMap<String,Call>()
    private val client=OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS).readTimeout(45,TimeUnit.SECONDS).callTimeout(15,TimeUnit.MINUTES).retryOnConnectionFailure(false).build()
    val countries:List<Country> by lazy {
        val array=JSONArray(context.assets.open("countries.json").bufferedReader().use { it.readText() })
        (0 until array.length()).map { i->val x=array.getJSONObject(i);Country(x.getString("code"),x.getString("name"),x.optString("ru"),x.optString("tg")) }
    }
    private fun installed(country:String):File? {
        require(country.matches(Regex("[A-Z]{2}")))
        val path=prefs.getString("path_$country",null)?.let { File(directory,it) }
        if(country!="TJ"&&path?.isFile==true)return path
        if(country=="TJ") synchronized(this) {
            val target=File(directory,"TJ-builtin-4.db")
            if(!target.isFile) {
                val temp=File(directory,"TJ-builtin-4.tmp")
                context.assets.open("tajikistan_v4.db").use { input->temp.outputStream().use { input.copyTo(it) } }
                validate(temp,"TJ");check(temp.renameTo(target))
            }
            return target
        }
        return null
    }
    fun available(country:String)=installed(country)!=null
    private fun open(country:String):SQLiteDatabase?=installed(country)?.let { SQLiteDatabase.openDatabase(it.path,null,SQLiteDatabase.OPEN_READONLY) }
    fun count(country:String):Int=open(country)?.use { db->db.rawQuery("SELECT COUNT(*) FROM places",null).use { it.moveToFirst();it.getInt(0) } }?:0
    private fun entry(c:Cursor):GeoEntry {
        val language=Settings(context).language()
        fun s(k:String)=c.getColumnIndex(k).takeIf { it>=0 }?.let { c.getString(it) }?:""
        fun display(prefix:String)=if(language=="tg")s(prefix+"_tg").ifBlank { s(prefix+"_ru").ifBlank { s(prefix+"_name") } } else s(prefix+"_ru").ifBlank { s(prefix+"_name") }
        val cc=s("cc")
        return GeoEntry(Place(s("id"),s("name"),c.getDouble(c.getColumnIndexOrThrow("lat")),c.getDouble(c.getColumnIndexOrThrow("lon")),cc,
            if(cc=="TJ")s("region") else display("rg").ifBlank { s("region") },display("ds").ifBlank { s("district") },s("kind"),s("zone"),s("ru"),s("tg"),
            display("jm").ifBlank { if(s("id")==Place.SOMONIYON)"Сомониён" else "" },"catalog"),s("parent"),c.getInt(c.getColumnIndexOrThrow("level")))
    }
    private val joined="SELECT p.*,r.name rg_name,r.ru rg_ru,r.tg rg_tg,d.name ds_name,d.ru ds_ru,d.tg ds_tg,j.name jm_name,j.ru jm_ru,j.tg jm_tg FROM places p LEFT JOIN places r ON r.id=p.region_id LEFT JOIN places d ON d.id=p.district_id LEFT JOIN places j ON j.id=p.local_id "
    fun get(country:String,id:String):GeoEntry?=open(country)?.use { db->db.rawQuery(joined+"WHERE p.id=?",arrayOf(id)).use { if(it.moveToFirst())entry(it) else null } }
    fun reverseTajikistan(lat:Double,lon:Double,accuracy:Float?):Place? {
        if(lat !in 36.0..42.0||lon !in 66.0..76.0)return null
        val radius=maxOf(accuracy?.toDouble()?:2_000.0,20.0)
        val y=radius/110_900
        val x=y/kotlin.math.cos(Math.toRadians(lat))
        return open("TJ")?.use { db->
            val areas=mutableMapOf<Int,MutableSet<String>>()
            db.rawQuery("SELECT id,level,shape FROM boundaries WHERE west<=? AND south<=? AND east>=? AND north>=?",
                arrayOf((lon-x).toString(),(lat-y).toString(),(lon+x).toString(),(lat+y).toString())).use { c->
                while(c.moveToNext())if(GeoBoundary.contains(c.getBlob(2),lat,lon,radius))
                    areas.getOrPut(c.getInt(1),::mutableSetOf).add(c.getString(0))
            }
            fun area(level:Int)=areas[level]?.singleOrNull()?.let { id->
                db.rawQuery(joined+"WHERE p.id=?",arrayOf(id)).use { if(it.moveToFirst())entry(it) else null }
            }
            val region=area(1)?:return@use null
            val district=area(2)?.takeIf { it.parent==region.place.id }
            val jamoat=area(3)?.takeIf { it.parent==district?.place?.id }
            val broad=(jamoat?:district?:region).place
            var nearby:Place?=null
            if(district!=null&&radius<=150) {
                val yMax=400.0/110_900
                val xMax=yMax/kotlin.math.cos(Math.toRadians(lat))
                val candidates=db.rawQuery(joined+"""WHERE p.district_id=? AND p.kind LIKE 'P%'
                    AND p.kind NOT IN ('PPLQ','PPLW','PPLH') AND p.lat BETWEEN ? AND ? AND p.lon BETWEEN ? AND ?""",
                    arrayOf(district.place.id,(lat-yMax).toString(),(lat+yMax).toString(),(lon-xMax).toString(),(lon+xMax).toString())).use { c->
                    buildList { while(c.moveToNext())if(jamoat==null||c.getString(c.getColumnIndexOrThrow("local_id"))==jamoat.place.id) {
                        val place=entry(c).place
                        add(place to GeoBoundary.distance(lat,lon,place.lat,place.lon))
                    } }.sortedBy { it.second }
                }
                val best=candidates.firstOrNull()
                if(best!=null&&best.second+radius<=400&&
                    (candidates.getOrNull(1)?.second?:Double.POSITIVE_INFINITY)>best.second+2*radius)nearby=best.first
            }
            val language=Settings(context).language()
            (nearby?:broad).copy(id="coord:"+Policy.placeKey(lat,lon),lat=lat,lon=lon,
                district=district?.place?.title(language).orEmpty(),
                jamoat=jamoat?.place?.title(language)?:nearby?.takeIf { it.id==Place.SOMONIYON }?.jamoat.orEmpty(),
                nameSource=if(nearby==null)"boundary" else "nearby",accuracy=accuracy,geographicId=(nearby?:broad).id)
        }
    }
    fun unassignedCount(country:String)=lookup(country,parent=UNASSIGNED).count
    fun search(query:String):List<Place> = lookup("TJ",query=query).entries.map { it.place }
    /** Prefix search starts at one normalized letter; scope descendants use the indexed parent tree. */
    fun lookup(country:String,parent:String="",query:String="",offset:Int=0,allPlaces:Boolean=false,limit:Int=60):GeoPage {
        val db=open(country)?:return GeoPage(emptyList(),0)
        return db.use {
            val normalized=Policy.normalize(query).take(100)
            val args=mutableListOf<String>();val conditions=mutableListOf<String>()
            var cte=""
            if(parent==UNASSIGNED)conditions.add("p.parent='' AND p.level>1")
            else if(parent.isNotBlank()) {
                if(normalized.isNotBlank()||allPlaces) { cte="WITH RECURSIVE subtree(id) AS(SELECT ? UNION ALL SELECT x.id FROM places x JOIN subtree s ON x.parent=s.id WHERE x.id!=x.parent) ";args.add(parent);conditions.add("p.id IN (SELECT id FROM subtree)") }
                else { conditions.add("p.parent=?");args.add(parent) }
            } else if(normalized.isBlank()&&!allPlaces)conditions.add("p.parent='' AND p.level=1")
            if(allPlaces)conditions.add("p.kind LIKE 'P%'")
            if(normalized.isNotBlank()) {
                val match=normalized.split(" ").filter { it.isNotBlank() }.joinToString(" ") { "$it*" }
                conditions.add("p.id IN (SELECT place_id FROM names WHERE names MATCH ?)");args.add(match)
            }
            val where=if(conditions.isEmpty())"" else "WHERE "+conditions.joinToString(" AND ")
            val count=db.rawQuery(cte+"SELECT COUNT(*) FROM places p $where",args.toTypedArray()).use { c->c.moveToFirst();c.getInt(0) }
            val order=if(normalized.isBlank())"p.level ASC,p.pop DESC,p.norm,p.id" else "CASE WHEN p.norm=? THEN 0 WHEN p.norm LIKE ? ESCAPE '\\' THEN 1 ELSE 2 END,p.level ASC,p.pop DESC,p.norm,p.id"
            val ranked=args.toMutableList();if(normalized.isNotBlank()) { ranked.add(normalized);ranked.add(normalized+"%") }
            val rows=db.rawQuery(cte+joined+where+" ORDER BY "+order+" LIMIT ? OFFSET ?",(ranked+listOf(limit.coerceIn(1,100).toString(),offset.coerceAtLeast(0).toString())).toTypedArray()).use { c->buildList { while(c.moveToNext())add(entry(c)) } }
            GeoPage(rows,count)
        }
    }
    fun lookupGlobal(query:String,offset:Int=0,allPlaces:Boolean=false,limit:Int=60):GeoPage {
        val installed=countries.map { it.code }.filter { available(it) }
        var skip=offset;var count=0;val rows=mutableListOf<GeoEntry>()
        for(cc in installed) {
            val page=lookup(cc,query=query,offset=0,allPlaces=allPlaces,limit=1);count+=page.count
            if(skip>=page.count) { skip-=page.count;continue }
            if(rows.size<limit) { rows+=lookup(cc,query=query,offset=skip,allPlaces=allPlaces,limit=limit-rows.size).entries;skip=0 }
        }
        return GeoPage(rows,count)
    }
    fun cancel(country:String) { calls[country]?.cancel() }
    suspend fun download(country:String,onProgress:(CatalogProgress)->Unit) = withContext(Dispatchers.IO) {
        installGate.withLock {
            require(countries.any { it.code==country })
            val base=File(context.cacheDir,"catalog-$country.zip");val alt=File(context.cacheDir,"catalog-$country-alternate.zip")
            try {
                transfer(country,"https://download.geonames.org/export/dump/$country.zip",base,onProgress)
                currentCoroutineContext().ensureActive()
                // The main export already contains aliases; language-specific tags improve display names.
                val alternate=try { transfer(country,"https://download.geonames.org/export/dump/alternatenames/$country.zip",alt,onProgress,R.string.catalog_names_downloading);alt } catch(e:CancellationException) { throw e } catch(_:IOException) { null }
                installArchive(country,base,alternate) { percent->onProgress(CatalogProgress(country,R.string.catalog_importing,percent,true)) }
                onProgress(CatalogProgress(country,R.string.catalog_ready,100,false))
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { onProgress(CatalogProgress(country,error=(e as? CatalogException)?.messageId?:R.string.catalog_failed)) }
            finally { calls.remove(country);base.delete();alt.delete() }
        }
    }
    private suspend fun transfer(country:String,url:String,target:File,onProgress:(CatalogProgress)->Unit,phase:Int=R.string.catalog_downloading) {
        val call=client.newCall(Request.Builder().url(url).header("User-Agent","Weather-UMEDJON/1.0.3 (non-commercial catalogue download)").build());calls[country]=call
        val response=suspendCancellableCoroutine<Response> { continuation->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object:Callback {
                override fun onFailure(call:Call,e:IOException) { if(continuation.isActive)continuation.resumeWith(Result.failure(e)) }
                override fun onResponse(call:Call,r:Response) { continuation.resume(r) { _,value,_->value.close() } }
            })
        }
        response.use { r->
            if(!r.isSuccessful)throw CatalogException(if(r.code==404)R.string.catalog_unavailable else R.string.catalog_failed)
            val body=r.body?:throw CatalogException(R.string.catalog_failed)
            val size=body.contentLength()
            if(size>160L*1024*1024||StatFs(directory.path).availableBytes<maxOf(256L*1024*1024,if(size>0)size*8 else 0))throw CatalogException(R.string.catalog_no_space)
            body.byteStream().use { input->target.outputStream().use { output->
                var bytes=0L;var last=-1;val buffer=ByteArray(32768)
                while(true) {
                    currentCoroutineContext().ensureActive();val n=input.read(buffer);if(n<0)break
                    bytes+=n;if(bytes>160L*1024*1024)throw CatalogException(R.string.catalog_failed)
                    output.write(buffer,0,n)
                    val percent=if(size>0)(bytes*100/size).toInt().coerceIn(0,99) else 0
                    if(percent/5!=last) { last=percent/5;onProgress(CatalogProgress(country,phase,percent,true)) }
                }
                if(size>=0&&bytes!=size)throw CatalogException(R.string.catalog_failed)
            } }
        }
    }
    /** Used by the downloader and deterministic import/integrity tests with real export fixtures. */
    suspend fun installArchive(country:String,archive:File,alternate:File?=null,onProgress:(Int)->Unit={}):Int = withContext(Dispatchers.IO) {
        require(country.matches(Regex("[A-Z]{2}")))
        val temp=File(directory,"$country-import-${System.nanoTime()}.tmp")
        try {
            val count=GeoImporter.import(country,archive,alternate,temp,onProgress)
            currentCoroutineContext().ensureActive();validate(temp,country)
            val next=File(directory,"$country-${System.currentTimeMillis()}-${System.nanoTime()}.db");check(temp.renameTo(next))
            val old=prefs.getString("path_$country",null);val previous=prefs.getString("previous_$country",null)
            if(!prefs.edit().putString("path_$country",next.name).putString("previous_$country",old).commit()) { next.delete();throw CatalogException(R.string.catalog_failed) }
            if(previous!=null&&previous!=old)File(directory,previous).delete()
            count
        } finally { temp.delete();File(temp.path+"-journal").delete() }
    }
    private fun validate(file:File,country:String) {
        SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE).use { db->
            val integrity=db.rawQuery("PRAGMA integrity_check",null).use { c->buildList { while(c.moveToNext())add(c.getString(0)) } };require(integrity==listOf("ok")) { integrity.take(3).joinToString("; ") }
            require(db.rawQuery("SELECT value FROM metadata WHERE key='country'",null).use { it.moveToFirst()&&it.getString(0)==country })
            require(db.rawQuery("SELECT COUNT(*) FROM places WHERE lat NOT BETWEEN -90 AND 90 OR lon NOT BETWEEN -180 AND 180",null).use { it.moveToFirst()&&it.getInt(0)==0 })
        }
    }
}

object GeoImporter {
    fun schema(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE places(id TEXT PRIMARY KEY,name TEXT NOT NULL,ru TEXT,tg TEXT,lat REAL,lon REAL,region TEXT,district TEXT,kind TEXT,zone TEXT,pop INTEGER,aliases TEXT,source TEXT,cc TEXT,parent TEXT,level INTEGER,norm TEXT,region_id TEXT,district_id TEXT,local_id TEXT)")
        db.execSQL("CREATE VIRTUAL TABLE names USING fts4(place_id,term,notindexed=place_id,tokenize=unicode61)")
        listOf("parent,level","region_id,level","district_id,level","local_id,level","norm").forEachIndexed { i,columns->db.execSQL("CREATE INDEX idx_$i ON places($columns)") }
        db.execSQL("CREATE TABLE metadata(key TEXT PRIMARY KEY,value TEXT)")
        db.execSQL("CREATE TABLE codes(level INTEGER,code TEXT,id TEXT,PRIMARY KEY(level,code))")
    }
    private fun lines(file:File,country:String,block:(String)->Unit) {
        var found=false;var expanded=0L
        ZipInputStream(file.inputStream().buffered()).use { zip->
            while(true) {
                val entry=zip.nextEntry?:break
                if(entry.name!="$country.txt") { zip.closeEntry();continue }
                require(!entry.isDirectory);found=true
                val reader=InputStreamReader(zip,Charsets.UTF_8);val buffer=CharArray(8192);val line=StringBuilder()
                while(true) {
                    val n=reader.read(buffer);if(n<0)break;expanded+=n;require(expanded<=1_500_000_000L)
                    for(i in 0 until n) { val c=buffer[i];if(c=='\n') { block(line.toString().trimEnd('\r'));line.setLength(0) } else { line.append(c);require(line.length<=131072) } }
                }
                if(line.isNotEmpty())block(line.toString());zip.closeEntry() // verifies CRC
            }
        }
        require(found)
    }
    suspend fun import(country:String,archive:File,alternate:File?,target:File,progress:(Int)->Unit):Int {
        val db=SQLiteDatabase.openOrCreateDatabase(target,null)
        try {
            schema(db);db.beginTransaction()
            try {
                val insert=db.compileStatement("INSERT OR IGNORE INTO places VALUES("+List(20) { "?" }.joinToString(",")+")")
                val alias=db.compileStatement("INSERT INTO names VALUES(?,?)")
                val code=db.compileStatement("INSERT OR IGNORE INTO codes VALUES(?,?,?)")
                var count=0
                fun alias(id:String,value:String) { val normalized=Policy.normalize(value);if(normalized.isBlank())return;alias.clearBindings();alias.bindString(1,id);alias.bindString(2,normalized);alias.executeInsert() }
                val job=currentCoroutineContext()
                lines(archive,country) { text->
                    val r=text.split('\t');if(r.size<19||r[8]!=country||!(r[6]=="P"||r[7] in listOf("ADM1","ADM2","ADM3")))return@lines
                    if(count%1000==0)job.ensureActive()
                    val lat=r[4].toDoubleOrNull()?:return@lines;val lon=r[5].toDoubleOrNull()?:return@lines;if(!Policy.coordinates(lat,lon))return@lines
                    val id="gn:"+r[0];val level=when(r[7]) { "ADM1"->1;"ADM2"->2;"ADM3"->3;else->4 }
                    val rg=if(r[10].isNotBlank())"$country.${r[10]}" else "";val ds=if(r[11].isNotBlank())"$rg.${r[11]}" else "";val lc=if(r[12].isNotBlank())"$ds.${r[12]}" else ""
                    val values=listOf(id,r[1],"","",lat,lon,r[10],"",r[7],r[17],r[14].toLongOrNull()?:0,r[3],"GeoNames CC BY 4.0",country,"",level,Policy.normalize(r[1]),rg,ds,lc)
                    insert.clearBindings();values.forEachIndexed { i,v->when(v) { is Double->insert.bindDouble(i+1,v);is Int->insert.bindLong(i+1,v.toLong());is Long->insert.bindLong(i+1,v);else->insert.bindString(i+1,v.toString()) } };insert.executeInsert()
                    setOf(r[1],r[2],*r[3].split(',').toTypedArray()).forEach { alias(id,it) }
                    if(level<4) { code.clearBindings();code.bindLong(1,level.toLong());code.bindString(2,when(level) { 1->rg;2->ds;else->lc });code.bindString(3,id);code.executeInsert() }
                    count++;if(count%5000==0)progress((5+count/5000).coerceAtMost(65))
                }
                require(count>0)
                if(alternate!=null) {
                    progress(70)
                    lines(alternate,country) { text->
                        val a=text.split('\t');if(a.size<5||a[2] !in listOf("ru","tg")||a.getOrNull(7)=="1")return@lines
                        job.ensureActive();val id="gn:"+a[1];val column=if(a[2]=="ru")"ru" else "tg"
                        val exists=db.rawQuery("SELECT 1 FROM places WHERE id=?",arrayOf(id)).use { it.moveToFirst() }
                        if(exists) { db.execSQL("UPDATE places SET $column=? WHERE id=? AND ($column='' OR ?='1')",arrayOf(a[3],id,a[4]));alias(id,a[3]) }
                    }
                }
                progress(85)
                listOf("region_id" to 1,"district_id" to 2,"local_id" to 3).forEach { (column,level)->db.execSQL("UPDATE places SET $column=COALESCE((SELECT id FROM codes WHERE level=$level AND code=places.$column),'')") }
                db.execSQL("UPDATE places SET parent=CASE WHEN level=1 THEN '' WHEN level=2 THEN region_id WHEN level=3 THEN COALESCE(NULLIF(district_id,''),region_id) ELSE COALESCE(NULLIF(local_id,''),NULLIF(district_id,''),region_id) END")
                for((k,v) in listOf("country" to country,"source" to "GeoNames CC BY 4.0","version" to "2","count" to count.toString(),"created" to System.currentTimeMillis().toString(),"sha256" to sha256(archive)))db.execSQL("INSERT INTO metadata VALUES(?,?)",arrayOf(k,v))
                db.execSQL("DROP TABLE codes");db.setTransactionSuccessful();progress(95);return count
            } finally { db.endTransaction() }
        } finally { db.close() }
    }
    private fun sha256(file:File):String {
        val digest=MessageDigest.getInstance("SHA-256");file.inputStream().use { input->val b=ByteArray(32768);while(true) { val n=input.read(b);if(n<0)break;digest.update(b,0,n) } };return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

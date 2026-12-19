package com.umedjon.weather

import android.content.Context
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import androidx.core.database.sqlite.transaction
import kotlin.math.ceil

enum class RequestLane { BACKGROUND, WEATHER, FIRST_FORECAST, GEO }

internal data class BudgetEntry(val stamp:Long,val lane:RequestLane,val cost:Int)

internal object ApiBudget {
    // Integer hundredths of a local estimated API unit.
    const val MINUTE = 11 * 100
    const val HOURLY = 90 * 100
    const val TOTAL = 190 * 100
    const val WEATHER = 166 * 100
    const val ROUTINE_WEATHER = 150 * 100
    const val BACKGROUND = 90 * 100
    const val GEO = 24 * 100
    const val GEO_COST = 100

    fun forecastCost(variables:Int,days:Int):Int =
        ceil(maxOf(1.0,variables/10.0)*maxOf(1.0,days/14.0)*100-1e-9).toInt()

    fun next(stamp:Long,entries:List<BudgetEntry>,lane:RequestLane,cost:Int):Long? {
        fun window(length:Long,limit:Int,includes:(RequestLane)->Boolean):Long? {
            val current=entries.filter { it.stamp>stamp-length&&includes(it.lane) }
            var remaining=current.sumOf { it.cost }+cost
            for(entry in current) {
                if(remaining<=limit)return null
                remaining-=entry.cost
                if(remaining<=limit)return entry.stamp+length
            }
            return null
        }
        val category=if(lane==RequestLane.GEO)window(Policy.DAY,GEO) { it==RequestLane.GEO }
            else window(Policy.DAY,WEATHER) { it!=RequestLane.GEO }
        val routine=if(lane==RequestLane.WEATHER||lane==RequestLane.BACKGROUND)
            window(Policy.DAY,ROUTINE_WEATHER) { it==RequestLane.WEATHER||it==RequestLane.BACKGROUND }
            else null
        val background=if(lane==RequestLane.BACKGROUND)
            window(Policy.DAY,BACKGROUND) { it==RequestLane.BACKGROUND } else null
        return listOfNotNull(
            window(60_000,MINUTE) { true },
            window(Policy.HOUR,HOURLY) { true },
            window(Policy.DAY,TOTAL) { true },
            category,routine,background
        ).maxOrNull()
    }
}

data class UsageSample(val wall:Long,val elapsed:Long,val boot:Int) {
    companion object {
        fun system(context:Context):()->UsageSample {
            val boot=runCatching {
                AndroidSettings.Global.getInt(context.contentResolver,AndroidSettings.Global.BOOT_COUNT,-1)
            }.getOrDefault(-1)
            return { UsageSample(System.currentTimeMillis(),SystemClock.elapsedRealtime(),boot) }
        }
    }
}

data class ApiStats(
    val requests:Int=0,val cost:Int=0,val hits:Int=0,val rejected:Int=0,val limited:Int=0,
    val lastSuccess:Long?=null,val restriction:WeatherFailure?=null
)

class ApiUsage(private val store:Storage,private val sample:()->UsageSample) {
    private enum class Restriction(val message:Int) {
        BUDGET(R.string.local_api_pause), FRESH(R.string.weather_fresh), PAUSE(R.string.refresh_wait),
        RATE(R.string.rate_limit), SERVER(R.string.server_error)
    }

    private data class Time(val wall:Long,val stamp:Long,val utc:Long) {
        val day get()=Policy.utcDay(utc).toString()
        fun display(until:Long)=wall+(until-stamp).coerceAtMost(Long.MAX_VALUE-wall.coerceAtLeast(0))
    }

    private fun time():Time {
        val current=sample()
        val db=store.writableDatabase
        val value=db.rawQuery("SELECT boot,elapsed,stamp,utc FROM api_clock WHERE id=1",null).use { c ->
            if(!c.moveToFirst())Time(current.wall,0,current.wall) else {
                val sameBoot=c.getInt(0)==current.boot&&current.elapsed>=c.getLong(1)
                val delta=if(sameBoot)current.elapsed-c.getLong(1) else current.elapsed
                // Downtime never replenishes the rolling budget. UTC is for diagnostics only.
                val utc=if(sameBoot)c.getLong(3)+delta else maxOf(c.getLong(3),current.wall)
                Time(current.wall,c.getLong(2)+delta,utc)
            }
        }
        db.execSQL("INSERT OR REPLACE INTO api_clock VALUES(1,?,?,?,?)",
            arrayOf<Any>(current.boot,current.elapsed,value.stamp,value.utc))
        return value
    }

    private fun count(t:Time,requests:Int=0,cost:Int=0,hits:Int=0,rejected:Int=0,limited:Int=0) {
        val db=store.writableDatabase
        db.execSQL("INSERT OR IGNORE INTO api_stats(day) VALUES(?)",arrayOf(t.day))
        db.execSQL("""UPDATE api_stats SET requests=requests+?,cost=cost+?,hits=hits+?,
            rejected=rejected+?,limited=limited+? WHERE day=?""",arrayOf<Any>(requests,cost,hits,rejected,limited,t.day))
    }

    @Synchronized fun admit(lane:RequestLane,cost:Int,dispatch:Boolean):WeatherFailure? =
        store.writableDatabase.transaction {
            val t=time()
            val cutoff=t.stamp-Policy.DAY
            val entries=rawQuery("SELECT stamp,lane,cost FROM api_window WHERE stamp>? ORDER BY stamp",
                arrayOf(cutoff.toString())).use { c ->
                buildList { while(c.moveToNext())add(BudgetEntry(c.getLong(0),RequestLane.valueOf(c.getString(1)),c.getInt(2))) }
            }
            val next=ApiBudget.next(t.stamp,entries,lane,cost)
            if(next!=null) {
                count(t,rejected=1)
                saveLimit("local:$lane",next,Restriction.BUDGET)
                WeatherFailure(R.string.local_api_pause,t.display(next))
            } else {
                if(dispatch) {
                    delete("api_limits","scope=?",arrayOf("local:$lane"))
                    execSQL("DELETE FROM api_window WHERE stamp<=?",arrayOf(cutoff))
                    execSQL("DELETE FROM api_stats WHERE day < ?",arrayOf(Policy.utcDay(t.utc).minusDays(2).toString()))
                    execSQL("INSERT INTO api_window VALUES(?,?,?)",arrayOf<Any>(t.stamp,lane.name,cost))
                    count(t,requests=1,cost=cost)
                }
                null
            }
        }

    @Synchronized fun cacheHit() { store.writableDatabase.transaction { count(time(),hits=1) } }

    @Synchronized fun localPause(wait:Long,fresh:Boolean) {
        store.writableDatabase.transaction {
            val t=time()
            if(!fresh)count(t,rejected=1)
            saveLimit("recent",t.stamp+wait,if(fresh)Restriction.FRESH else Restriction.PAUSE)
        }
    }

    @Synchronized fun serverPause(host:String,code:Int,header:String?) {
        store.writableDatabase.transaction {
            val t=time()
            val reason=if(code==429)Restriction.RATE else Restriction.SERVER
            if(code==429)count(t,limited=1)
            val until=t.stamp+(Policy.retryAfter(header,t.utc)-t.utc).coerceAtMost(Long.MAX_VALUE/2)
            val scope=serverScope(host,reason)
            saveLimit(scope,maxOf(until,limit(scope,t)?:0),reason)
        }
    }

    @Synchronized fun serverLimit(host:String):WeatherFailure? {
        val t=time()
        return listOf(Restriction.RATE,Restriction.SERVER).firstNotNullOfOrNull { reason ->
            limit(serverScope(host,reason),t)?.let { WeatherFailure(reason.message,t.display(it)) }
        }
    }

    @Synchronized fun success(saved:Long) {
        store.writableDatabase.execSQL("INSERT OR REPLACE INTO api_success VALUES(1,?)",arrayOf(saved))
    }

    @Synchronized fun stats():ApiStats {
        val t=time()
        val db=store.readableDatabase
        val stats=db.rawQuery("SELECT requests,cost,hits,rejected,limited FROM api_stats WHERE day=?",
            arrayOf(t.day)).use { c ->
            if(c.moveToFirst())ApiStats(c.getInt(0),c.getInt(1),c.getInt(2),c.getInt(3),c.getInt(4)) else ApiStats()
        }
        val saved=db.rawQuery("SELECT saved FROM api_success WHERE id=1 UNION ALL SELECT MAX(saved) FROM forecasts LIMIT 1",
            null).use { c -> if(c.moveToFirst()&&!c.isNull(0))c.getLong(0) else null }
        val active=db.rawQuery("""SELECT until,reason FROM api_limits WHERE until>?
            ORDER BY (scope LIKE 'server:%') DESC, (scope LIKE 'local:%') DESC, until DESC LIMIT 1""",
            arrayOf(t.stamp.toString())).use { c ->
            if(c.moveToFirst())WeatherFailure(Restriction.valueOf(c.getString(1)).message,t.display(c.getLong(0))) else null
        }
        return stats.copy(lastSuccess=saved,restriction=active)
    }

    private fun serverScope(host:String,reason:Restriction)="server:$host:$reason"

    private fun limit(scope:String,t:Time):Long? =
        store.readableDatabase.rawQuery("SELECT until FROM api_limits WHERE scope=? AND until>?",
            arrayOf(scope,t.stamp.toString())).use { c -> if(c.moveToFirst())c.getLong(0) else null }

    private fun saveLimit(scope:String,until:Long,reason:Restriction) {
        store.writableDatabase.execSQL("INSERT OR REPLACE INTO api_limits VALUES(?,?,?)",arrayOf<Any>(scope,until,reason.name))
    }
}

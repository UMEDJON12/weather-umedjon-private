package com.umedjon.weather

import android.content.Context
import android.graphics.*
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import kotlin.math.*

/** One decorative layer, independent of weather fetching and accessibility focus. */
class WeatherBackdrop(context:Context):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap=Paint.Cap.ROUND }
    private val power=context.getSystemService(PowerManager::class.java)
    private val battery=context.getSystemService(android.os.BatteryManager::class.java)
    private var weather:WeatherCondition?=null
    private var resumed=false
    private var mode="low"
    private var subdued=false
    private var dark=false
    private var night=false
    private var wind=0.0
    private var enabled=false
    private val cloud=Path()
    private var started=0L
    private var policyChecked=0L
    private var allowed=false

    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO;isFocusable=false }

    fun update(code:Int?,effect:String,secondary:Boolean,darkSurface:Boolean,nightScene:Boolean=false,windSpeed:Double=0.0,visible:Boolean=effect!="off") {
        weather=WeatherCondition.of(code);mode=effect;subdued=secondary;dark=darkSurface
        night=nightScene;wind=windSpeed.coerceIn(0.0,150.0);enabled=visible
        policyChecked=0L;invalidate()
    }

    fun active(value:Boolean) {
        resumed=value
        policyChecked=0L
        if(value)started=SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onDraw(canvas:Canvas) {
        val condition=weather?:return
        if(!resumed||!enabled||windowVisibility!=VISIBLE||width==0||height==0)return
        val now=SystemClock.uptimeMillis()
        if(policyChecked==0L||now-policyChecked>=1000) {
            val charge=battery?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?:100
            allowed=charge !in 1..15&&power?.isPowerSaveMode!=true&&Settings.Global.getFloat(context.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0
            policyChecked=now
        }
        val animate=allowed&&mode!="off"
        val seconds=if(animate)(now-started)/1000f else 0f
        val opacity=when { subdued->13;mode=="low"->24;else->39 }
        val art=condition.art
        val density=resources.displayMetrics.density
        val w=width.toFloat();val h=height.toFloat()
        when(art) {
            WeatherArt.DRIZZLE,WeatherArt.RAIN,WeatherArt.ICE,WeatherArt.HAIL,WeatherArt.SNOW,WeatherArt.STORM->{
                val snow=art==WeatherArt.SNOW
                val count=(if(subdued)6 else if(mode=="low")10 else 16)+condition.intensity*2
                paint.color=if(dark)Color.argb(opacity,163,209,255) else Color.argb(opacity,28,100,150)
                paint.strokeWidth=density
                for(i in 0 until count) {
                    val speed=if(snow)17f+(i%5)*4 else 65f+(i%5)*11+condition.intensity*10
                    val y=(h*(i*0.473f%1f)+seconds*speed*density)%h
                    val base=w*(i*0.618f%1f)
                    val x=if(snow)base+8*density*sin(seconds*.9f+i) else (base-y*.18f+seconds*wind.toFloat()*.3f+w*2)%w
                    if(snow||art==WeatherArt.HAIL)canvas.drawCircle(x,y,(1.4f+(i%3)*.5f)*density,paint)
                    else canvas.drawLine(x,y,x-2*density,y+(if(art==WeatherArt.DRIZZLE)5 else 11)*density,paint)
                }
            }
            WeatherArt.CLEAR,WeatherArt.PARTLY->{
                val cx=w*.78f;val cy=h*.13f;val r=minOf(w*.16f,90*density)
                paint.shader=RadialGradient(cx,cy,r*2.5f,
                    if(night)Color.argb(opacity,150,190,240) else Color.argb(opacity+8,255,180,60),
                    Color.TRANSPARENT,Shader.TileMode.CLAMP)
                canvas.drawCircle(cx,cy,r*2.5f,paint);paint.shader=null
                paint.color=if(night)Color.argb(opacity+10,160,195,240) else Color.argb(opacity+14,225,150,25)
                if(night) {
                    canvas.drawArc(cx-r,cy-r,cx+r,cy+r,50f,245f,true,paint)
                    repeat(7) { i->canvas.drawCircle(w*((i*.618f+.1f)%1f),h*(.04f+(i%3)*.04f),density*(1+i%2),paint) }
                } else {
                    canvas.drawCircle(cx,cy,r*.65f,paint)
                    paint.strokeWidth=2*density
                    repeat(10) { i->
                        val a=i*PI/5+seconds*.025
                        canvas.drawLine(cx+cos(a).toFloat()*r*.9f,cy+sin(a).toFloat()*r*.9f,
                            cx+cos(a).toFloat()*r*1.2f,cy+sin(a).toFloat()*r*1.2f,paint)
                    }
                }
            }
            else->{
                paint.color=when {
                    art==WeatherArt.CLEAR->Color.argb(opacity,222,155,55)
                    dark->Color.argb(opacity,166,194,229)
                    else->Color.argb(opacity,72,127,163)
                }
                for(i in 0..2) {
                    val x=(seconds*(3+i)*density+w*i*.44f)%(w*1.5f)-w*.5f
                    val y=h*(.19f+i*.29f)
                    val band=h*if(art==WeatherArt.FOG).026f else .079f
                    canvas.drawOval(x,y,x+w*.63f,y+band,paint)
                }
            }
        }
        if(art in listOf(WeatherArt.CLOUD,WeatherArt.PARTLY,WeatherArt.STORM,WeatherArt.HAIL)) {
            paint.color=if(dark)Color.argb(opacity,135,160,200) else Color.argb(opacity,65,105,145)
            repeat(if(subdued)2 else 3) { i->
                val x=((seconds*(2+wind.toFloat()*.12f)+w*i*.47f)%(w*1.7f))-w*.3f
                val y=h*(.10f+i*.16f)
                val size=w*.24f
                cloud.reset();cloud.moveTo(x,y+size*.4f)
                cloud.cubicTo(x-size*.25f,y+size*.4f,x-size*.25f,y,x,y)
                cloud.cubicTo(x,y-size*.5f,x+size*.8f,y-size*.55f,x+size*.85f,y)
                cloud.cubicTo(x+size*1.4f,y-size*.2f,x+size*1.4f,y+size*.4f,x+size,y+size*.4f)
                cloud.close();canvas.drawPath(cloud,paint)
            }
        }
        if(art==WeatherArt.STORM||art==WeatherArt.HAIL) {
            val phase=seconds%16f
            paint.color=Color.argb(if(phase<1.2f)opacity+8 else opacity/3,190,153,55)
            paint.strokeWidth=2*density
            val x=w*.65f;val y=h*.26f
            canvas.drawLine(x,y,x-10*density,y+22*density,paint)
            canvas.drawLine(x-10*density,y+22*density,x+3*density,y+19*density,paint)
            canvas.drawLine(x+3*density,y+19*density,x-5*density,y+39*density,paint)
        }
        if(animate)postInvalidateDelayed(if(subdued)100 else if(mode=="low")66 else 42)
    }
}

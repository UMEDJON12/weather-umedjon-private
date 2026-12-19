package com.umedjon.weather

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

/** Offline vector artwork. The adjacent localized text provides the same information. */
class WeatherIcon(context:Context):View(context) {
    var code:Int=-1;set(value) { if(field!=value) { field=value;invalidate() } }
    var onDark=false;set(value) { if(field!=value) { field=value;invalidate() } }
    var celestial=true;set(value) { if(field!=value) { field=value;invalidate() } }
    var night=false;set(value) { if(field!=value) { field=value;invalidate() } }
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap=Paint.Cap.ROUND }
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas:Canvas) {
        val condition=WeatherCondition.of(code)?:return
        val scale=minOf(width,height)/100f
        if(scale<=0)return
        canvas.save()
        canvas.translate((width-100*scale)/2,(height-100*scale)/2)
        canvas.scale(scale,scale)
        val art=condition.art
        if(celestial&&(art==WeatherArt.CLEAR||art==WeatherArt.PARTLY)) {
            canvas.save()
            if(art==WeatherArt.PARTLY) { canvas.translate(27f,-8f);canvas.scale(.72f,.72f) }
            paint.color=if(night)Color.rgb(183,218,251) else if(onDark)Color.rgb(255,204,110) else Color.rgb(185,111,10)
            if(night) {
                canvas.drawPath(moon,paint);canvas.drawCircle(67f,26f,2.6f,paint);canvas.drawCircle(75f,37f,1.8f,paint)
            } else {
                canvas.drawCircle(49f,49f,21f,paint);paint.strokeWidth=3.8f
                for(i in rays.indices step 4)canvas.drawLine(rays[i],rays[i+1],rays[i+2],rays[i+3],paint)
            }
            canvas.restore()
        }
        if(art!=WeatherArt.CLEAR) {
            val storm=art==WeatherArt.STORM||art==WeatherArt.HAIL
            paint.color=when {
                storm&&onDark->Color.rgb(148,172,211)
                storm->Color.rgb(70,88,128)
                onDark->Color.rgb(214,235,250)
                else->Color.rgb(78,117,149)
            }
            canvas.save()
            if(art==WeatherArt.PARTLY) { canvas.translate(0f,6f);canvas.scale(.87f,.94f) }
            canvas.drawPath(cloud,paint)
            paint.color=if(onDark)Color.argb(110,255,255,255) else Color.argb(75,222,246,255)
            canvas.drawPath(highlight,paint)
            canvas.restore()
        }
        paint.color=if(onDark)Color.rgb(140,218,255) else Color.rgb(25,108,167)
        paint.strokeWidth=3f
        val count=condition.intensity+1
        when(art) {
            WeatherArt.FOG->{
                canvas.drawLine(21f,77f,82f,77f,paint);canvas.drawLine(30f,86f,75f,86f,paint)
                if(condition.intensity>1)canvas.drawLine(39f,94f,63f,94f,paint)
            }
            WeatherArt.DRIZZLE,WeatherArt.RAIN,WeatherArt.ICE,WeatherArt.SNOW->for(i in 0 until count) {
                val x=50f+(i-(count-1)/2f)*16
                val y=79f+(i%2)*6
                when(art) {
                    WeatherArt.DRIZZLE->canvas.drawCircle(x,y,2.2f,paint)
                    WeatherArt.ICE->{ canvas.drawLine(x,y,x-4,y+9,paint);canvas.drawCircle(x-5,y+13,2f,paint) }
                    WeatherArt.SNOW->if(code==77)canvas.drawCircle(x,y,2.7f,paint) else for(j in flakes.indices step 4)
                        canvas.drawLine(x+flakes[j],y+flakes[j+1],x+flakes[j+2],y+flakes[j+3],paint)
                    else->canvas.drawLine(x,y,x-6,y+11,paint)
                }
            }
            WeatherArt.STORM,WeatherArt.HAIL->{
                if(art==WeatherArt.HAIL) {
                    canvas.drawCircle(29f,83f,4f,paint);canvas.drawCircle(72f,80f,4f,paint)
                    if(condition.intensity>1)canvas.drawCircle(80f,92f,3f,paint)
                }
                paint.color=if(onDark)Color.rgb(255,216,116) else Color.rgb(173,98,11)
                canvas.drawPath(bolt,paint)
            }
            else->Unit
        }
        canvas.restore()
    }

    companion object {
        private val rays=FloatArray(32).also { a->repeat(8) { i->
            val angle=i*Math.PI/4
            val x=cos(angle).toFloat();val y=sin(angle).toFloat()
            a[i*4]=49+27*x;a[i*4+1]=49+27*y;a[i*4+2]=49+35*x;a[i*4+3]=49+35*y
        } }
        private val flakes=floatArrayOf(-5f,0f,5f,0f,-2.5f,-4.4f,2.5f,4.4f,2.5f,-4.4f,-2.5f,4.4f)
        private val moon=Path().apply {
            moveTo(56f,21f);cubicTo(30f,24f,22f,48f,34f,65f);cubicTo(45f,80f,67f,76f,76f,61f)
            cubicTo(55f,67f,38f,44f,56f,21f);close()
        }
        private val cloud=Path().apply {
            moveTo(25f,69f);cubicTo(6f,68f,8f,43f,27f,43f);cubicTo(29f,22f,62f,19f,68f,41f)
            cubicTo(89f,36f,96f,68f,76f,69f);close()
        }
        private val highlight=Path().apply {
            moveTo(16f,57f);cubicTo(17f,49f,22f,46f,32f,47f);cubicTo(34f,35f,46f,28f,57f,33f)
            cubicTo(47f,34f,40f,40f,37f,50f);cubicTo(26f,48f,21f,52f,16f,57f);close()
        }
        private val bolt=Path().apply {
            moveTo(53f,59f);lineTo(40f,81f);lineTo(51f,81f);lineTo(46f,96f)
            lineTo(67f,73f);lineTo(55f,73f);lineTo(62f,59f);close()
        }
    }
}

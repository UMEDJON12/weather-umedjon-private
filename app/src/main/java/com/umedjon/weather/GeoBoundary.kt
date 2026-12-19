package com.umedjon.weather

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.hypot

internal object GeoBoundary {
    private const val METRES=110_900.0

    fun distance(lat:Double,lon:Double,otherLat:Double,otherLon:Double)=
        hypot((otherLat-lat)*METRES,(otherLon-lon)*METRES*cos(Math.toRadians(lat)))

    /** WKB polygons and multipolygons, including interior rings and the fix's uncertainty. */
    fun contains(shape:ByteArray,lat:Double,lon:Double,radius:Double):Boolean = runCatching {
        val bytes=ByteBuffer.wrap(shape)
        val xScale=METRES*cos(Math.toRadians(lat))
        val limit=radius*radius
        fun read(polygonOnly:Boolean=false):Boolean {
            val order=bytes.get().toInt()
            require(order==0||order==1)
            bytes.order(if(order==1)ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
            val kind=bytes.int
            val count=bytes.int
            require(count in 1..bytes.remaining()/4)
            if(kind==6&&!polygonOnly) {
                var covered=false
                repeat(count) { if(read(true))covered=true }
                return covered
            }
            require(kind==3)
            var inside=false
            var nearEdge=false
            repeat(count) { ring->
                val points=bytes.int
                require(points in 4..bytes.remaining()/16)
                var x=(bytes.double-lon)*xScale
                var y=(bytes.double-lat)*METRES
                var crossing=false
                repeat(points-1) {
                    val xx=(bytes.double-lon)*xScale
                    val yy=(bytes.double-lat)*METRES
                    if((y>0)!=(yy>0)&&x+(xx-x)*(-y)/(yy-y)>0)crossing=!crossing
                    if(!nearEdge&&minOf(x,xx)<=radius&&maxOf(x,xx)>=-radius&&minOf(y,yy)<=radius&&maxOf(y,yy)>=-radius) {
                        val dx=xx-x
                        val dy=yy-y
                        val size=dx*dx+dy*dy
                        val t=if(size==0.0)0.0 else (-(x*dx+y*dy)/size).coerceIn(0.0,1.0)
                        val a=x+dx*t
                        val b=y+dy*t
                        nearEdge=a*a+b*b<=limit
                    }
                    x=xx
                    y=yy
                }
                if(ring==0)inside=crossing else if(crossing)inside=false
            }
            return inside&&!nearEdge
        }
        read()
    }.getOrDefault(false)
}

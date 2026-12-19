package com.umedjon.weather

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlin.math.abs

internal class WeatherRefresh(context:Context):SwipeRefreshLayout(context) {
    private val slop=ViewConfiguration.get(context).scaledTouchSlop
    private var startX=0f
    private var startY=0f
    private var pointer=MotionEvent.INVALID_POINTER_ID
    private var horizontal=false

    override fun onInterceptTouchEvent(event:MotionEvent):Boolean {
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->{ startX=event.x;startY=event.y;pointer=event.getPointerId(0);horizontal=false }
            MotionEvent.ACTION_MOVE->{
                val index=event.findPointerIndex(pointer)
                if(index>=0) {
                    val dx=abs(event.getX(index)-startX);val dy=abs(event.getY(index)-startY)
                    if(dx>slop&&dx>dy)horizontal=true
                }
            }
        }
        return if(horizontal)false else super.onInterceptTouchEvent(event)
    }
}

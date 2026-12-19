package com.umedjon.weather

import android.content.Context
import android.graphics.Typeface
import android.view.*
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.*
import com.google.android.material.card.MaterialCardView

class MetricCell(c:Context,label:String):LinearLayout(c) {
    private val heading=TextView(c);private val value=TextView(c)
    init {
        orientation=VERTICAL;val d=resources.displayMetrics.density;setPadding((12*d).toInt(),(10*d).toInt(),(12*d).toInt(),(10*d).toInt())
        heading.text=label;heading.textSize=12f;value.textSize=18f;value.setTypeface(null,Typeface.BOLD)
        heading.importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO;value.importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(heading);addView(value);isFocusable=true;ViewCompat.setScreenReaderFocusable(this,true)
    }
    fun bind(text:String,spoken:String=text) { value.text=text;contentDescription=heading.text.toString()+". "+spoken }
}
class HoursStrip(c:Context,private val clicked:(java.time.LocalDate)->Unit):RecyclerView(c) {
    private val presentation=Presentation(c);private var forecast:Forecast?=null;private var hours=emptyList<Int>();private var now=java.time.Instant.now();private var rendered=emptyList<String>()
    private inner class Holder(val card:MaterialCardView,val content:LinearLayout,val time:TextView,val icon:WeatherIcon,val temp:TextView,val rain:TextView):ViewHolder(card)
    private val data=object:Adapter<Holder>() {
        init { setHasStableIds(true) }
        override fun getItemCount()=hours.size
        override fun getItemId(position:Int)=forecast?.instant(forecast!!.hourly,"time",hours[position])?.epochSecond?:position.toLong()
        override fun onCreateViewHolder(parent:ViewGroup,type:Int):Holder {
            val density=resources.displayMetrics.density;fun dp(v:Int)=(density*v).toInt()
            val card=MaterialCardView(context).apply { radius=dp(16).toFloat();cardElevation=0f;strokeWidth=dp(1);layoutParams=LayoutParams(dp(if(resources.configuration.fontScale>1.4f)140 else 112),-1).apply { marginEnd=dp(8) };isClickable=true;isFocusable=true }
            val content=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(dp(8),dp(8),dp(8),dp(8)) }
            fun text(size:Float)=TextView(context).apply { textSize=size;gravity=Gravity.CENTER;importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }
            val time=text(12f);val icon=WeatherIcon(context);val temp=text(23f).apply { setTypeface(null,Typeface.BOLD) };val rain=text(12f)
            content.addView(time,LinearLayout.LayoutParams(-1,-2));content.addView(icon,LinearLayout.LayoutParams(dp(44),dp(44)));content.addView(temp);content.addView(rain);card.addView(content)
            ViewCompat.setScreenReaderFocusable(card,true);content.importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            ViewCompat.setAccessibilityDelegate(card,object:androidx.core.view.AccessibilityDelegateCompat() { override fun onInitializeAccessibilityNodeInfo(v:View,info:androidx.core.view.accessibility.AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(v,info);info.className="android.widget.Button" } })
            return Holder(card,content,time,icon,temp,rain)
        }
        override fun onBindViewHolder(holder:Holder,position:Int) {
            val f=forecast?:return;val i=hours[position]
            holder.time.text=presentation.hourTime(f,i,true,now);holder.temp.text=presentation.temp(f.hourly.number("temperature_2m",i));holder.rain.text=f.hourly.number("precipitation_probability",i)?.let { presentation.number(it)+"%" }?:""
            holder.icon.code=f.hourly.number("weather_code",i)?.toInt()?:-1;holder.icon.night=f.nightAt(i)==true;holder.icon.celestial=f.nightAt(i)!=null
            holder.card.contentDescription=presentation.hour(f,i,now)
            holder.card.setOnClickListener { f.instant(f.hourly,"time",i)?.atZone(f.zone)?.toLocalDate()?.let(clicked) }
        }
    }
    init { layoutManager=LinearLayoutManager(c,HORIZONTAL,false);adapter=data;isNestedScrollingEnabled=false;setHasFixedSize(true) }
    fun show(f:Forecast,at:java.time.Instant=context.weatherApp.clock.instant()) {
        val old=forecast;val before=hours;val next=f.upcomingHours(at,limit=24);val labels=next.map { presentation.hour(f,it,at) }
        val diff=DiffUtil.calculateDiff(object:DiffUtil.Callback() {
            override fun getOldListSize()=before.size;override fun getNewListSize()=next.size
            override fun areItemsTheSame(a:Int,b:Int)=old?.instant(old.hourly,"time",before[a])==f.instant(f.hourly,"time",next[b])
            override fun areContentsTheSame(a:Int,b:Int)=old?.saved==f.saved&&rendered.getOrNull(a)==labels[b]
        });forecast=f;hours=next;now=at;rendered=labels;diff.dispatchUpdatesTo(data)
    }
}

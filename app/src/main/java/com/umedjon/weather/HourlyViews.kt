package com.umedjon.weather

import android.content.Context
import android.graphics.Typeface
import android.view.*
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.*
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.*

/** Visual values stay compact; a whole row has one complete accessibility description. */
class HourListAdapter:RecyclerView.Adapter<HourListAdapter.Holder>() {
    private data class Row(val epoch:Long,val index:Int,val speech:String,val visual:String,val saved:Long)
    private var rows=emptyList<Row>();private var forecast:Forecast?=null
    class Holder(val card:MaterialCardView,val time:TextView,val icon:WeatherIcon,val temperature:TextView,val condition:TextView,val details:TextView):RecyclerView.ViewHolder(card)
    init { setHasStableIds(true) }
    override fun getItemCount()=rows.size
    override fun getItemId(position:Int)=rows[position].epoch
    override fun onCreateViewHolder(parent:ViewGroup,type:Int):Holder {
        val c=parent.context;fun dp(n:Int)=(c.resources.displayMetrics.density*n).toInt()
        val card=MaterialCardView(c).apply { radius=dp(16).toFloat();cardElevation=0f;strokeWidth=dp(1);strokeColor=MaterialColors.getColor(this,com.google.android.material.R.attr.colorOutlineVariant);isFocusable=true;isClickable=true;layoutParams=RecyclerView.LayoutParams(-1,-2).apply { bottomMargin=dp(8) } }
        val box=LinearLayout(c).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(10),dp(14),dp(10));importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        fun text(size:Float)=TextView(c).apply { textSize=size;setTextColor(MaterialColors.getColor(this,com.google.android.material.R.attr.colorOnSurface));importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val line=LinearLayout(c).apply { gravity=Gravity.CENTER_VERTICAL;orientation=if(c.resources.configuration.fontScale>1.4f)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        val time=text(17f).apply { setTypeface(null,Typeface.BOLD) };val icon=WeatherIcon(c);val temperature=text(26f).apply { setTypeface(null,Typeface.BOLD) };val condition=text(16f);val details=text(14f)
        line.addView(time,LinearLayout.LayoutParams(if(line.orientation==LinearLayout.HORIZONTAL)0 else -1,-2,if(line.orientation==LinearLayout.HORIZONTAL)1f else 0f));line.addView(icon,LinearLayout.LayoutParams(dp(40),dp(40)));line.addView(temperature,LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(12) })
        box.addView(line);box.addView(condition);box.addView(details);card.addView(box)
        ViewCompat.setScreenReaderFocusable(card,true)
        ViewCompat.setAccessibilityDelegate(card,object:androidx.core.view.AccessibilityDelegateCompat() { override fun onInitializeAccessibilityNodeInfo(v:View,info:androidx.core.view.accessibility.AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(v,info);info.className="android.widget.Button" } })
        return Holder(card,time,icon,temperature,condition,details)
    }
    override fun onBindViewHolder(holder:Holder,position:Int) {
        val row=rows[position];val f=forecast?:return;val c=holder.card.context;val fmt=Presentation(c);val i=row.index
        holder.time.text=fmt.hourTime(f,i);holder.temperature.text=fmt.temp(f.hourly.number("temperature_2m",i));holder.condition.text=fmt.condition(f.hourly.number("weather_code",i));holder.details.text=row.visual
        holder.icon.code=f.hourly.number("weather_code",i)?.toInt()?:-1;holder.icon.night=f.nightAt(i)==true;holder.icon.celestial=f.nightAt(i)!=null
        holder.card.contentDescription=row.speech
        holder.card.setOnClickListener {
            val index=holder.bindingAdapterPosition;if(index==RecyclerView.NO_POSITION)return@setOnClickListener
            val current=rows[index];val date=f.instant(f.hourly,"time",current.index)?.atZone(f.zone)?.toLocalDate()
            MaterialAlertDialogBuilder(c).setTitle(fmt.date(date)).setMessage(fmt.hour(f,current.index,all=true)+"\n"+c.getString(R.string.gusts)+": "+fmt.speed(f.hourly.number("wind_gusts_10m",current.index))+"\n"+c.getString(R.string.visibility)+": "+fmt.distance(f.hourly.number("visibility",current.index))+"\n"+c.getString(R.string.uv)+": "+fmt.number(f.hourly.number("uv_index",current.index),1)).setPositiveButton(R.string.ok,null).setOnDismissListener { holder.card.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED) }.show()
        }
    }
    fun show(c:Context,f:Forecast,date:LocalDate,now:Instant) {
        val fmt=Presentation(c)
        val next=f.hourIndexes(date).map { i->
            val visual=c.getString(R.string.probability)+": "+(f.hourly.number("precipitation_probability",i)?.let { fmt.number(it)+"%" }?:c.getString(R.string.unknown))+" · "+c.getString(R.string.wind)+": "+fmt.speedShort(f.hourly.number("wind_speed_10m",i))
            Row(f.instant(f.hourly,"time",i)!!.epochSecond,i,fmt.hour(f,i,now),visual,f.saved)
        }
        val before=rows;val diff=DiffUtil.calculateDiff(object:DiffUtil.Callback() { override fun getOldListSize()=before.size;override fun getNewListSize()=next.size;override fun areItemsTheSame(a:Int,b:Int)=before[a].epoch==next[b].epoch;override fun areContentsTheSame(a:Int,b:Int)=before[a]==next[b] })
        forecast=f;rows=next;diff.dispatchUpdatesTo(this)
    }
}

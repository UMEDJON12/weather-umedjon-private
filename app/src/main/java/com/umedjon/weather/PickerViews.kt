package com.umedjon.weather

import android.content.Context
import android.os.Bundle
import android.text.*
import android.view.*
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.*
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.*
import kotlinx.coroutines.*

private fun Context.dp(v:Int)=(v*resources.displayMetrics.density).toInt()
data class PickerItem(val key:String,val label:String,val spoken:String=label,val heading:Boolean=false,val selected:Boolean=false,val action:(()->Unit)?=null)
/** Stable rows and DiffUtil preserve input/accessibility focus while the result set changes. */
class PickerAdapter:RecyclerView.Adapter<PickerAdapter.Holder>() {
    private var items=emptyList<PickerItem>()
    init { setHasStableIds(true) }
    class Holder(val button:MaterialButton):RecyclerView.ViewHolder(button)
    override fun getItemCount()=items.size
    override fun getItemId(position:Int):Long { var n=1125899906842597L;for(c in items[position].key)n=31*n+c.code;return n }
    override fun onCreateViewHolder(parent:ViewGroup,type:Int):Holder {
        val c=parent.context
        val b=MaterialButton(c,null,com.google.android.material.R.attr.borderlessButtonStyle).apply {
            setTextColor(com.google.android.material.color.MaterialColors.getColor(this,com.google.android.material.R.attr.colorOnSurface));isAllCaps=false;gravity=Gravity.START or Gravity.CENTER_VERTICAL;minHeight=c.dp(56);textSize=16f;setPadding(c.dp(12),c.dp(8),c.dp(12),c.dp(8));layoutParams=ViewGroup.LayoutParams(-1,-2)
        };ViewCompat.setAccessibilityDelegate(b,object:androidx.core.view.AccessibilityDelegateCompat() { override fun onInitializeAccessibilityNodeInfo(v:View,info:androidx.core.view.accessibility.AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(v,info);if(!v.isClickable)info.className="android.widget.TextView" } });return Holder(b)
    }
    override fun onBindViewHolder(holder:Holder,position:Int) {
        val x=items[position];holder.button.apply { text=x.label;contentDescription=x.spoken;isClickable=x.action!=null;isEnabled=true;isSelected=x.selected;setTypeface(null,if(x.selected)android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL);icon=if(x.selected)androidx.core.content.ContextCompat.getDrawable(context,R.drawable.ic_check) else null;ViewCompat.setStateDescription(this,if(x.selected)context.getString(R.string.selected_country) else null);ViewCompat.setAccessibilityHeading(this,x.heading);setOnClickListener { val p=holder.bindingAdapterPosition;if(p!=RecyclerView.NO_POSITION)items[p].action?.invoke() };isClickable=x.action!=null }
    }
    fun submit(next:List<PickerItem>) {
        val old=items
        val diff=DiffUtil.calculateDiff(object:DiffUtil.Callback() {
            override fun getOldListSize()=old.size;override fun getNewListSize()=next.size
            override fun areItemsTheSame(a:Int,b:Int)=old[a].key==next[b].key
            override fun areContentsTheSame(a:Int,b:Int)=old[a].label==next[b].label&&old[a].spoken==next[b].spoken&&old[a].heading==next[b].heading&&old[a].selected==next[b].selected
        });items=next;diff.dispatchUpdatesTo(this)
    }
}
class LocationPicker(
    c:Context,private val scope:CoroutineScope,private val model:WeatherModel,
    private val chooseCountry:()->Unit,coordinates:()->Unit,locate:()->Unit,private val select:(Place)->Unit,voiceSearch:()->Unit={}
):LinearLayout(c) {
    private val app=c.weatherApp;private val fmt=Presentation(c);private val catalog=app.catalog
    private val adapter=PickerAdapter();private val list=RecyclerView(c)
    private val message=TextView(c);private val count=TextView(c)
    private val progress=ProgressBar(c,null,android.R.attr.progressBarStyleHorizontal)
    private val cancel=MaterialButton(c)
    private val territory=MaterialButton(c);private val all=MaterialButton(c)
    private val breadcrumb=TextView(c);private val country=MaterialButton(c)
    private val previous=MaterialButton(c);private val next=MaterialButton(c)
    private val input=TextInputEditText(c)
    private var job:Job?=null;private var observer:Job?=null;private var total=0
    init {
        orientation=VERTICAL;setPadding(c.dp(16),0,c.dp(16),c.dp(6))
        val searchRow=LinearLayout(c).apply { gravity=Gravity.CENTER_VERTICAL }
        val field=TextInputLayout(c).apply { hint=c.getString(R.string.search_hint);addView(input) }
        input.isSingleLine=true
        searchRow.addView(field,LayoutParams(0,-2,1f))
        val voice=MaterialButton(c,null,com.google.android.material.R.attr.borderlessButtonStyle).apply {
            contentDescription=c.getString(R.string.voice_search)
            icon=androidx.core.content.ContextCompat.getDrawable(c,R.drawable.ic_microphone)
            iconPadding=0;iconSize=c.dp(24);minWidth=c.dp(48);minimumWidth=c.dp(48);minHeight=c.dp(48)
            setPadding(c.dp(12),0,c.dp(12),0);setOnClickListener { voiceSearch() }
        }
        searchRow.addView(voice,LayoutParams(c.dp(48),c.dp(56)))
        addView(searchRow,LayoutParams(-1,-2))
        val countryRow=LinearLayout(c);addView(countryRow)
        country.isAllCaps=false;country.minHeight=c.dp(48);country.setOnClickListener { chooseCountry() };countryRow.addView(country,LayoutParams(0,-2,1f))
        val tools=MaterialButton(c,null,com.google.android.material.R.attr.borderlessButtonStyle).apply { text="⋮";textSize=24f;contentDescription=c.getString(R.string.location_tools);minWidth=c.dp(48);minimumWidth=c.dp(48);minHeight=c.dp(48);setPadding(0,0,0,0) };countryRow.addView(tools,LayoutParams(c.dp(48),-2))
        if(model.renaming)tools.visibility=GONE
        tools.setOnClickListener { PopupMenu(c,tools).apply { menu.add(0,1,0,R.string.locate);menu.add(0,2,1,R.string.coordinates);setOnMenuItemClickListener { when(it.itemId) { 1->locate();2->coordinates() };true };show() } }
        breadcrumb.textSize=14f;breadcrumb.setPadding(0,c.dp(4),0,c.dp(4));breadcrumb.isFocusable=true;ViewCompat.setAccessibilityHeading(breadcrumb,true);addView(breadcrumb)
        val more=LinearLayout(c)
        territory.text=c.getString(R.string.weather_here);territory.isAllCaps=false;territory.minHeight=c.dp(48);territory.setOnClickListener { val cc=model.country;val id=model.geoPath.lastOrNull()?.id?:return@setOnClickListener;scope.launch { withContext(Dispatchers.IO) { catalog.get(cc,id) }?.let { select(it.place) } } };more.addView(territory,LayoutParams(0,-2,1f))
        all.text=c.getString(R.string.all_settlements);all.isAllCaps=false;all.minHeight=c.dp(48);all.setOnClickListener { model.allPlaces=!model.allPlaces;model.geoOffset=0;load() };more.addView(all,LayoutParams(0,-2,1f))
        message.textSize=14f;message.isFocusable=true;addView(message)
        progress.max=100;progress.visibility=GONE;addView(progress,LayoutParams(-1,c.dp(4)))
        cancel.isAllCaps=false;cancel.text=c.getString(R.string.cancel_download);cancel.minHeight=c.dp(48);cancel.visibility=GONE;cancel.setOnClickListener { model.cancelCatalog() };addView(cancel,LayoutParams(-1,-2))
        count.textSize=13f;count.isFocusable=true;addView(count)
        list.layoutManager=LinearLayoutManager(c);list.adapter=adapter;addView(list,LayoutParams(-1,0,1f))
        val paging=LinearLayout(c);addView(paging)
        previous.contentDescription=c.getString(R.string.previous_page);previous.icon=androidx.core.content.ContextCompat.getDrawable(c,R.drawable.ic_back);previous.iconPadding=0;previous.iconSize=c.dp(24);previous.iconGravity=MaterialButton.ICON_GRAVITY_TEXT_START;previous.isAllCaps=false;previous.minHeight=c.dp(48);previous.setOnClickListener { model.geoOffset=(model.geoOffset-60).coerceAtLeast(0);load() };paging.addView(previous,LayoutParams(0,-2,1f))
        next.contentDescription=c.getString(R.string.next_page);next.icon=androidx.core.content.ContextCompat.getDrawable(c,R.drawable.ic_forward);next.iconPadding=0;next.iconSize=c.dp(24);next.iconGravity=MaterialButton.ICON_GRAVITY_TEXT_START;next.isAllCaps=false;next.minHeight=c.dp(48);next.setOnClickListener { model.geoOffset+=60;load() };paging.addView(next,LayoutParams(0,-2,1f))
        input.setText(model.query)
        input.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { model.query=s.toString();model.geoOffset=0;load() }
            override fun afterTextChanged(s:Editable?){}
        })
        observer=scope.launch { model.catalogProgress.collect { state->
            if(state.country!=model.country)return@collect
            progress.visibility=if(state.busy)VISIBLE else GONE;cancel.visibility=progress.visibility;message.visibility=if(state.busy||state.error!=null)VISIBLE else GONE
            if(state.busy) { message.text=c.getString(R.string.catalog_progress,c.getString(state.phase),state.percent);progress.progress=state.percent }
            else if(state.error!=null) { message.text=c.getString(state.error);message.accessibilityLiveRegion=ACCESSIBILITY_LIVE_REGION_POLITE }
            else if(state.phase==R.string.catalog_ready) { load();message.announceForAccessibility(c.getString(R.string.catalog_ready)) }
        } }
        load();input.requestFocus()
    }
    private fun countryName(cc:String)=catalog.countries.firstOrNull { it.code==cc }?.title(fmt.language)?:context.getString(R.string.all_world)
    private fun scopeTitle()=(listOf(countryName(model.country))+model.geoPath.map { it.title }).joinToString(" · ")
    private fun row(entry:GeoEntry):PickerItem {
        val title=fmt.location(entry.place)
        val action=if(entry.isArea)context.getString(R.string.choose_area) else context.getString(R.string.open)
        return PickerItem(entry.place.id,title,"$title. $action") {
            if(entry.isArea) { if(model.country.isBlank())model.chooseCountry(entry.place.country);model.geoPath.add(GeoPath(entry.place.id,entry.place.title(fmt.language)));model.allPlaces=false;model.geoOffset=0;model.query="";input.setText("");load();breadcrumb.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED) }
            else select(entry.place)
        }
    }
    fun load() {
        job?.cancel()
        job=scope.launch {
            val cc=model.country.ifBlank { "TJ" };val parent=model.geoPath.lastOrNull()?.id?:"";val query=model.query
            val available=withContext(Dispatchers.IO) { catalog.available(cc) }
            country.text=countryName(model.country);country.contentDescription=context.getString(R.string.choose_country)+": "+countryName(model.country)
            breadcrumb.text=scopeTitle();breadcrumb.visibility=if(model.geoPath.isEmpty())GONE else VISIBLE;territory.visibility=if(model.geoPath.isEmpty())GONE else VISIBLE
            all.visibility=if(available)VISIBLE else GONE;all.text=context.getString(if(model.allPlaces)R.string.browse_list else R.string.all_settlements)
            if(!model.catalogProgress.value.busy) { message.visibility=GONE;message.text="" }
            val page=if(available)withContext(Dispatchers.IO) { if(model.country.isBlank())catalog.lookupGlobal(query,model.geoOffset,model.allPlaces) else catalog.lookup(cc,parent,query,model.geoOffset,model.allPlaces) } else GeoPage(emptyList(),0)
            total=page.count
            val rows=mutableListOf<PickerItem>()
            if(model.country.isNotBlank()&&model.country!="TJ")rows.add(PickerItem("download-$cc",context.getString(if(available)R.string.catalog_update else R.string.catalog_download),action=if(model.catalogProgress.value.busy)null else ({ model.downloadCatalog() })))
            if(!available)rows.add(PickerItem("missing-$cc",context.getString(R.string.catalog_missing)))
            if(model.geoPath.isNotEmpty()&&parent!=Catalog.UNASSIGNED)rows.add(PickerItem("territory-$parent",context.getString(R.string.weather_here)) { territory.performClick() })
            if(available&&query.isBlank())rows.add(PickerItem("all-$parent",context.getString(if(model.allPlaces)R.string.browse_list else R.string.all_settlements_short)) { all.performClick() })
            if(!model.renaming&&query.isBlank()&&parent.isBlank()&&model.geoOffset==0) {
                val recent=app.settings.recent().filter { model.country.isBlank()||it.country==model.country }
                if(recent.isNotEmpty()) { rows.add(PickerItem("recent-header",context.getString(R.string.recent_places),heading=true));recent.forEach { p->rows.add(PickerItem("recent:"+p.key,fmt.location(p)) { select(p) }) } }
            }
            if(parent.isBlank()&&query.isBlank()&&model.country.isNotBlank()&&available&&model.geoOffset==0) {
                val unknown=withContext(Dispatchers.IO) { catalog.unassignedCount(cc) }
                if(unknown>0)rows.add(PickerItem("unassigned-$cc",context.getString(R.string.unassigned_region)) { model.geoPath.add(GeoPath(Catalog.UNASSIGNED,context.getString(R.string.unassigned_region)));model.allPlaces=false;model.geoOffset=0;load() })
            }
            rows.addAll(page.entries.map(::row));adapter.submit(rows)
            count.text=context.getString(R.string.results_count,total,if(total==0)0 else model.geoOffset+1,minOf(total,model.geoOffset+page.entries.size))
            previous.isEnabled=model.geoOffset>0;next.isEnabled=model.geoOffset+60<total
            if(parent.isBlank()&&query.trim().length>=3&&model.geoOffset==0) {
                delay(650)
                try {
                    val remote=app.geocoding.search(query,fmt.language,model.country.ifBlank { null })
                    val unique=remote.filter { p->page.entries.none { it.place.id==p.id||it.place.key==p.key } }
                    if(unique.isNotEmpty()) { val updated=rows+PickerItem("online-header",context.getString(R.string.world_results),heading=true)+unique.map { p->PickerItem("remote:"+p.id,fmt.location(p)) { select(p) } };adapter.submit(updated) }
                    else if(rows.isEmpty()) { message.visibility=VISIBLE;message.text=context.getString(R.string.no_results) }
                } catch(e:CancellationException) { throw e } catch(e:Exception) {
                    message.visibility=VISIBLE
                    message.text=fmt.apiRestriction(e as? WeatherFailure?:WeatherFailure(R.string.network_error))
                }
            } else if(query.isNotBlank()&&page.count==0&&available) { message.visibility=VISIBLE;message.text=context.getString(R.string.no_results) }
        }
    }
    fun acceptVoice(name:String) {
        input.setText(name)
        input.setSelection(input.text?.length?:0)
        input.requestFocus()
        val ime=context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        ime.hideSoftInputFromWindow(windowToken,0)
    }
    fun close() { job?.cancel();observer?.cancel() }
}
class CountryChooser(c:Context,scope:CoroutineScope,catalog:Catalog,current:String="",selected:(Country?)->Unit):LinearLayout(c) {
    init {
        orientation=VERTICAL;setPadding(c.dp(16),0,c.dp(16),c.dp(8))
        val field=TextInputLayout(c).apply { hint=c.getString(R.string.country_search) };val input=TextInputEditText(c).apply { isSingleLine=true };field.addView(input);addView(field,LayoutParams(-1,-2))
        val list=RecyclerView(c);val adapter=PickerAdapter();list.layoutManager=LinearLayoutManager(c);list.adapter=adapter;addView(list,LayoutParams(-1,0,1f))
        scope.launch {
            val lang=Settings(c).language();val countries=withContext(Dispatchers.IO) { catalog.countries.sortedBy { it.title(lang) } }
            fun update(q:String) { val query=Policy.normalize(q);adapter.submit(listOf(PickerItem("global",c.getString(R.string.all_world),selected=current.isBlank()) { selected(null) })+countries.filter { query.isBlank()||listOf(it.code,it.name,it.ru,it.tg).any { n->Policy.normalize(n).contains(query) } }.map { country->PickerItem(country.code,country.title(lang),selected=country.code==current) { selected(country) } }) }
            input.addTextChangedListener(object:TextWatcher { override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){};override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { update(s.toString()) };override fun afterTextChanged(s:Editable?){} });update("");input.requestFocus()
        }
    }
}

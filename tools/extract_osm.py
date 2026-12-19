"""Extract only geographic names and administrative boundaries from a permitted OSM country dump."""
import osmium,shapely,sys,json,pathlib,collections
source=pathlib.Path(sys.argv[1]);target=pathlib.Path(sys.argv[2]);wkb=osmium.geom.WKBFactory()
class Names(osmium.SimpleHandler):
 def __init__(self):super().__init__();self.places=[];self.areas=[]
 def node(self,n):
  if n.tags.get('place') not in ['city','town','village','hamlet','isolated_dwelling','suburb','neighbourhood']:return
  tags={t.k:t.v for t in n.tags if t.k in ['name','name:ru','name:tg','name:en','int_name','alt_name','old_name','place','population','wikidata','geonames:id','is_in','is_in:district']}
  if not any(k in tags for k in ['name','name:ru','name:tg']):return
  if n.location.valid():self.places.append(dict(id='osm:n'+str(n.id),lat=n.location.lat,lon=n.location.lon,tags=tags))
 def area(self,a):
  if a.tags.get('boundary')!='administrative' or a.tags.get('admin_level') not in ['4','6','8']:return
  tags={t.k:t.v for t in a.tags if t.k in ['name','name:ru','name:tg','name:en','int_name','alt_name','old_name','admin_level','wikidata','geonames:id','ISO3166-2','ref']}
  if not any(k in tags for k in ['name','name:ru','name:tg']):return
  try:
   geom=shapely.from_wkb(bytes.fromhex(wkb.create_multipolygon(a)))
   if not geom.is_valid:geom=shapely.make_valid(geom)
   point=geom.representative_point()
   self.areas.append(dict(id='osm:'+('w' if a.from_way() else 'r')+str(a.orig_id()),lat=point.y,lon=point.x,tags=tags,wkb=shapely.to_wkb(geom).hex()))
  except Exception:pass
h=Names();h.apply_file(str(source),locations=True,idx='flex_mem')
target.write_text(json.dumps(dict(places=h.places,areas=h.areas),ensure_ascii=False,separators=(',',':')))
print('OSM',len(h.places),'places;',len(h.areas),'boundaries',collections.Counter(a['tags']['admin_level'] for a in h.areas),flush=True)
for a in h.areas:
 if a['tags']['admin_level'] in ['4','6']:print(a['id'],a['tags'],flush=True)

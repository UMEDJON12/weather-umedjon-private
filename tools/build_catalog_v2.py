"""Build the distributable derivative catalogue. GeoNames CC BY 4.0 + OSM ODbL 1.0."""
from pathlib import Path
import json,sqlite3,zipfile,unicodedata,re,collections,math,hashlib,sys
import shapely
from shapely.geometry import Point
from shapely.strtree import STRtree
from babel import Locale
root=Path(__file__).resolve().parents[1];extract=Path(sys.argv[1]);osm=json.loads(extract.read_text())
def norm(s):
 s=s.lower().translate(str.maketrans({'ё':'е','ӣ':'и','ӯ':'у','қ':'к','ғ':'г','ҳ':'х','ҷ':'ч'}))
 return ' '.join(re.findall(r'[^\W_]+',''.join(c for c in unicodedata.normalize('NFKD',s) if not unicodedata.combining(c))))
def names(t):
 return set(v.strip() for k,v in t.items() if k in ['name','name:ru','name:tg','name:en','int_name','alt_name','old_name'] for v in re.split('[;,]',v) if v.strip())
def admin_norm(s):
 s=norm(s)
 for x in ['нохияи ','нохия','вилояти ','район ','район им ','district','region','province','oblast','область','республика','автономная']:
  s=s.replace(x,' ')
 return ' '.join(s.split())
gn_db=sqlite3.connect(root/'geodata/history/tajikistan.db');gn_db.row_factory=sqlite3.Row
items={r['id']:dict(r) for r in gn_db.execute('select * from places')};gn_db.close()
raw=[r.split('\t') for r in zipfile.ZipFile(root/'geodata/TJ.zip').read('TJ.txt').decode().splitlines()];raw={r[0]:r for r in raw}
wikidata={};z=zipfile.ZipFile(root/'geodata/TJ-alternate.zip')
for line in z.read('TJ.txt').decode().splitlines():
 a=line.split('\t')
 if len(a)>3 and a[2]=='wkdt' and 'gn:'+a[1] in items:wikidata[a[3]]='gn:'+a[1]
root_ids={'TJ-DU':'gn:7280679','TJ-RA':'gn:6452615','TJ-KT':'gn:1347488','TJ-GB':'gn:1221692','TJ-SU':'gn:1221092'}
for id,p in items.items():
 r=raw[id[3:]];p['cc']='TJ';p['region_id']=next((k for k,v in items.items() if v['kind']=='ADM1' and v['region']==p['region']),'')
 p['district_id']='gn:'+r[11] if ('gn:'+r[11]) in items else '';p['local_id']='gn:'+r[12] if ('gn:'+r[12]) in items else ''
 p['level']={'ADM1':1,'ADM2':2,'ADM3':3}.get(p['kind'],4);p['aliases']=set(json.loads(p['aliases']));p['parent']='';p['norm']=norm(p['ru'] or p['name'])
areas=[];ids={};country_geom=shapely.union_all([shapely.from_wkb(bytes.fromhex(a['wkb'])) for a in osm['areas'] if a['tags'].get('ISO3166-2') in root_ids])
assert not country_geom.is_empty
merged_admin=0
for a in sorted(osm['areas'],key=lambda a:int(a['tags']['admin_level'])):
 t=a['tags'];g=shapely.from_wkb(bytes.fromhex(a['wkb']));point=g.representative_point()
 if not country_geom.covers(point):continue
 level={'4':1,'6':2,'8':3}[t['admin_level']]
 id=root_ids.get(t.get('ISO3166-2')) or wikidata.get(t.get('wikidata'))
 if id and items[id]['level']!=level:id=None
 if not id:
  possibles=[k for k,p in items.items() if p['level']==level and {admin_norm(n) for n in p['aliases']}&{admin_norm(n) for n in names(t)}]
  if len(possibles)==1:
   candidate=items[possibles[0]]
   distance=111195*math.hypot(candidate['lat']-a['lat'],(candidate['lon']-a['lon'])*math.cos(math.radians(a['lat'])))
   if distance<(20000 if level==3 else 100000):id=possibles[0]
 if not id:id=a['id']
 if id in items:
  p=items[id];p['aliases'].update(names(t));p['ru']=p['ru'] or t.get('name:ru','');p['tg']=t.get('name:tg',p['tg']);p['source']+='; OpenStreetMap '+a['id']+' ODbL 1.0';merged_admin+=1
 else:
  p=dict(id=id,name=t.get('name',t.get('name:ru',t.get('name:tg'))),ru=t.get('name:ru',''),tg=t.get('name:tg',''),lat=a['lat'],lon=a['lon'],region='',district='',kind='ADM'+str(level),zone='Asia/Dushanbe',pop=0,aliases=names(t),source='OpenStreetMap '+a['id']+' ODbL 1.0',cc='TJ',parent='',level=level,norm='',region_id='',district_id='',local_id='');items[id]=p
 a.update(id=id,geom=g,level=level);areas.append(a)
for level in [1,2,3]:
 subset=[a for a in areas if a['level']==level];tree=STRtree([a['geom'] for a in subset]);ids[level]=(subset,tree)
def covering(lat,lon,level):
 subset,tree=ids[level];point=Point(lon,lat)
 candidates=[subset[i] for i in tree.query(point) if subset[i]['geom'].covers(point)]
 return min(candidates,key=lambda a:a['geom'].area)['id'] if candidates else ''
# Spatial match requires containment, never nearest-district inference.
for p in items.values():
 for level,key in [(1,'region_id'),(2,'district_id'),(3,'local_id')]:
  if p['level']>level:p[key]=covering(p['lat'],p['lon'],level) or p[key]
 for level,key in [(1,'region_id'),(2,'district_id'),(3,'local_id')]:
  if p['level']==level:p[key]=p['id']
base_size=len(items);matched=0;outside=0;cells=collections.defaultdict(list)
for p in items.values():
 if p['level']==4:cells[(int(p['lat']*100),int(p['lon']*100))].append(p)
for a in osm['places']:
 if not country_geom.covers(Point(a['lon'],a['lat'])):outside+=1;continue
 t=a['tags'];aliases=names(t);normalized={norm(n) for n in aliases};id=None
 explicit='gn:'+t.get('geonames:id','')
 if explicit in items and items[explicit]['level']==4:id=explicit
 elif wikidata.get(t.get('wikidata')) in items and items[wikidata[t['wikidata']]]['level']==4:id=wikidata[t['wikidata']]
 if not id:
  candidates=[];cx=int(a['lat']*100);cy=int(a['lon']*100)
  for x in range(cx-1,cx+2):
   for y in range(cy-1,cy+2):
    for p in cells[x,y]:
     if not normalized.intersection(norm(n) for n in p['aliases']):continue
     dist=111195*math.hypot(p['lat']-a['lat'],(p['lon']-a['lon'])*math.cos(math.radians(a['lat'])))
     if dist<700:candidates.append((dist,p['id']))
  candidates.sort()
  if candidates and (len(candidates)==1 or candidates[1][0]-candidates[0][0]>200):id=candidates[0][1]
 if id:
  p=items[id];p['aliases'].update(aliases);p['ru']=t.get('name:ru') or p['ru'];p['tg']=t.get('name:tg') or p['tg'];p['source']+='; OpenStreetMap '+a['id']+' ODbL 1.0';matched+=1
 else:
  id=a['id'];p=dict(id=id,name=t.get('name',t.get('name:ru',t.get('name:tg'))),ru=t.get('name:ru',''),tg=t.get('name:tg',''),lat=a['lat'],lon=a['lon'],region='',district='',kind='PPLX' if t['place'] in ['suburb','neighbourhood'] else 'PPL',zone='Asia/Dushanbe',pop=int(t.get('population','0')) if t.get('population','').isdigit() else 0,aliases=aliases,source='OpenStreetMap '+a['id']+' ODbL 1.0',cc='TJ',parent='',level=4,norm='',region_id='',district_id='',local_id='');items[id]=p
 for level,key in [(1,'region_id'),(2,'district_id'),(3,'local_id')]:p[key]=covering(p['lat'],p['lon'],level) or p[key]
for p in items.values():
 p['parent']=next((p[k] for k in ['local_id','district_id','region_id'] if p[k] and p[k]!=p['id']),'')
 region=items.get(p['region_id']);district=items.get(p['district_id'])
 p['region']=region['region'] if region and region['region'] else p['region']
 p['district']=(district['ru'] or district['name']) if district else p['district']
 p['norm']=norm(p['ru'] or p['name'])
path=root/'geodata/history/tajikistan_v2.db';path.unlink(missing_ok=True);db=sqlite3.connect(path)
cols='id TEXT PRIMARY KEY,name TEXT NOT NULL,ru TEXT,tg TEXT,lat REAL,lon REAL,region TEXT,district TEXT,kind TEXT,zone TEXT,pop INTEGER,aliases TEXT,source TEXT,cc TEXT,parent TEXT,level INTEGER,norm TEXT,region_id TEXT,district_id TEXT,local_id TEXT'
db.executescript('CREATE TABLE places('+cols+');CREATE VIRTUAL TABLE names USING fts4(place_id,term,notindexed=place_id,tokenize=unicode61);CREATE INDEX place_parent ON places(parent,level);CREATE INDEX place_region ON places(region_id,level);CREATE INDEX place_district ON places(district_id,level);CREATE INDEX place_local ON places(local_id,level);CREATE INDEX place_norm ON places(norm);CREATE TABLE metadata(key TEXT PRIMARY KEY,value TEXT);')
keys=['id','name','ru','tg','lat','lon','region','district','kind','zone','pop','aliases','source','cc','parent','level','norm','region_id','district_id','local_id']
for p in items.values():
 q=p.copy();q['aliases']=json.dumps(sorted(p['aliases']),ensure_ascii=False)
 db.execute('INSERT INTO places VALUES('+','.join('?' for _ in keys)+')',[q[k] for k in keys])
 for n in sorted(set(norm(n) for n in p['aliases']|{p['name'],p['ru'],p['tg']} if n)):db.execute('INSERT INTO names VALUES(?,?)',(p['id'],n))
settlements=[p for p in items.values() if p['level']==4 and p['kind'].startswith('P')]
report=dict(version=2,total=len(items),settlements=len(settlements),administrative=sum(p['kind'].startswith('ADM') for p in items.values()),administrative_unclassified=sum(p['kind']=='ADMD' for p in items.values()),osm_admin_boundaries=len(areas),osm_nodes_within_country=len(osm['places'])-outside,osm_nodes_matched_to_existing=matched,osm_nodes_added=sum(p['id'].startswith('osm:n') for p in items.values()),settlements_with_district=sum(bool(p['district_id']) for p in settlements),settlements_with_jamoat=sum(bool(p['local_id']) for p in settlements),districts_with_settlements=len({p['district_id'] for p in settlements if p['district_id']}),admin_by_level=dict(collections.Counter(p['level'] for p in items.values() if p['level']<4)),country='TJ',license='ODbL-1.0 (GeoNames contents CC BY 4.0)',source='GeoNames + OpenStreetMap contributors, Geofabrik extract 2026-11-02T21:21:26Z',matching='GeoNames ID/Wikidata; unique compatible name within 700m with ambiguity margin 200m; administrative links by polygon containment, not nearest point')
for k,v in [('country','TJ'),('version','2'),('license','ODbL-1.0'),('count',str(len(items))),('created','2026-11-03')]:db.execute('INSERT INTO metadata VALUES(?,?)',(k,v))
db.commit();assert db.execute('PRAGMA integrity_check').fetchone()[0]=='ok';db.execute('VACUUM');db.close()
report['sha256']=hashlib.sha256(path.read_bytes()).hexdigest();(root/'docs/catalog-v2-report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2));print(json.dumps(report,ensure_ascii=False,indent=2))
# Country names come from Unicode CLDR via Babel; GeoNames defines the available country codes.
info=Path(sys.argv[2]);countries=[]
for line in info.read_text().splitlines():
 if not line or line.startswith('#'):continue
 r=line.split('\t');cc=r[0]
 if len(r)<17 or len(cc)!=2 or cc in ['CS','AN']:continue
 countries.append(dict(code=cc,name=r[4],ru=Locale.parse('ru').territories.get(cc,r[4]),tg=Locale.parse('tg').territories.get(cc,r[4]),geoname=r[16]))
(root/'app/src/main/assets/countries.json').write_text(json.dumps(countries,ensure_ascii=False,separators=(',',':')))
print('Countries',len(countries))

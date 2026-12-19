"""Non-destructive catalogue repair from distributable v2 and original OSM polygons."""
from pathlib import Path
import sqlite3,json,re,hashlib,shutil,collections,unicodedata
import shapely
from shapely.geometry import Point
root=Path(__file__).resolve().parents[1]
source=root/'geodata/history/tajikistan_v2.db';target=root/'geodata/history/tajikistan_v3.db'
shutil.copyfile(source,target);db=sqlite3.connect(target);db.row_factory=sqlite3.Row
items={r['id']:dict(r) for r in db.execute('SELECT * FROM places')};original={k:dict(v) for k,v in items.items()}
osm=json.loads((root/'geodata/tj-osm-subset.json').read_text());areas={a['id']:a for a in osm['areas']}
def norm(s):
 s=s.lower().translate(str.maketrans({'ё':'е','ӣ':'и','ӯ':'у','қ':'к','ғ':'г','ҳ':'х','ҷ':'ч'}))
 return ' '.join(re.findall(r'[^\W_]+',''.join(c for c in unicodedata.normalize('NFKD',s) if not unicodedata.combining(c))))
def names(tags):return sorted({v.strip() for k,v in tags.items() if k in ['name','name:ru','name:tg','name:en','int_name','alt_name','old_name'] for v in re.split('[;,]',v) if v.strip()})
# Two actual, disjoint OSM areas shared an erroneous generic name tag in the source.
rohati='osm:r15517408';asht='osm:r15525761';a=areas[asht];t=a['tags'];old=items[rohati]
old.update(name=areas[rohati]['tags']['name'],tg=areas[rohati]['tags'].get('name:tg',''),ru=areas[rohati]['tags'].get('name:ru',''),aliases=json.dumps(names(areas[rohati]['tags']),ensure_ascii=False),source='OpenStreetMap '+rohati+' ODbL 1.0')
# name:tg and name:en agree with the area location and distinct Wikidata identifier.
verified={k:v for k,v in t.items() if k!='name'};aliases=names(verified)
if asht not in items:
 p={k:'' for k in old};p.update(id=asht,name=t['name:tg'],ru=t.get('name:ru',''),tg=t['name:tg'],lat=a['lat'],lon=a['lon'],kind='ADM3',zone='Asia/Dushanbe',pop=0,cc='TJ',level=3,aliases=json.dumps(aliases,ensure_ascii=False),source='OpenStreetMap '+asht+' ODbL 1.0; original name tag conflicts with name:tg/name:en; display uses explicit name:tg')
 items[asht]=p
mapping={}
for p in items.values():
 for oid in re.findall(r'osm:r\d+',p['source']):
  if oid in areas:mapping[oid]=p['id']
mapping[rohati]=rohati;mapping[asht]=asht
geometries={id:shapely.from_wkb(bytes.fromhex(a['wkb'])) for id,a in areas.items()}
def covering(lat,lon,level):
 point=Point(lon,lat);cs=[(id,g) for id,g in geometries.items() if areas[id]['tags']['admin_level']==str(level) and g.covers(point) and id in mapping]
 return mapping[min(cs,key=lambda x:x[1].area)[0]] if cs else ''
# Assign area parents in increasing level order, then settlement links by containment.
for p in sorted(items.values(),key=lambda p:p['level']):
 if p['level']<4:
  for level,key in [(1,'region_id'),(2,'district_id'),(3,'local_id')]:
   if p['level']==level:p[key]=p['id']
   elif p['level']>level:p[key]=covering(p['lat'],p['lon'],{1:4,2:6,3:8}[level]) or p[key]
for p in items.values():
 if p['kind'].startswith('P'):
  for level,key in [(4,'region_id'),(6,'district_id'),(8,'local_id')]:p[key]=covering(p['lat'],p['lon'],level) or p[key]
# Never retain a known contradictory jamoat link; uncertain links stay unassigned.
conflicts=[]
for p in items.values():
 j=items.get(p['local_id'])
 if j and p['level']>3 and any(p[k] and j[k] and p[k]!=j[k] for k in ['region_id','district_id']):
  conflicts.append(p['id']);p['local_id']=''
 p['parent']=next((p[k] for k in ['local_id','district_id','region_id'] if p[k] and p[k]!=p['id']),'')
 region=items.get(p['region_id']);district=items.get(p['district_id'])
 if region and region['region']:p['region']=region['region']
 if district:p['district']=district['ru'] or district['tg'] or district['name']
 p['norm']=norm(p['ru'] or p['name'])
keys=list(next(iter(items.values())).keys())
for p in items.values():
 db.execute('INSERT OR REPLACE INTO places('+','.join(keys)+') VALUES('+','.join('?' for _ in keys)+')',[p[k] for k in keys])
for id in [rohati,asht]:
 db.execute('DELETE FROM names WHERE place_id=?',(id,))
 p=items[id]
 for name in sorted({norm(s) for s in json.loads(p['aliases'])+[p['name'],p['ru'],p['tg']] if s}):db.execute('INSERT INTO names VALUES(?,?)',(id,name))
db.execute("INSERT OR REPLACE INTO metadata VALUES('version','3')");db.execute("INSERT OR REPLACE INTO metadata VALUES('count',?)",(str(len(items)),));db.commit();assert db.execute('PRAGMA integrity_check').fetchone()[0]=='ok'
assert all(items[k]['lat']==v['lat'] and items[k]['lon']==v['lon'] for k,v in original.items())
assert all(k in items for k in original)
settlements=[p for p in items.values() if p['kind'].startswith('P')]
changes=[{'id':k,'before':{key:v[key] for key in ['region_id','district_id','local_id','parent']},'after':{key:items[k][key] for key in ['region_id','district_id','local_id','parent']}} for k,v in original.items() if any(v[key]!=items[k][key] for key in ['region_id','district_id','local_id','parent'])]
report=dict(version=3,total=len(items),settlements=len(settlements),district_records=sum(p['level']==2 for p in items.values()),jamoat_records=sum(p['level']==3 for p in items.values()),regions=sum(p['level']==1 for p in items.values()),administrative_unclassified=sum(p['kind']=='ADMD' for p in items.values()),settlements_with_region=sum(bool(p['region_id']) for p in settlements),settlements_with_district=sum(bool(p['district_id']) for p in settlements),settlements_with_jamoat=sum(bool(p['local_id']) for p in settlements),unassigned=[p['id'] for p in items.values() if not p['parent'] and p['level']!=1],changed_links=changes,cleared_inconsistent_links=conflicts,existing_ids_preserved=True,existing_coordinates_preserved=True,source='GeoNames CC BY 4.0 + OpenStreetMap contributors ODbL 1.0; original Geofabrik snapshot 2026-11-02T21:21:26Z',known_source_conflict={'osm:r15525761':t},license='ODbL-1.0 (GeoNames contents CC BY 4.0)')
db.execute('VACUUM');db.close();report['sha256']=hashlib.sha256(target.read_bytes()).hexdigest();(root/'docs/catalog-v3-report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2));print(json.dumps({k:v for k,v in report.items() if k not in ['changed_links','known_source_conflict']},ensure_ascii=False,indent=2));print('changed links',len(changes))

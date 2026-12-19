"""Rebuild using the official GeoNames country and alternate-name exports. No scraping."""
import sqlite3,zipfile,unicodedata,re,json,collections,hashlib,sys
from pathlib import Path
root=Path(__file__).resolve().parents[1]
src=Path(sys.argv[1]) if len(sys.argv)>1 else root/'geodata'
def norm(s):
 s=s.lower().translate(str.maketrans({'ё':'е','ӣ':'и','ӯ':'у','қ':'к','ғ':'г','ҳ':'х','ҷ':'ч'}))
 return ' '.join(re.findall(r'\w+', ''.join(c for c in unicodedata.normalize('NFKD',s) if not unicodedata.combining(c))))
rows=[r.split('\t') for r in zipfile.ZipFile(src/'TJ.zip').read('TJ.txt').decode().splitlines()]
byid={r[0]:r for r in rows}
overrides=json.loads((src/"name-overrides.json").read_text()) if (src/"name-overrides.json").exists() else {}
alts=collections.defaultdict(list)
z=zipfile.ZipFile(src/'TJ-alternate.zip')
for r in z.read('TJ.txt').decode().splitlines():
 p=r.split('\t');alts[p[1]].append(p)
admins={(r[10],r[11]):r for r in rows if r[7]=='ADM2'}
path=root/'geodata/history/tajikistan.db'
path.unlink(missing_ok=True)
db=sqlite3.connect(path)
db.executescript('''CREATE TABLE places(id TEXT PRIMARY KEY,name TEXT NOT NULL,ru TEXT,tg TEXT,lat REAL NOT NULL,lon REAL NOT NULL,region TEXT,district TEXT,kind TEXT,zone TEXT,pop INTEGER,aliases TEXT,source TEXT);
CREATE VIRTUAL TABLE names USING fts4(place_id,term,notindexed=place_id,tokenize=unicode61);
CREATE INDEX places_region ON places(region);''')
counts=collections.Counter();noadmin=0;language=collections.Counter()
def lname(r,lang):
 if overrides.get(r[0],{}).get(lang):return overrides[r[0]][lang]
 names=[a for a in alts[r[0]] if a[2]==lang and not (len(a)>7 and a[7]=='1')]
 names.sort(key=lambda a:a[4]=='1',reverse=True)
 return names[0][3] if names else ''
for r in rows:
 if not (r[6]=='P' or r[6]=='A' and r[7] not in ['PCLI','ADM1H']):continue
 district=admins.get((r[10],r[11])) if r[11] else None
 district_name=(lname(district,'ru') or lname(district,'tg') or district[1]) if district else ''
 aliases=set([r[1],r[2]]+r[3].split(',')+[a[3] for a in alts[r[0]] if a[2] not in ['link','wkdt','post','iata','icao']])
 ru,tg=lname(r,'ru'),lname(r,'tg')
 aliases.update([v for k,v in overrides.get(r[0],{}).items() if k in ['ru','tg']])
 language['ru']+=bool(ru);language['tg']+=bool(tg)
 db.execute('INSERT INTO places VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)',('gn:'+r[0],r[1],ru,tg,float(r[4]),float(r[5]),r[10],district_name,r[7],r[17] or 'Asia/Dushanbe',int(r[14]),json.dumps(sorted(aliases),ensure_ascii=False),'GeoNames CC BY 4.0'))
 for a in set(norm(a) for a in aliases if a):db.execute('INSERT INTO names VALUES(?,?)',('gn:'+r[0],a))
 counts[r[7]]+=1;noadmin+=r[6]=='P' and not district_name
 # Avoid assigning geographically nearest district: that is not reliable in mountain regions.
db.commit();db.execute('VACUUM');db.close()
report={'source':'https://download.geonames.org/export/dump/TJ.zip','alternate_source':'https://download.geonames.org/export/dump/alternatenames/TJ.zip','retrieved':'2026-11-03','total':sum(counts.values()),'settlement_class':sum(v for k,v in counts.items() if k.startswith('P')),'administrative':sum(v for k,v in counts.items() if not k.startswith('P')),'by_feature':dict(counts),'localized_names':dict(language),'settlements_without_district':noadmin,'input_sha256':{p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in [src/'TJ.zip',src/'TJ-alternate.zip']},'name_overrides':overrides,'database_sha256':hashlib.sha256(path.read_bytes()).hexdigest()}
(root/'docs/catalog-report.json').write_text(json.dumps(report,indent=2,ensure_ascii=False));print(json.dumps(report,ensure_ascii=False,indent=2))

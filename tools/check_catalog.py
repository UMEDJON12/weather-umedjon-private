from pathlib import Path
import sqlite3,sys,time,json
sys.path.insert(0,str(Path(__file__).parent))
# Deliberately independent SQL assertions on the actual packaged catalog.
p=Path(__file__).resolve().parents[1]
db=sqlite3.connect(p/'geodata/history/tajikistan.db')
assert db.execute('pragma integrity_check').fetchone()[0]=='ok'
assert db.execute('select count(*) from places').fetchone()[0]==2917
assert db.execute("select count(*) from places where kind like 'P%'").fetchone()[0]==2801
assert db.execute('select count(*) from places where lat not between -90 and 90 or lon not between -180 and 180').fetchone()[0]==0
cases={'душанбе':'gn:1221874','бохтар':'gn:1220747','куляб':'gn:1221194','кушониен':'gn:8220958','kushoniyon':'gn:8220958','джалолиддини балхи':'gn:8221250'}
for q,id in cases.items():
 t=time.perf_counter();hits=db.execute('select place_id from names where names match ?',('"'+q+'"*',)).fetchall();assert (id,) in hits,(q,id,hits);print(q,id,round((time.perf_counter()-t)*1000,3),'ms')
assert not db.execute('select id from places group by id having count(*)>1').fetchall()
print('Catalog integrity, coordinates, unique IDs, six searches: passed')

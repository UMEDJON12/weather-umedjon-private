"""Build the release catalogue from the v3 database and the licensed OSM extract."""
import json
from pathlib import Path
import re
import shutil
import sqlite3
import struct
import unicodedata

root = Path(__file__).resolve().parents[1]
target = root / 'app/src/main/assets/tajikistan_v4.db'
shutil.copyfile(root / 'geodata/history/tajikistan_v3.db', target)
db = sqlite3.connect(target)
place_id = 'gn:1220862'
aliases, source = db.execute('SELECT aliases,source FROM places WHERE id=?',(place_id,)).fetchone()
names = sorted(set(json.loads(aliases) + ['Сомониён','Сомониен','Somoniyon','Somonijon']))
db.execute('UPDATE places SET name=?,ru=?,tg=?,norm=?,aliases=?,source=? WHERE id=?',
           ('Сомониён','Сомониён','Сомониён','сомониен',json.dumps(names,ensure_ascii=False),
            source+'; Central Commission for Elections and Referenda via Khovar',place_id))
def normalize(name):
    return ' '.join(re.findall(r'[^\W_]+',''.join(c for c in unicodedata.normalize('NFKD',name.lower()) if not unicodedata.combining(c))))
db.execute('DELETE FROM names WHERE place_id=?',(place_id,))
db.executemany('INSERT INTO names VALUES (?,?)',[(place_id,name) for name in sorted(set(map(normalize,names)))])
db.execute('CREATE TABLE boundaries (id TEXT,level INTEGER,west REAL,south REAL,east REAL,north REAL,shape BLOB)')
db.execute('CREATE INDEX boundary_west ON boundaries(west)')
mapping = {}
for ident, source in db.execute('SELECT id,source FROM places ORDER BY level DESC,id'):
    for rel in re.findall(r'osm:r\d+',source):
        mapping[rel] = ident
mapping.update({f'osm:r{n}':f'osm:r{n}' for n in (15517408,15525761)})

def bounds(blob):
    points=[]
    def read(offset):
        order = '<' if blob[offset] == 1 else '>'
        kind,count = struct.unpack_from(order+'II',blob,offset+1)
        offset+=9
        if kind == 6:
            for _ in range(count):
                offset=read(offset)
        else:
            assert kind == 3
            for _ in range(count):
                n,=struct.unpack_from(order+'I',blob,offset)
                offset+=4
                end=offset+16*n
                points.extend(struct.iter_unpack(order+'dd',memoryview(blob)[offset:end]))
                offset=end
        return offset
    assert read(0)==len(blob)
    x,y=zip(*points)
    return min(x),min(y),max(x),max(y)

for item in json.loads((root/'geodata/tj-osm-subset.json').read_text())['areas']:
    ident=mapping.get(item['id'])
    if ident is None:continue
    level={'4':1,'6':2,'8':3}[item['tags']['admin_level']]
    assert db.execute('SELECT level FROM places WHERE id=?',(ident,)).fetchone()==(level,)
    blob=bytes.fromhex(item['wkb'])
    db.execute('INSERT INTO boundaries VALUES (?,?,?,?,?,?,?)',(ident,level,*bounds(blob),blob))
db.execute("UPDATE metadata SET value='4' WHERE key='version'")
db.commit()
assert db.execute('PRAGMA integrity_check').fetchone()==('ok',)
db.execute('VACUUM')
print(db.execute('SELECT level,count(*) FROM boundaries GROUP BY level').fetchall())

import urllib.request,urllib.parse,re,concurrent.futures,subprocess,hashlib,json,tempfile,atexit,shutil
from pathlib import Path
project=Path(__file__).resolve().parents[1]
root=Path(tempfile.mkdtemp(prefix='weather-sounds-'))
atexit.register(shutil.rmtree,root)
dest=project/'app/src/main/res/raw'
dest.mkdir(exist_ok=True)
names={'birds':'Birds chirping in a garden.ogg','wind':'Howling wind.ogg','rain':'Lluvia intensa.ogg','thunder':'Thunder.ogg'}
def download(item):
 name,title=item
 page='https://commons.wikimedia.org/wiki/File:'+urllib.parse.quote(title.replace(' ','_'))
 key=title.replace(' ','_')
 md5=hashlib.md5(key.encode()).hexdigest()
 url='https://upload.wikimedia.org/wikipedia/commons/'+md5[0]+'/'+md5[:2]+'/'+urllib.parse.quote(key)
 file=root/(name+'-original.ogg')
 if not file.is_file():
  request=urllib.request.Request(url,headers={'User-Agent':'Mozilla/5.0'})
  with urllib.request.urlopen(request,timeout=60) as response:file.write_bytes(response.read())
 print(name,file.stat().st_size,flush=True)
 # Decode a quiet excerpt, limit bass and peaks, make a 2-second overlap at the loop seam.
 wav=root/(name+'.wav')
 subprocess.run(['ffmpeg','-v','error','-y','-ss','3' if name!='thunder' else '0','-i',str(file),'-vn','-t','30','-ac','1','-ar','32000','-af','highpass=f=65,lowpass=f=11000,alimiter=limit=0.5','-c:a','pcm_s16le',str(wav)],check=True)
 return name,page,url,hashlib.sha256(file.read_bytes()).hexdigest()
with concurrent.futures.ThreadPoolExecutor(max_workers=4) as p:rows=list(p.map(download,names.items()))
(project/'docs/sound-originals.json').write_text(json.dumps(rows,indent=2))
import numpy as np,scipy.io.wavfile as wavfile
def loop(name,file):
 rate,data=wavfile.read(file)
 x=data.astype(np.float64)/32768
 overlap=min(rate*2,len(x)//4)
 a=x[-overlap:];b=x[:overlap];t=np.arange(overlap)/overlap
 seam=a*np.cos(t*np.pi/2)+b*np.sin(t*np.pi/2)
 x=np.concatenate([x[overlap:-overlap],seam])
 x*=.4/max(np.max(np.abs(x)),.01)
 target=root/(name+'-loop.wav')
 wavfile.write(target,rate,(x*32767).astype(np.int16))
 subprocess.run(['ffmpeg','-v','error','-y','-i',str(target),'-c:a','libvorbis','-q:a','3',str(dest/('nature_'+name+'.ogg'))],check=True)
loop('birds',root/'birds.wav')
loop('wind',root/'wind.wav')
loop('rain',root/'rain.wav')
# Add low, sparse thunder to the rain excerpt, then normalize both together.
rate,rain=wavfile.read(root/'rain.wav');tr,thunder=wavfile.read(root/'thunder.wav')
x=rain.astype(float)/32768*.55
th=thunder.astype(float)/32768
if len(th)>len(x):th=th[:len(x)]
x[:len(th)]+=th*.28
x*=.4/max(np.max(np.abs(x)),.01)
wavfile.write(root/'storm.wav',rate,(x*32767).astype(np.int16))
loop('storm',root/'storm.wav')
print('Sound loops ready',flush=True)

"""Generate update.json from a verified release APK. Private signing keys are never read."""
from pathlib import Path
import argparse,subprocess,re,hashlib,json,os,glob
parser=argparse.ArgumentParser()
parser.add_argument("apk",type=Path)
parser.add_argument("--notes",required=True,type=Path)
parser.add_argument("--output",required=True,type=Path)
args=parser.parse_args()
sdk=os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"]
def tool(name):
 paths=glob.glob(sdk+"/build-tools/*/"+name)
 return sorted(paths,reverse=True)[0]
signature=subprocess.check_output([tool("apksigner"),"verify","--print-certs",str(args.apk)],text=True)
cert=re.findall(r"certificate SHA-256 digest: ([a-f0-9]+)",signature)
assert cert==["f396b2bfc8e5dc74a03681a2abb8e1145d16b981bb97b80c095f8901d8d418d4"]
badge=subprocess.check_output([tool("aapt"),"dump","badging",str(args.apk)],text=True)
match=re.search(r"package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'",badge)
assert match and match[1]=="com.umedjon.weather"
minimum=int(re.search(r"sdkVersion:'([0-9]+)'",badge)[1]);assert minimum==24
name="Weather-UMEDJON-v"+match[3]+".apk"
assert args.apk.name==name
data={"schemaVersion":1,"applicationId":match[1],"appName":"Погода UMEDJON",
 "versionCode":int(match[2]),"versionName":match[3],"tagName":"v"+match[3],"minSdk":minimum,
 "apkUrl":"https://github.com/UMEDJON12/weather-umedjon-updates/releases/download/v"+match[3]+"/"+name,
 "sizeBytes":args.apk.stat().st_size,"sha256":hashlib.sha256(args.apk.read_bytes()).hexdigest(),
 "signingCertificateSha256":cert[0],"releaseNotes":args.notes.read_text(),"testOnly":False,
 "ready":False,"draft":True,"prerelease":False}
args.output.write_text(json.dumps(data,ensure_ascii=False,indent=2)+"\n")
print(args.output.name)

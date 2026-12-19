"""Upload this task's verified artifacts through a short-lived, encrypted workflow session."""
import base64,hashlib,hmac,json,os,sys,time,urllib.request,urllib.parse
from pathlib import Path
from cryptography.hazmat.primitives import hashes,serialization,padding as symmetric_padding
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers import Cipher,algorithms,modes

import argparse
parser=argparse.ArgumentParser()
parser.add_argument("--session-dir",required=True,type=Path)
args=parser.parse_args()
root=args.session_dir.resolve()
REPO="UMEDJON12/weather-umedjon-updates"
API="https://api.github.com/repos/"+REPO
request=json.loads((root/"draft-request.json").read_text())
key=serialization.load_pem_private_key((root/"upload-private.pem").read_bytes(),password=None)
def public_file(path):
    with urllib.request.urlopen(API+"/contents/"+path+"?ref=main",timeout=30) as r:obj=json.load(r)
    return json.loads(base64.b64decode(obj["content"]))
session=None
for _ in range(120):
    try:
        value=public_file("checks/upload-session.json")
        if value.get("requestId")==request["requestId"]:session=value;break
    except Exception:pass
    time.sleep(3)
assert session,"Encrypted session did not open"
wrapped=base64.b64decode(session["wrappedKeys"])
keys=key.decrypt(wrapped,padding.OAEP(mgf=padding.MGF1(hashes.SHA256()),algorithm=hashes.SHA256(),label=None))
iv=bytes.fromhex(session["iv"]);encrypted=base64.b64decode(session["encryptedToken"])
context=b"Weather scoped upload v1\0"+request["requestId"].encode()+b"\0"+REPO.encode()+b"\0"
assert hmac.compare_digest(hmac.new(keys[32:],context+iv+encrypted,hashlib.sha256).hexdigest(),session["hmac"])
decryptor=Cipher(algorithms.AES(keys[:32]),modes.CBC(iv)).decryptor()
padded=decryptor.update(encrypted)+decryptor.finalize()
unpad=symmetric_padding.PKCS7(128).unpadder()
token=(unpad.update(padded)+unpad.finalize()).decode()
def api(path,method="GET",data=None,raw=False):
    headers={"Authorization":"Bearer "+token,"Accept":"application/vnd.github+json","Content-Type":"application/json"}
    req=urllib.request.Request(API+path,headers=headers,method=method,
        data=json.dumps(data).encode() if data is not None else None)
    with urllib.request.urlopen(req,timeout=120) as response:
        body=response.read()
        return body if raw else json.loads(body) if body else None
release=api("/releases/"+str(session["releaseId"]))
assert release["draft"] and release["tag_name"]==request["tag"]
files=json.loads((root/"draft-files.json").read_text())
existing={a["name"]:a for a in release["assets"]}
for value in files:
    path=Path(value)
    digest=hashlib.sha256(path.read_bytes()).hexdigest()
    if path.name in existing:
        assert existing[path.name]["digest"]=="sha256:"+digest
        continue
    url="https://uploads.github.com/repos/"+REPO+"/releases/"+str(release["id"])+"/assets?name="+urllib.parse.quote(path.name)
    mime="application/octet-stream"
    data=path.read_bytes()
    req=urllib.request.Request(url,method="POST",data=data,
        headers={"Authorization":"Bearer "+token,"Accept":"application/vnd.github+json","Content-Type":mime,"Content-Length":str(len(data))})
    with urllib.request.urlopen(req,timeout=180) as response:asset=json.load(response)
    assert asset["state"]=="uploaded" and asset["size"]==path.stat().st_size
    assert asset["digest"]=="sha256:"+digest
    print("Uploaded",path.name,flush=True)
result={"requestId":request["requestId"],"status":"uploaded"}
path="/contents/checks/upload-client-result.json"
try:sha=api(path)["sha"]
except urllib.error.HTTPError as e:
    if e.code!=404:raise
    sha=None
body={"message":"Complete Weather draft upload","branch":"main","content":base64.b64encode(json.dumps(result).encode()).decode()}
if sha:body["sha"]=sha
api(path,"PUT",body)
print(json.dumps({"draftUrl":release["html_url"],"releaseId":release["id"],"published":False}),flush=True)
# The workflow removes the encrypted session, and its credential expires with the job.
token=None

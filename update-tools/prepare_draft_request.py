"""Prepare a temporary encrypted upload request outside the source directory."""
import argparse,json,secrets,hashlib,os
from pathlib import Path
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
p=argparse.ArgumentParser()
p.add_argument("--metadata",required=True,type=Path)
p.add_argument("--session-dir",required=True,type=Path)
p.add_argument("files",nargs="+",type=Path)
a=p.parse_args()
source=Path(__file__).resolve().parents[1]
session=a.session_dir.resolve()
assert not session.is_relative_to(source),"Keep temporary credentials outside the public source tree"
session.mkdir(mode=0o700,parents=True,exist_ok=True)
os.umask(0o077)
data=json.loads(a.metadata.read_text())
assert data["applicationId"]=="com.umedjon.weather" and data["ready"] is False
key=rsa.generate_private_key(public_exponent=65537,key_size=4096)
private=key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption())
public=key.public_key().public_bytes(serialization.Encoding.PEM,serialization.PublicFormat.SubjectPublicKeyInfo).decode()
(session/"upload-private.pem").write_bytes(private)
request={"requestId":secrets.token_hex(12),"repository":"UMEDJON12/weather-umedjon-updates",
 "applicationId":data["applicationId"],"certificate":data["signingCertificateSha256"],
 "versionCode":data["versionCode"],"sha256":data["sha256"],"tag":data["tagName"],
 "notes":data["releaseNotes"],"publicKeyPem":public,"publicKeySha256":hashlib.sha256(public.encode()).hexdigest()}
(session/"draft-request.json").write_text(json.dumps(request,ensure_ascii=False,indent=2)+"\n")
(session/"draft-files.json").write_text(json.dumps([str(f.resolve()) for f in a.files]))
print("Draft request prepared. Commit only draft-request.json to checks/upload-request.json.")

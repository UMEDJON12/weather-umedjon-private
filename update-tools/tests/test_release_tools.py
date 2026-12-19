import importlib.util,json,os,tempfile,unittest
from pathlib import Path
from unittest.mock import patch
spec=importlib.util.spec_from_file_location("release_tools",Path(__file__).parents[1]/"release_tools.py")
tools=importlib.util.module_from_spec(spec);spec.loader.exec_module(tools)

class ReleaseGateTest(unittest.TestCase):
    def release(self,**kwargs):
        return dict(id=123,draft=False,prerelease=False,published_at="2026-11-06T12:00:00Z",tag_name="v1.0.7",**kwargs)
    def data(self):
        return dict(schemaVersion=1,applicationId=tools.PACKAGE,signingCertificateSha256=tools.CERT,
            testOnly=False,versionName="1.0.7",versionCode=8,minSdk=24,tagName="v1.0.7",sizeBytes=5000,
            sha256="a"*64,apkUrl="https://github.com/"+tools.REPO+"/releases/download/v1.0.7/Weather-UMEDJON-v1.0.7.apk",
            releaseNotes="Новая версия")
    def run_gate(self,release,verified=None,error=None,previous=None):
        with tempfile.TemporaryDirectory() as tmp:
            event=Path(tmp)/"event.json";event.write_text(json.dumps({"release":release}))
            with patch.dict(os.environ,GITHUB_EVENT_PATH=str(event)),patch.object(tools,"api",return_value=release),                 patch.object(tools,"verify_release",return_value=verified or self.data(),side_effect=error) as verifier,                 patch.object(tools,"get_file",return_value=(previous,None)),patch.object(tools,"put_file") as put:
                failure=None
                try:tools.publish()
                except Exception as e:failure=e
                return verifier,put,failure
    def test_draft_never_advances_channel(self):
        r=self.release();r["draft"]=True
        verify,put,error=self.run_gate(r)
        verify.assert_not_called();put.assert_not_called();self.assertIsNone(error)
    def test_prerelease_never_advances_channel(self):
        r=self.release();r["prerelease"]=True
        verify,put,error=self.run_gate(r)
        verify.assert_not_called();put.assert_not_called();self.assertIsNone(error)
    def test_invalid_apk_preserves_old_channel(self):
        _,put,error=self.run_gate(self.release(),error=ValueError("Checksum"))
        self.assertIsNotNone(error);put.assert_not_called()
    def test_publication_advances_only_verified_metadata(self):
        verify,put,error=self.run_gate(self.release())
        self.assertIsNone(error);verify.assert_called_once()
        path,data,_=put.call_args.args
        self.assertEqual("updates/stable.json",path);self.assertTrue(data["ready"])
        self.assertFalse(data["draft"]);self.assertEqual(123,data["releaseId"])
    def test_older_release_cannot_replace_newer_channel(self):
        _,put,error=self.run_gate(self.release(),previous=dict(ready=True,versionCode=9))
        self.assertIsInstance(error,AssertionError);put.assert_not_called()
    def test_metadata_is_bound_to_package_certificate_and_tag(self):
        for field,value in (("applicationId","other.app"),("signingCertificateSha256","b"*64),
                            ("sha256","bad"),("apkUrl","https://other.example/app.apk")):
            data=self.data();data[field]=value
            with self.assertRaises(AssertionError):tools.verify_metadata(data,self.release())

if __name__=="__main__":unittest.main()

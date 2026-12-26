"""Offline contract for owner-release preflight. No secrets or real APK."""
import hashlib, json, os, pathlib, subprocess, tempfile, unittest
ROOT=pathlib.Path(__file__).resolve().parents[1]
SHA='a'*40
PAYLOAD=b'ordinary synthetic test fixture'
class Preflight(unittest.TestCase):
    def run_check(self, result='success', bad_sha=False, bad_run=False):
        with tempfile.TemporaryDirectory() as temp:
            p=pathlib.Path(temp)
            gh=p/'gh'
            gh.write_text("""#!/usr/bin/env python3
import json,os,pathlib,sys
a=sys.argv[1:]
sha=os.environ['SOURCE_SHA']
if a[0]=='api' and '/actions/runs/' in a[1]:
    print(json.dumps(dict(head_sha=('b'*40 if os.environ['BAD_RUN']=='1' else sha),head_repository={'full_name':'borovoy-aa/HomeCinema'},workflow_id=463798350,event='push',status='completed',conclusion='success')))
elif a[0]=='api':
    print(json.dumps({'workflow_runs':[dict(head_sha=sha,head_repository={'full_name':'borovoy-aa/HomeCinema'},workflow_id=i,event='push',status='completed',conclusion=('success' if i!=468031853 else os.environ['PROWLARR_RESULT']),id=n) for n,i in enumerate([463798350,468031853,468234185])]}))
elif a[:2]==['run','download']:
    (pathlib.Path(a[a.index('-D')+1])/'app-release.apk').write_bytes(b'ordinary synthetic test fixture')
elif a[:2]==['release','view']:
    print(json.dumps({'isDraft':False,'assets':[{'name':'NODE01-23-arm64.apk'}]}))
elif a[:2]==['release','download']:
    pathlib.Path(a[a.index('-O')+1]).write_bytes(b'prior')
else: raise SystemExit(1)
""")
            gh.chmod(0o755)
            env=dict(os.environ,PATH=str(p)+os.pathsep+os.environ['PATH'],
                REPO='borovoy-aa/HomeCinema',RUN_ID='1234',SOURCE_SHA=SHA,
                INPUT_SHA='0'*64 if bad_sha else hashlib.sha256(PAYLOAD).hexdigest(),
                PREVIOUS_TAG='v0.2.0-alpha.16',RELEASE_TAG='v0.2.0-alpha.17',VERSION_CODE='24',
                RUNNER_TEMP=str(p),PROWLARR_RESULT=result,BAD_RUN='1' if bad_run else '0')
            return subprocess.run(['bash',str(ROOT/'tools/owner-release-preflight.sh')],env=env,capture_output=True,text=True)
    def test_all_good(self): self.assertEqual(self.run_check().returncode,0)
    def test_failed_fixture(self): self.assertNotEqual(self.run_check(result='failure').returncode,0)
    def test_wrong_digest(self): self.assertNotEqual(self.run_check(bad_sha=True).returncode,0)
    def test_wrong_commit(self): self.assertNotEqual(self.run_check(bad_run=True).returncode,0)
if __name__=='__main__':unittest.main()

#!/usr/bin/env python3
"""Build emulator-only APK fixtures with actual caller/provider, no receiver or networking."""
from pathlib import Path
import subprocess, sys, os, tempfile, shutil, re, hashlib
root=Path(sys.argv[1]).resolve()
src=root/"research/airplay-proof"
tmp=Path(os.environ["RUNNER_TEMP"])/"airplay-ipc"
tmp.mkdir(exist_ok=True)
sdk=Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
bt=sdk/"build-tools/35.0.0"
jar=sdk/"platforms/android-35/android.jar"
def run(*args):
    subprocess.run([str(a) for a in args],check=True)
for k in ("trusted","foreign"):
    run("keytool","-genkeypair","-keystore",tmp/f"{k}.jks","-storepass","testonly","-keypass","testonly","-alias","test","-keyalg","RSA","-keysize","2048","-validity","2","-dname","CN=NODE01 emulator fixture")
    run("keytool","-exportcert","-keystore",tmp/f"{k}.jks","-storepass","testonly","-alias","test","-file",tmp/f"{k}.der")
digest=hashlib.sha256((tmp/"trusted.der").read_bytes()).hexdigest()
owner="283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537"
perm="dev.hck.airplay.permission.CONTROL"
def make(name,pkg,app,files,key,instrument=False):
    d=tmp/name; d.mkdir(); classes=d/"classes";classes.mkdir(); code=d/"code";code.mkdir()
    for n,v in files.items():(code/n).write_text(v.replace(owner,digest))
    instrumentation=f'<instrumentation android:name="dev.hck.tv.CallerTest" android:targetPackage="{pkg}"/>' if instrument else ""
    manifest=d/"AndroidManifest.xml"
    manifest.write_text(f'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{pkg}"><uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>{app}{instrumentation}</manifest>')
    run("javac","-source","8","-target","8","-cp",jar,"-d",classes,*code.glob("*.java"))
    run(bt/"aapt2","link","-I",jar,"--manifest",manifest,"-o",d/"base.apk")
    run(bt/"d8","--lib",jar,"--min-api","26","--output",d,*classes.rglob("*.class"))
    run("zip","-q","-j",d/"base.apk",d/"classes.dex")
    run(bt/"zipalign","-f","4",d/"base.apk",d/"aligned.apk")
    run(bt/"apksigner","sign","--ks",tmp/f"{key}.jks","--ks-pass","pass:testonly","--key-pass","pass:testonly","--out",tmp/f"{name}.apk",d/"aligned.apk")
    run(bt/"apksigner","verify",tmp/f"{name}.apk")
companion=f'<queries><package android:name="dev.hck.tv"/></queries><permission android:name="{perm}" android:protectionLevel="signature"/><application android:label="Fixture" android:allowBackup="false"><provider android:name="io.github.seancheung.airplayer.service.CompanionControl" android:authorities="dev.hck.airplay.control.v1" android:exported="true" android:permission="{perm}"/><activity android:name="io.github.seancheung.airplayer.MainActivity" android:exported="true" android:permission="{perm}"/></application>'
cf={n:(src/n).read_text() for n in ("CompanionControl.java","ControlProtocol.java")}
cf["AirPlayService.java"]="package io.github.seancheung.airplayer.service; public class AirPlayService { public static int managementStop(){return 1;} public static int[] managementSnapshot(){return new int[]{0,0};} }"
cf["MainActivity.java"]="package io.github.seancheung.airplayer; import android.app.*; import android.os.*; import io.github.seancheung.airplayer.service.CompanionControl; public class MainActivity extends Activity { @Override public void onCreate(Bundle b){super.onCreate(b);setResult(CompanionControl.allowOpen(this)?RESULT_OK:RESULT_CANCELED);finish();} }"
caller=f'<queries><package android:name="dev.hck.airplay"/></queries><uses-permission android:name="{perm}"/><application android:label="Fixture caller" android:allowBackup="false"><activity android:name="dev.hck.tv.CallerTest$VisibleActivity" android:exported="false"/></application>'
tf={n:(src/"caller"/n).read_text() for n in ("AirplayControl.java","CallerTest.java")}
make("companion","dev.hck.airplay",companion,cf,"trusted")
make("companion-foreign","dev.hck.airplay",companion,cf,"foreign")
make("tv","dev.hck.tv",caller,tf,"trusted",True)
make("tv-foreign","dev.hck.tv",caller,tf,"foreign",True)
make("other","dev.hck.other",caller,tf,"trusted",True)
for p in tmp.glob("*.jks"):p.unlink()
for p in tmp.glob("*.der"):p.unlink()

#!/usr/bin/env python3
"""Source and built manifest/entrypoint assertions; actual D-pad UI needs physical TV."""
from pathlib import Path
import os
import subprocess
import xml.etree.ElementTree as ET

root=Path(__file__).resolve().parents[1]
ns="{http://schemas.android.com/apk/res/android}"
manifest=ET.parse(root/"tv/src/main/AndroidManifest.xml").getroot()
app=manifest.find("application")
activities={a.attrib[ns+"name"]:a for a in app.findall("activity")}
assert set(activities)=={".Cinema",".TvHome"}
def cats(activity):
    return {c.attrib[ns+"name"] for f in activity.findall("intent-filter") for c in f.findall("category")}
for activity in activities.values():
    assert activity.attrib[ns+"exported"]=="true"
    assert activity.attrib[ns+"launchMode"]=="singleTask"
    assert "android.intent.category.HOME" not in cats(activity)
assert cats(activities[".Cinema"])==set()
assert cats(activities[".TvHome"])=={"android.intent.category.LAUNCHER","android.intent.category.LEANBACK_LAUNCHER"}
assert activities[".Cinema"].attrib[ns+"taskAffinity"]=="dev.hck.tv"
assert activities[".TvHome"].attrib[ns+"taskAffinity"]=="dev.hck.tv.hub"
assert app.find("receiver").attrib[ns+"permission"]=="android.permission.DUMP"
assert {p.attrib[ns+"name"] for p in manifest.findall("uses-permission")}=={"android.permission.INTERNET"}

installer=(root/"android/app/src/main/java/dev/hck/homecinema/Installer.java").read_text()
assert "am start --user current -n dev.hck.tv/.Cinema" in installer
home=(root/"tv/src/main/java/dev/hck/tv/TvHome.java").read_text()
cinema=(root/"tv/src/main/java/dev/hck/tv/Cinema.java").read_text()
assert "Intent(this,Cinema.class)" in home and "TvHubNavigation.EXTRA_ORIGIN" in home
assert "cinema.setNextFocusDownId(exit.getId())" in home and "exit.setNextFocusUpId(cinema.getId())" in home
assert "note.setFocusable(false)" in home and "ещё недоступны" in home
assert "new WebView(" not in home and "new Link(" not in home and "postDelayed(" not in home
assert "new android.content.Intent(this,TvHome.class)" in cinema
assert "hubNavigation.exitTarget()==TvHubNavigation.ExitTarget.HUB" in cinema
assert "home.addCategory(android.content.Intent.CATEGORY_HOME)" in cinema
apk=root/"tv/build/outputs/apk/release/tv-release.apk"
if not apk.is_file():
    raise SystemExit("Build TV APK first")
aapt=Path(os.environ["ANDROID_HOME"])/"build-tools/35.0.0/aapt"
badging=subprocess.check_output([str(aapt),"dump","badging",str(apk)], text=True)
assert "package: name='dev.hck.tv'" in badging
assert "launchable-activity: name='dev.hck.tv.TvHome'" in badging
assert "launchable-activity: name='dev.hck.tv.Cinema'" not in badging
print("TV hub source + packaged launcher, legacy direct Cinema route, task separation, D-pad edges OK")

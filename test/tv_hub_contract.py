#!/usr/bin/env python3
"""Hub entrypoint, packaged launchers, task boundaries, and no hidden runtimes."""
from pathlib import Path
import os
import subprocess
import xml.etree.ElementTree as ET

root=Path(__file__).resolve().parents[1]
ns="{http://schemas.android.com/apk/res/android}"
manifest=ET.parse(root/"tv/src/main/AndroidManifest.xml").getroot()
app=manifest.find("application")
activities={a.attrib[ns+"name"]:a for a in app.findall("activity")}
assert {".Cinema",".TvHome"}<=set(activities)
def cats(activity):
    return {c.attrib[ns+"name"] for f in activity.findall("intent-filter") for c in f.findall("category")}
for name,activity in activities.items():
    assert "android.intent.category.HOME" not in cats(activity)
    if name in {".Cinema",".TvHome"}:
        assert activity.attrib[ns+"exported"]=="true"
        assert activity.attrib[ns+"launchMode"]=="singleTask"
    elif name==".TvPlayback":
        # Shell/ADB-only exact command launch, not available to other apps.
        assert activity.attrib[ns+"exported"]=="true"
        assert activity.attrib[ns+"permission"]=="android.permission.DUMP"
        assert activity.attrib[ns+"launchMode"]=="singleTask"
        assert activity.attrib[ns+"taskAffinity"]=="dev.hck.tv.playback"
        assert activity.attrib[ns+"excludeFromRecents"]=="true"
        assert not cats(activity)
    elif name==".OnlinePlaybackLaunch":
        assert activity.attrib[ns+"exported"]=="true"
        assert activity.attrib[ns+"permission"]=="android.permission.DUMP"
        assert activity.attrib[ns+"noHistory"]=="true"
        assert activity.attrib[ns+"excludeFromRecents"]=="true"
        assert not cats(activity)
    else:
        assert activity.attrib.get(ns+"exported","false")=="false"
        assert not cats(activity)
assert cats(activities[".Cinema"])==set()
assert cats(activities[".TvHome"])=={"android.intent.category.LAUNCHER","android.intent.category.LEANBACK_LAUNCHER"}
assert activities[".Cinema"].attrib[ns+"taskAffinity"]=="dev.hck.tv"
assert activities[".TvHome"].attrib[ns+"taskAffinity"]=="dev.hck.tv.hub"
assert all(r.attrib.get(ns+"permission")=="android.permission.DUMP" for r in app.findall("receiver"))
assert {p.attrib[ns+"name"] for p in manifest.findall("uses-permission")}=={"android.permission.INTERNET"}

installer=(root/"android/app/src/main/java/dev/hck/homecinema/Installer.java").read_text()
assert "am start --user current -n dev.hck.tv/.Cinema" in installer
home=(root/"tv/src/main/java/dev/hck/tv/TvHome.java").read_text()
cinema=(root/"tv/src/main/java/dev/hck/tv/Cinema.java").read_text()
assert "Intent(this,Cinema.class)" in home and "TvHubNavigation.EXTRA_ORIGIN" in home
if ".TvFiles" in activities:
    assert "startActivity(new Intent(this,TvFiles.class))" in home and "HUB_FILES" in home
assert "here.setNextFocusDownId(down)" in home and "here.setNextFocusUpId(up)" in home
assert "setFocusable(true)" in home and "requestFocus()" in home
assert "new WebView(" not in home and "new Link(" not in home and "postDelayed(" not in home
assert "ActionTrace" in home and "Journal.open" in home and "Executors." not in home and "new Handler(" not in home
assert "new android.content.Intent(this,TvHome.class)" in cinema
assert "hubNavigation.exitTarget()==TvHubNavigation.ExitTarget.HUB" in cinema
assert "home.addCategory(android.content.Intent.CATEGORY_HOME)" in cinema
assert "finishClick(ActionTrace.UNOBSERVED);flushTrace()" in cinema
assert "acceptOrigin(intent);acceptOnline(intent);refresh(true)" in cinema and "hubNavigation.restore" in cinema
assert "OnlinePlaybackLaunch.consume()" in cinema
assert (root/"tv/src/main/assets/onest.ttf").read_bytes()==(root/"android/app/src/main/assets/panel/onest.ttf").read_bytes()
assert "SIL Open Font License" in (root/"tv/src/main/assets/OFL-Onest.txt").read_text()
apk=root/"tv/build/outputs/apk/release/tv-release.apk"
if not apk.is_file():
    raise SystemExit("Build TV APK first")
aapt=Path(os.environ["ANDROID_HOME"])/"build-tools/35.0.0/aapt"
badging=subprocess.check_output([str(aapt),"dump","badging",str(apk)], text=True)
assert "package: name='dev.hck.tv'" in badging
assert "launchable-activity: name='dev.hck.tv.TvHome'" in badging
assert "launchable-activity: name='dev.hck.tv.Cinema'" not in badging
assert "launchable-activity: name='dev.hck.tv.TvPlayback'" not in badging
assert "launchable-activity: name='dev.hck.tv.OnlinePlaybackLaunch'" not in badging
print("TV hub source + packaged launcher, direct Cinema route, task isolation, D-pad and logs OK")

#!/usr/bin/env python3
"""Check built Android manifest and packaged notices, not physical receiver behavior."""
import pathlib,sys,xml.etree.ElementTree as ET,zipfile
ns='{http://schemas.android.com/apk/res/android}'
root=ET.parse(sys.argv[1]).getroot()
assert root.get('package')=='dev.hck.airplay',root.get('package')
assert int(root.get(ns+'versionCode'),0)==1
permission='dev.hck.airplay.permission.CONTROL'
perm=[x for x in root.findall('permission') if x.get(ns+'name')==permission]
assert len(perm)==1 and perm[0].get(ns+'protectionLevel') in ('signature','0x2','0x00000002','2')
app=root.find('application')
assert app is not None and app.get(ns+'usesCleartextTraffic')=='false'
assert app.get(ns+'allowBackup')=='false'
expected={'io.github.seancheung.airplayer.MainActivity','io.github.seancheung.airplayer.service.CompanionControl'}
seen=set()
print('Manifest exported components:', [(child.tag,child.get(ns+'name'),child.get(ns+'permission')) for child in app if child.tag in ('activity','activity-alias','service','receiver','provider') and child.get(ns+'exported')=='true'])
for child in app:
    if child.tag not in ('activity','activity-alias','service','receiver','provider'):continue
    name=child.get(ns+'name','')
    assert not any(c.get(ns+'name') in ('android.intent.category.LAUNCHER','android.intent.category.LEANBACK_LAUNCHER') for c in child.findall('.//category'))
    if child.get(ns+'exported')=='true':
        assert name in expected and child.get(ns+'permission')==permission,(child.tag,name)
        seen.add(name)
        if child.tag=='provider':
            assert child.get(ns+'authorities')=='dev.hck.airplay.control.v1'
            assert child.get(ns+'grantUriPermissions')=='false'
    if name.endswith('.service.AirPlayService'):
        assert child.get(ns+'exported')=='false'
assert seen==expected,seen
for child in root.findall('uses-permission'):
    assert child.get(ns+'name') not in {'android.permission.WAKE_LOCK','android.permission.RECEIVE_BOOT_COMPLETED','android.permission.SYSTEM_ALERT_WINDOW','android.permission.USE_FULL_SCREEN_INTENT','android.permission.FOREGROUND_SERVICE','android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE','android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK','android.permission.POST_NOTIFICATIONS'}
with zipfile.ZipFile(sys.argv[2]) as apk:
    names=set(apk.namelist())
    for abi in ('arm64-v8a','armeabi-v7a','x86_64'):assert f'lib/{abi}/libairplay_native.so' in names
    for f in ('AirPlayer-GPL-3.0.txt','UxPlay-GPL-3.0.txt','llhttp-MIT.txt','libplist-LGPL-2.1.txt','libplist-GPL-2.0.txt','ALAC-Apache-2.0.txt','openssl-cmake-MIT.txt','OpenSSL-Apache-2.0.txt','SOURCE-MANIFEST.json','COMPANION-NOTICE.md'):
        assert f'assets/node01-notices/{f}' in names,f
print('APK manifest: exact management components/signature permission, no launcher/boot/wake/overlay/FGS, native ABIs and notice assets')

"""Materialize pinned redistribution dependencies. No secrets or user data."""
import os, shutil, subprocess, hashlib, zipfile, sys
from pathlib import Path
from patch_hls import patch_hls
b = Path('android/binaries')
n = b/'native/arm64-v8a'
n.mkdir(parents=True,exist_ok=True)
def get(url, digest, path):
    f = Path(path)
    if not f.exists():
        subprocess.run(['curl','-fLsS','--retry','3',url,'-o',str(f)+'.part'],check=True)
        Path(str(f)+'.part').rename(f)
    if hashlib.sha256(f.read_bytes()).hexdigest()!=digest:
        raise SystemExit('Checksum mismatch '+str(f))
get('https://codeload.github.com/yumata/lampa/zip/4dca56bd4b7eed52069a43e8421ddd56a7a607bc','3dc6035925421aacca676f628f649c12f1d62d8a3508d08fc59bc5397abae671',b/'lampa.zip')
dest=Path('tv/generated/assets/lampa')
shutil.rmtree(dest,ignore_errors=True)
with zipfile.ZipFile(b/'lampa.zip') as archive:
    for name in archive.namelist():
        path=name.split('/',1)[1]
        if path and not name.endswith('/') and '..' not in path and not path.startswith(('.','/')):
            f=dest/path
            f.parent.mkdir(exist_ok=True,parents=True)
            f.write_bytes(archive.read(name))
f=dest/'index.html'
html=f.read_text()
assert html.count('<head>')==1
f.write_text(html.replace('<head>', '<head><meta charset="UTF-8"><script src="/profile.js"></script><script src="/bridge.js"></script>'))
# Adapt only the confirmed exit action for the native TV shell.
f=dest/'app.min.js'
js=f.read_text()
marker='  function close$3() {'
assert js.count(marker)==1
js=js.replace(marker, marker+"\n    if (typeof window.hcNativeExit === 'function') { window.hcNativeExit(); return; }")
# Confirmed exit must reach native before out() navigates browser history.
marker="            if (a.out) {\n              out();"
assert js.count(marker)==1
js=js.replace(marker, "            if (a.out) {\n              if (typeof window.hcNativeExit === 'function') { window.hcNativeExit(); return; }\n              out();")
# TV WebView may report a zero-size background canvas during initial layout
# or a resize. Skip only that frame; do not swallow unrelated canvas errors.
marker="      var elapsed = Date.now() - start;"
assert js.count(marker)==1
js=js.replace(marker, marker+"""
      if (!new_image || !new_image.width || !new_image.height || !fade.canvas.width || !fade.canvas.height) return;
      if (!old_image || !old_image.width || !old_image.height) {
        fade.globalAlpha = 1;
        fade.drawImage(new_image, 0, 0);
        return;
      }
""")
marker="        this._generateNoise();"
assert js.count(marker)==1
js=js.replace(marker, """        if (!this.canvas.width || !this.canvas.height || !this.noiseCanvas || !this.noiseCanvas.width || !this.noiseCanvas.height) return;
"""+marker)
f.write_text(patch_hls(js))
if '--lampa-only' in sys.argv:
    raise SystemExit(0)
get('https://github.com/YouROK/TorrServer/releases/download/MatriX.152/TorrServer-android-arm64','168045641261c30cef6ce035ad0d14cda74b143f242f844a0733b04680401522',n/'libtorrserver.so')
for url,digest in [
('https://jitpack.io/com/github/MuntashirAkon/libadb-android/3.1.1/libadb-android-3.1.1.aar','e6fcb495a20a507ca4a125afc9c554e838a84b3a15fbcc29f7deafd0f88bbb58'),
('https://jitpack.io/com/github/MuntashirAkon/spake2-java/spake2-android/2.2.1/spake2-android-2.2.1.aar','8798fb6c04b5d53a6307ed9481e9afe563227abd4e8b9e917c8514fa850071bb'),
('https://repo.maven.apache.org/maven2/org/bouncycastle/bcprov-jdk15to18/1.81/bcprov-jdk15to18-1.81.jar','0ef9c4d9536719aaa1c92a7c694d87981fa9d4d64dd9479cc322a08aebbc651e')]:
    get(url,digest,b/url.split('/')[-1])
# Use only the three Android-patched PRoot executables from the verified HomeDroid release.
get('https://github.com/sudiptacmd/homedroid/releases/download/v2.0.0/homedroid-2.0.0-arm64-v8a.apk','f40d9f40dfa5d9646b2dd8f13cd16e8adbc81a5832e6c3270baffed6a99b8906',b/'homedroid-2.0.0-arm64-v8a.apk')
with zipfile.ZipFile(b/'homedroid-2.0.0-arm64-v8a.apk') as hd:
    for name in ('libproot.so','libproot-loader.so','libproot-loader32.so'):
        (n/name).write_bytes(hd.read('lib/arm64-v8a/'+name))
(b/'assets').mkdir(parents=True,exist_ok=True)
get('https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/aarch64/alpine-minirootfs-3.25.0-aarch64.tar.gz','d5b86450b26f7c28fd3a9384615e5b7054d1fb16addcabd8444478598dfb7672',b/'assets/alpine-rootfs.bin')
jar=Path(os.environ['FLUTTER_ROOT'])/'bin/cache/artifacts/engine/android-arm64-release/flutter.jar'
with zipfile.ZipFile(jar) as engine, zipfile.ZipFile(b/'flutter.jar','w') as dst:
    for item in engine.infolist():
        if item.filename.endswith('.class'):dst.writestr(item,engine.read(item))
    (n/'libflutter.so').write_bytes(engine.read('lib/arm64-v8a/libflutter.so'))

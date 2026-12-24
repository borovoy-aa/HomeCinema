#!/usr/bin/env bash
# Convert a verified CI artifact into an owner-signed update, preserving payload.
# No publishing, no credentials in arguments or repo, no secondary package.
set -euo pipefail
set +x
umask 077
: "${BUILD_TOOLS:?Absolute path to Android Build Tools 35.0.0}"
: "${HC_KEYSTORE:?Absolute path to existing owner PKCS12}"
: "${HC_PASSWORD_FILE:?Private file with existing password on first line}"
: "${HC_CI_APK_SHA256:?SHA-256 from successful CI log}"
[[ $# == 3 ]] || { echo 'Usage: sign-verified-ci.sh <previous-owner.apk> <verified-CI.apk> <output-directory>'; exit 2; }
old="$(realpath "$1")"; ci="$(realpath "$2")"; dest="$(realpath -m "$3")"; bt="$BUILD_TOOLS"
owner=283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537
[[ "$HC_CI_APK_SHA256" =~ ^[a-f0-9]{64}$ ]] || exit 2
echo "$HC_CI_APK_SHA256  $ci" | sha256sum -c
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cert() { "$bt/apksigner" verify --print-certs "$1" | awk '/Signer #1 certificate SHA-256 digest:/ {print $NF}'; }
code() { "$bt/aapt" dump badging "$1" | sed -n "s/^package: name='$2' versionCode='\([0-9]*\)'.*/\1/p"; }
[[ "$(cert "$old")" == "$owner" ]] || { echo 'Previous APK certificate mismatch'; exit 1; }
unzip -p "$old" assets/tv.apk > "$work/tv-old.apk"
unzip -p "$ci" assets/tv.apk > "$work/tv-ci.apk"
[[ "$(cert "$work/tv-old.apk")" == "$owner" ]] || exit 1
[[ "$(cert "$ci")" == "$(cert "$work/tv-ci.apk")" ]] || exit 1
old_code="$(code "$old" dev.hck.homecinema)"; new_code="$(code "$ci" dev.hck.homecinema)"
[[ "$old_code" =~ ^[0-9]+$ && "$new_code" =~ ^[0-9]+$ && "$new_code" -gt "$old_code" ]] || { echo 'Version must increase'; exit 1; }
[[ "$(code "$work/tv-old.apk" dev.hck.tv)" == "$old_code" && "$(code "$work/tv-ci.apk" dev.hck.tv)" == "$new_code" ]] || exit 1
cp "$HC_PASSWORD_FILE" "$work/storepass"
cp "$HC_PASSWORD_FILE" "$work/keypass"
sign() {
    "$bt/apksigner" sign --ks "$HC_KEYSTORE" --ks-type PKCS12 --ks-key-alias homecinema \
        --ks-pass "file:$work/storepass" --key-pass "file:$work/keypass" --out "$2" "$1"
    [[ "$(cert "$2")" == "$owner" ]] || { echo 'Wrong owner certificate'; exit 1; }
}
sign "$work/tv-ci.apk" "$work/tv-owner.apk"
python3 - "$ci" "$work" <<'PY'
import copy, pathlib, shutil, sys, zipfile
source=pathlib.Path(sys.argv[1]); work=pathlib.Path(sys.argv[2])
def signature(name):
    u=name.upper()
    return u.startswith('META-INF/') and (u=='META-INF/MANIFEST.MF' or (u.count('/')==1 and u.endswith(('.SF','.RSA','.DSA','.EC'))))
with zipfile.ZipFile(source) as src,zipfile.ZipFile(work/'app-unsigned.apk','w') as dst:
    for original in src.infolist():
        if signature(original.filename): continue
        entry=copy.copy(original)
        if original.filename=='assets/tv.apk':
            entry.file_size=(work/'tv-owner.apk').stat().st_size
            with (work/'tv-owner.apk').open('rb') as inp,dst.open(entry,'w') as out: shutil.copyfileobj(inp,out,1024*1024)
        else:
            with src.open(original) as inp,dst.open(entry,'w') as out: shutil.copyfileobj(inp,out,1024*1024)
PY
"$bt/zipalign" -P 16 -f 4 "$work/app-unsigned.apk" "$work/app-aligned.apk"
sign "$work/app-aligned.apk" "$work/app-owner.apk"
"$bt/zipalign" -c -P 16 4 "$work/app-owner.apk"
unzip -p "$work/app-owner.apk" assets/tv.apk | cmp "$work/tv-owner.apk" -
[[ "$(code "$work/app-owner.apk" dev.hck.homecinema)" == "$new_code" && "$(code "$work/tv-owner.apk" dev.hck.tv)" == "$new_code" ]] || exit 1
python3 - "$ci" "$work" <<'PY'
import hashlib, pathlib, sys, zipfile
ci=pathlib.Path(sys.argv[1]); p=pathlib.Path(sys.argv[2])
def signature(name):
    u=name.upper()
    return u.startswith('META-INF/') and (u=='META-INF/MANIFEST.MF' or (u.count('/')==1 and u.endswith(('.SF','.RSA','.DSA','.EC'))))
def hashes(path,exclude=()):
    with zipfile.ZipFile(path) as z:
        return {n:hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist() if not signature(n) and n not in exclude}
assert hashes(p/'tv-ci.apk')==hashes(p/'tv-owner.apk')
assert hashes(ci,['assets/tv.apk'])==hashes(p/'app-owner.apk',['assets/tv.apk'])
print('Phone and TV payloads exactly match the tested artifacts.')
PY
mkdir -p "$dest"
target="$dest/NODE01-$new_code-arm64.apk"
[[ ! -e "$target" ]] || { echo 'Output already exists'; exit 1; }
cp "$work/app-owner.apk" "$target"
sha256sum "$target"

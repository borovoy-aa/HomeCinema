#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Adapted from HomeDroid media-stack.sh v2.0.0 (ba756391).
# First install only; installed application and database survive interrupted retries.
set -eu
name=Prowlarr
version=3.1.0.5799
sum=39b4c106ea0540204954f1f61570635b17c151009de679ef76a4ee1e718d3aec
url="https://github.com/Prowlarr/Prowlarr/releases/download/v$version/Prowlarr.master.$version.linux-musl-core-arm64.tar.gz"
[ "$(apk --print-arch)" = aarch64 ] || exit 12
mkdir -p /opt /var/lib/prowlarr
if [ "$(cat /opt/Prowlarr/.homecinema-build 2>/dev/null || true)" = "$sum" ] && [ -x /opt/Prowlarr/Prowlarr ]; then exit 0; fi
echo 'Installing Alpine libraries'
apk add --no-cache icu-libs sqlite-libs ca-certificates curl jq || exit 21
tmp=/opt/.homecinema-prowlarr-new
rm -rf "$tmp"
mkdir -p "$tmp"
trap 'rm -rf "$tmp"' EXIT
printf '1' >"$tmp/phase"
echo 'Downloading Prowlarr'
curl -fLSs --retry 2 --connect-timeout 20 --max-time 1200 -o "$tmp/app.tgz" "$url" || exit 22
printf '2' >"$tmp/phase"
printf '%s  %s\n' "$sum" "$tmp/app.tgz" | sha256sum -c - || exit 23
printf '3' >"$tmp/phase"
echo 'Unpacking Prowlarr'
tar xzf "$tmp/app.tgz" -C "$tmp" || exit 24
if [ ! -f "$tmp/$name/$name.dll" ] || [ ! -x "$tmp/$name/$name" ]; then exit 25; fi
printf '%s' "$sum" >"$tmp/$name/.homecinema-build"
printf '4' >"$tmp/phase"
# Preserve the previous install if replacing it fails. App data lives elsewhere.
[ ! -e /opt/Prowlarr.old ] || rm -rf /opt/Prowlarr.old
[ ! -e /opt/Prowlarr ] || mv /opt/Prowlarr /opt/Prowlarr.old
if ! mv "$tmp/$name" /opt/Prowlarr; then
    [ ! -e /opt/Prowlarr.old ] || mv /opt/Prowlarr.old /opt/Prowlarr
    exit 13
fi
rm -rf /opt/Prowlarr.old

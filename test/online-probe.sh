#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
probe=android/binaries/assets/runtime/online-probe/HomeCinema.OnlineProbe.dll
nonce=0123456789abcdef0123456789abcdef
dotnet "$probe" "$nonce" > build/online-probe.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
for _ in {1..30}; do
    if body="$(curl -fsS --max-time 1 http://127.0.0.1:19797/health 2>/dev/null)" &&
        [[ "$body" == "homecinema-online-probe:$nonce" ]]; then
        echo "Real ASP.NET 10 loopback health probe OK"
        exit 0
    fi
    sleep 1
done
cat build/online-probe.log >&2
exit 1

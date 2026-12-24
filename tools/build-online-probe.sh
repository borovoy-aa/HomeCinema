#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if ! command -v dotnet >/dev/null; then
    echo "Online runtime probe requires .NET 10 SDK; install it or build on GitHub Actions." >&2
    exit 1
fi
out=android/binaries/assets/runtime/online-probe
stage=build/online-probe
mkdir -p "$out" "$stage"
DOTNET_CLI_TELEMETRY_OPTOUT=1 dotnet publish tools/online-probe/OnlineProbe.csproj \
    -c Release --self-contained false -o "$stage"
for file in HomeCinema.OnlineProbe.dll HomeCinema.OnlineProbe.runtimeconfig.json HomeCinema.OnlineProbe.deps.json; do
    test -s "$stage/$file"
    cp "$stage/$file" "$out/$file"
done

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=build/codspeed-jvm
pin=af05f6f316a9f520ef3d7f57bee4438ce30c6191
if [[ ! -d "$dest/.git" ]]; then
    git clone --depth=1 --branch v0.2.1 https://github.com/CodSpeedHQ/codspeed-jvm.git "$dest"
fi
[[ "$(git -C "$dest" rev-parse HEAD)" == "$pin" ]] || { echo "Unexpected CodSpeed JMH revision" >&2; exit 1; }
git -C "$dest" submodule update --init --depth 1 -- jmh-fork/jmh-core/native-instrument-hooks/instrument-hooks

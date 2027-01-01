#!/usr/bin/env bash
# Fast independent functional checks, exact existing JSON dependency. No external traffic.
set -euo pipefail
cd "$(dirname "$0")/../.."
if [[ $# != 1 ]]; then echo "Usage: $0 /absolute/path/json-20250517.jar" >&2; exit 2; fi
json=$(realpath "$1")
printf '3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796  %s\n' "$json" | sha256sum -c -
out=build/acceptance-lifecycle
mkdir -p "$out/classes"
compiler=(javac)
if ! command -v javac >/dev/null; then compiler=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
"${compiler[@]}" -cp "$json" -sourcepath 'android/app/src/main/java:shared/src/main/java' -d "$out/classes" test/acceptance_lifecycle/FunctionalEdge.java
java -ea -cp "$out/classes:$json" dev.hck.homecinema.FunctionalEdge

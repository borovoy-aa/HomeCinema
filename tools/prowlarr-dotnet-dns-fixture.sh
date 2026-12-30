#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Run immediately after the existing real-prowlarr-fixture.sh in the same CI job.
root="$PWD/build/real-prowlarr"
exe="$(find "$root/bin" -type f -name Prowlarr -print -quit)"
test -x "$exe"
d="$PWD/build/prowlarr-dotnet-dns"
mkdir -p "$d/hook"
# .NET 8 SDK targets net8.0; the actual self-contained pinned runtime is
# used below, never the CI build SDK or a separate managed probe process.
dotnet build test/DotnetDnsHook/DotnetDnsHook.csproj --configuration Release --output "$d/hook" --ignore-failed-sources
hook="$d/hook/DotnetDnsHook.dll"
test -f "$hook"
printf '%s\n' '127.0.0.1 localhost indexers.prowlarr.com' '::1 localhost' > "$d/hosts"
printf '%s\n' 'nameserver 127.0.0.1' 'options timeout:1 attempts:1 ndots:1' > "$d/resolv.conf"
sudo unshare --net --mount --propagation private bash -euc '
  ip link set lo up
  ip address add 11.255.255.254/32 dev lo
  test -z "$(ip route show default)"
  test -z "$(ip -6 route show default)"
  mount --bind "$1" /etc/hosts
  mount --bind "$2" /etc/resolv.conf
  exec python3 test/prowlarr_dotnet_dns_fixture.py "$3" "$4"
' -- "$d/hosts" "$d/resolv.conf" "$exe" "$hook"

# Rootless engine: non-distributed source-build feasibility proof

Status: **host proof only**, not included in the APK. This proves a normal user-mode local proxy process can start, relay a synthetic local payload and stop; it does not establish anti-DPI effectiveness, compatibility with Android or access through any ISP.

- Upstream: [hufrea/byedpi](https://github.com/hufrea/byedpi/tree/97bdf6b4735ae0d004bed76aee4af0372cd55ab7), exact commit `97bdf6b4735ae0d004bed76aee4af0372cd55ab7`, upstream version 17.3, MIT / Copyright (c) 2024 hufrea.
- Source archive retrieved from official GitHub codeload and SHA-256 computed: `7dae0cdeb2425ed51f66493446478d1c131c80e77c831f21a57f0c078ee7c1e4`. No external code or binary is bundled in NODE01.
- Build recipe reviewed; seven C translation units compiled directly on unprivileged x86-64 Linux (uid 1000): `packets.c main.c conev.c proxy.c desync.c mpool.c extend.c`. Compiler produced ELF x86-64 PIE; version check returned 17.3. Upstream `kavl.h:278` generated an array-bounds warning in `dump_cache`, to investigate before adopting.
- Local fixture: bind a temporary IPv4 localhost-only listener, disable UDP and domain resolution for test, bound connection count; synthetic owned HTTP server only. No desynchronization/anti-DPI strategy, no external destination. Verified listener inode belongs to test process and binds only 127.0.0.1; a SOCKS5 request relayed known fixture bytes exactly. Process termination completed and listener port closed. **PASS**.
- This proof did not use root, VPN, router configuration, external APK, or real source traffic. No remote service needed at runtime in the proof.

## Gates before a built-in Android transport

1. Reproduce source build at the current Android NDK 27 ARM64 API target without upgrading the Android app's toolchain just to use a wrapper. Preserve license and notices, pin source/archive, SBOM, inspect executable and dependencies. Resolve compiler warnings.
2. A loopback bind alone does not isolate another installed Android app. Upstream SOCKS5 supports no-auth, has open destinations by default, optionally UDP and raw-host error logging. Add real ownership/authentication and fail-closed destination restrictions, redact raw identifiers, no global VPN, no root at startup, no remotely downloaded strategies. Prefer a narrow native transport rather than adding system-wide proxy privileges.
3. Explicit start/stop and opt-in one selected authorized source, process/port ownership, resource caps, timeout/rollback, lifecycle validation across background and network changes. Do not route P2P or other apps automatically.
4. Host and Android tests must cover only synthetic authorized endpoints until physical Mi 8 / second device tests. Compare direct and selected transport under current provider; separate source API, DNS, TCP/TLS and actual permitted P2P observations. Record results and scope, not a universal promise.

See [network route options](NETWORK-ROUTES-OPTIONS.md) for current supported diagnostic cards, forum evidence and optional rooted NFQWS2 compatibility.
